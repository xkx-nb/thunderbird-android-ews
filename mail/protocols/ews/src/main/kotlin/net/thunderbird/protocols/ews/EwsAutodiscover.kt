package net.thunderbird.protocols.ews

/**
 * Lightweight POX (plain old XML) Autodiscover client.
 * Tries the well-known host names and follows HTTP redirects because Autodiscover commonly redirects.
 */
class EwsAutodiscover(
    private val transport: EwsHttpTransport = HttpUrlConnectionTransport(),
    private val userAgent: String = "Thunderbird-Android-EWS/1.0",
) {
    data class Result(val ewsUrl: String, val asUrl: String? = null, val mailboxSmtpAddress: String? = null)

    fun discover(emailAddress: String): Result {
        val at = emailAddress.lastIndexOf('@')
        require(at > 0 && at < emailAddress.length - 1) { "Invalid email address: $emailAddress" }
        val domain = emailAddress.substring(at + 1)
        val candidates = listOf(
            "https://autodiscover.$domain/Autodiscover/Autodiscover.xml",
            "https://$domain/Autodiscover/Autodiscover.xml",
            "https://autodiscover.$domain/autodiscover/autodiscover.xml",
        )
        var lastError: Exception? = null
        for (startUrl in candidates.distinct()) {
            try {
                val result = requestFollowingRedirects(startUrl, emailAddress)
                if (result != null) return result
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw EwsException(
            "Autodiscover failed for $emailAddress" + (lastError?.message?.let { ": $it" } ?: ""),
        )
    }

    private fun requestFollowingRedirects(startUrl: String, emailAddress: String): Result? {
        var url = startUrl
        repeat(4) {
            val response = transport.execute(
                url,
                mapOf(
                    "Content-Type" to "text/xml; charset=utf-8",
                    "User-Agent" to userAgent,
                ),
                buildRequest(emailAddress).toByteArray(Charsets.UTF_8),
            )
            if (response.statusCode in 301..308) {
                val location = response.headers.entries
                    .firstOrNull { it.key.equals("Location", ignoreCase = true) }?.value
                    ?: return null
                url = resolveLocation(url, location)
                return@repeat
            }
            if (response.statusCode !in 200..299) return null
            return parseResponse(response.body)
        }
        return null
    }

    private fun resolveLocation(base: String, location: String): String {
        return try {
            java.net.URL(java.net.URL(base), location).toString()
        } catch (_: Exception) {
            location
        }
    }

    private fun buildRequest(emailAddress: String): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<Autodiscover xmlns=\"http://schemas.microsoft.com/exchange/autodiscover/outlook/requestschema/2006\">")
        append("<Request>")
        append("<EMailAddress>").append(EwsXml.escape(emailAddress)).append("</EMailAddress>")
        append("<AcceptableResponseSchema>http://schemas.microsoft.com/exchange/autodiscover/outlook/responseschema/2006a</AcceptableResponseSchema>")
        append("</Request></Autodiscover>")
    }

    private fun parseResponse(bytes: ByteArray): Result? {
        val root = try {
            EwsXml.parse(bytes)
        } catch (_: Exception) {
            return null
        }
        val protocols = EwsXml.descendants(root, "Protocol")
        val exch = protocols.firstOrNull { EwsXml.text(it, "Type") == "EXCH" } ?: return null
        val ewsUrl = EwsXml.text(exch, "EwsUrl")
            ?: EwsXml.text(exch, "ExternalUrl")
            ?: return null
        val asUrl = EwsXml.text(exch, "AsUrl")
        val smtp = EwsXml.firstDescendant(root, "AutoDiscoverSMTPAddress")?.let { it.textContent.trim() }
        return Result(ewsUrl = ewsUrl, asUrl = asUrl, mailboxSmtpAddress = smtp?.takeIf { it.isNotEmpty() })
    }
}