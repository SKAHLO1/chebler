package app.chebler.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Network failure that the UI distinguishes from a server answer. */
open class OfflineException(cause: Throwable, message: String = "You appear to be offline. Check your connection and try again.") : IOException(message, cause)

/**
 * The device is online but the server did not answer in time. The API's free hosting sleeps when idle
 * and takes up to a minute to wake, so this is not reported as being offline.
 */
class ServerSlowException(cause: Throwable) : OfflineException(cause,
    "The Chebler server is taking a while to respond. It may be waking up; try again in a moment.")

private fun networkFailure(e: IOException): OfflineException =
    if (e is java.net.SocketTimeoutException) ServerSlowException(e) else OfflineException(e)

class HttpException(val status: Int, val code: String, override val message: String, val retryAfterSec: Int? = null) : IOException(message)

internal suspend fun httpJson(
    method: String,
    url: String,
    body: JSONObject? = null,
    headers: Map<String, String> = emptyMap(),
    timeoutMs: Int = 30_000,
    // Reads are safe to repeat; a write is retried only when the caller says so.
    retryOnTimeout: Boolean = method == "GET",
): JSONObject = try {
    httpOnce(method, url, body, headers, timeoutMs)
} catch (e: ServerSlowException) {
    if (!retryOnTimeout) throw e
    httpOnce(method, url, body, headers, timeoutMs)
}

private suspend fun httpOnce(
    method: String,
    url: String,
    body: JSONObject?,
    headers: Map<String, String>,
    timeoutMs: Int,
): JSONObject = withContext(Dispatchers.IO) {
    val c = try {
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                setRequestProperty("content-type", "application/json")
                outputStream.use { it.write(body.toString().toByteArray()) }
            }
        }
    } catch (e: IOException) {
        throw networkFailure(e)
    }
    try {
        val code = try { c.responseCode } catch (e: IOException) { throw networkFailure(e) }
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
        if (code !in 200..299) {
            val err = json.optJSONObject("error")
            throw HttpException(code, err?.optString("code") ?: "http_$code", err?.optString("message") ?: "Request failed ($code)",
                c.getHeaderField("retry-after")?.toIntOrNull())
        }
        json
    } finally {
        c.disconnect()
    }
}

internal fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k, "").ifEmpty { null }
internal fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
