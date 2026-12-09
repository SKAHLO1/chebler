package app.chebler.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Network failure that the UI distinguishes from a server answer. */
class OfflineException(cause: Throwable) : IOException("You appear to be offline", cause)

class HttpException(val status: Int, val code: String, override val message: String, val retryAfterSec: Int? = null) : IOException(message)

internal suspend fun httpJson(
    method: String,
    url: String,
    body: JSONObject? = null,
    headers: Map<String, String> = emptyMap(),
    timeoutMs: Int = 15_000,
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
        throw OfflineException(e)
    }
    try {
        val code = try { c.responseCode } catch (e: IOException) { throw OfflineException(e) }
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
