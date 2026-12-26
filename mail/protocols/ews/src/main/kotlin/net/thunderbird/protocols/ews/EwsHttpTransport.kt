package net.thunderbird.protocols.ews

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class EwsHttpResponse(val statusCode: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap())

/** Pluggable HTTP layer so tests can run without a network and apps can reuse OkHttp/certificate pinning. */
fun interface EwsHttpTransport {
    fun execute(url: String, headers: Map<String, String>, body: ByteArray): EwsHttpResponse
}

/**
 * Minimal [HttpURLConnection] transport. It only uses java.net, which is available on Android and the JVM.
 * Does not follow redirects for POST (HttpURLConnection limitation); callers must use the final EWS URL.
 */
class HttpUrlConnectionTransport(
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 30_000,
) : EwsHttpTransport {
    override fun execute(url: String, headers: Map<String, String>, body: ByteArray): EwsHttpResponse {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                useCaches = false
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMillis
                readTimeout = readTimeoutMillis
                for ((key, value) in headers) setRequestProperty(key, value)
                setFixedLengthStreamingMode(body.size)
            }
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val out = ByteArrayOutputStream()
                input.copyTo(out)
                out.toByteArray()
            } ?: ByteArray(0)
            val responseHeaders = connection.headerFields
                .filterKeys { it != null }
                .mapValues { (_, values) -> values.joinToString(",") }
            return EwsHttpResponse(status, bytes, responseHeaders)
        } finally {
            connection?.disconnect()
        }
    }
}