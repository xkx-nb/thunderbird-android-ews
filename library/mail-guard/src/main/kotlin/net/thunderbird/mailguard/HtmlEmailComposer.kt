package net.thunderbird.mailguard

import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class EmailDraft(
    val from: String,
    val to: List<String>,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String,
    val plainText: String,
    val htmlBody: String? = null,
    /**
     * Keep `<script>` / event handlers in the HTML part verbatim when sending.
     * Mail clients (including our own reader) normally strip active content on display; this only
     * controls what bytes leave the device.
     */
    val allowActiveContent: Boolean = false,
    val extraHeaders: Map<String, String> = emptyMap(),
    val dateMillis: Long = System.currentTimeMillis(),
    val messageId: String? = null,
)

/**
 * Builds RFC 5322 / MIME messages. The output is meant to be handed to [net.thunderbird.protocols.ews.EwsClient.sendMime]
 * or any SMTP transport.
 */
class HtmlEmailComposer {
    fun compose(draft: EmailDraft): ByteArray {
        val boundary = "=_tfa_" + UUID.randomUUID().toString().replace("-", "")
        val messageIdValue = draft.messageId ?: "<${UUID.randomUUID()}@thunderbird.android>"
        val sb = StringBuilder()
        sb.append("From: ").append(sanitizeHeader(draft.from)).append("\r\n")
        if (draft.to.isNotEmpty()) sb.append("To: ").append(draft.to.joinToString(", ") { sanitizeHeader(it) }).append("\r\n")
        if (draft.cc.isNotEmpty()) sb.append("Cc: ").append(draft.cc.joinToString(", ") { sanitizeHeader(it) }).append("\r\n")
        if (draft.bcc.isNotEmpty()) sb.append("Bcc: ").append(draft.bcc.joinToString(", ") { sanitizeHeader(it) }).append("\r\n")
        sb.append("Subject: ").append(encodeHeaderText(draft.subject)).append("\r\n")
        sb.append("Date: ").append(formatDate(draft.dateMillis)).append("\r\n")
        sb.append("Message-ID: ").append(sanitizeHeader(messageIdValue)).append("\r\n")
        for ((name, value) in draft.extraHeaders) {
            if (name.isBlank() || name.contains('\r') || name.contains('\n')) continue
            sb.append(name).append(": ").append(sanitizeHeader(value)).append("\r\n")
        }
        sb.append("MIME-Version: 1.0\r\n")

        val html = draft.htmlBody
        if (html == null) {
            sb.append("Content-Type: text/plain; charset=utf-8\r\n")
            sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
            sb.append(encodeBody(draft.plainText))
        } else {
            val outgoingHtml = if (draft.allowActiveContent) html else stripActiveContent(html)
            sb.append("Content-Type: multipart/alternative; boundary=\"").append(boundary).append("\"\r\n\r\n")
            sb.append("--").append(boundary).append("\r\n")
            sb.append("Content-Type: text/plain; charset=utf-8\r\n")
            sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
            sb.append(encodeBody(draft.plainText)).append("\r\n")
            sb.append("--").append(boundary).append("\r\n")
            sb.append("Content-Type: text/html; charset=utf-8\r\n")
            sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
            sb.append(encodeBody(outgoingHtml)).append("\r\n")
            sb.append("--").append(boundary).append("--\r\n")
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun stripActiveContent(html: String): String {
        var out = Regex("<script.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).replace(html, "")
        out = Regex("\\son[a-zA-Z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)").replace(out, "")
        out = Regex("javascript:", RegexOption.IGNORE_CASE).replace(out, "blocked:")
        return out
    }

    private fun sanitizeHeader(value: String): String = value.replace("\r", "").replace("\n", "")

    private fun encodeHeaderText(text: String): String {
        val clean = sanitizeHeader(text)
        if (clean.all { it.code in 0x20..0x7E }) return clean
        val encoded = Base64.getEncoder().encodeToString(clean.toByteArray(Charsets.UTF_8))
        return "=?UTF-8?B?$encoded?="
    }

    private fun encodeBody(text: String): String {
        val base64 = Base64.getMimeEncoder(76, "\r\n".toByteArray())
        return base64.encodeToString(text.toByteArray(Charsets.UTF_8))
    }

    private fun formatDate(millis: Long): String {
        val format = SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return format.format(Date(millis))
    }
}