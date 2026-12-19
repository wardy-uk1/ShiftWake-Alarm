package uk.wardy.shiftwake.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.wardy.shiftwake.core.update.ReleaseInfo
import uk.wardy.shiftwake.core.update.isNewer
import uk.wardy.shiftwake.core.update.parseLatestRelease
import java.io.IOException
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

const val LATEST_RELEASE_URL = "https://api.github.com/repos/wardy-uk1/ShiftWake-Alarm/releases/latest"
private const val TIMEOUT_MS = 15_000
private const val MAX_REDIRECTS = 5
private const val MAX_JSON_BYTES = 1_000_000

data class HttpResponse(val code: Int, val body: String)

/** A GET that returns the status and body. Throws [IOException] if the request can't be made. */
fun interface HttpGet {
    fun get(url: String, headers: Map<String, String>): HttpResponse
}

/** A response whose body is still to be read. The caller closes [input]. */
class HttpStream(val code: Int, val contentLength: Long, val input: InputStream)

fun interface HttpOpener {
    fun open(url: String): HttpStream
}

/** Opens an https connection (never plain http, including across redirects) with the 15 s timeouts. */
internal fun openHttps(url: String, headers: Map<String, String>): HttpsURLConnection {
    var target = url
    repeat(MAX_REDIRECTS + 1) {
        val parsed = URL(target)
        if (parsed.protocol != "https") throw IOException("Refusing a non-https address")
        val conn = parsed.openConnection() as HttpsURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.instanceFollowRedirects = false
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        val code = conn.responseCode
        if (code in 300..399) {
            val location = conn.getHeaderField("Location") ?: throw IOException("Redirect without a location")
            conn.disconnect()
            target = URL(parsed, location).toString()
        } else {
            return conn
        }
    }
    throw IOException("Too many redirects")
}

object UrlConnectionHttpGet : HttpGet {
    override fun get(url: String, headers: Map<String, String>): HttpResponse {
        val conn = openHttps(url, headers)
        try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val n = s.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_JSON_BYTES) throw IOException("Response too large")
                }
                out.toString(Charsets.UTF_8.name())
            }.orEmpty()
            return HttpResponse(conn.responseCode, body)
        } finally {
            conn.disconnect()
        }
    }
}

object UrlConnectionOpener : HttpOpener {
    override fun open(url: String): HttpStream {
        val conn = openHttps(url, mapOf("User-Agent" to "ShiftWake"))
        if (conn.responseCode !in 200..299) {
            conn.disconnect()
            return HttpStream(conn.responseCode, -1, java.io.ByteArrayInputStream(ByteArray(0)))
        }
        return HttpStream(conn.responseCode, conn.contentLengthLong, conn.inputStream)
    }
}

sealed interface CheckResult {
    data object UpToDate : CheckResult
    data class Available(val info: ReleaseInfo) : CheckResult
    data class Failed(val reason: String) : CheckResult
}

/** Asks GitHub for the latest release. Only the version being run is sent (in the User-Agent). */
class UpdateChecker(
    private val http: HttpGet = UrlConnectionHttpGet,
    private val current: String,
) {
    suspend fun check(): CheckResult = withContext(Dispatchers.IO) {
        val headers = mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "ShiftWake/$current")
        val response = try {
            http.get(LATEST_RELEASE_URL, headers)
        } catch (e: IOException) {
            return@withContext CheckResult.Failed("No connection")
        } catch (e: RuntimeException) {
            return@withContext CheckResult.Failed("Request failed")
        }
        when (response.code) {
            200 -> {
                val info = parseLatestRelease(response.body) ?: return@withContext CheckResult.Failed("Unreadable release")
                if (isNewer(info.version, current)) CheckResult.Available(info) else CheckResult.UpToDate
            }
            404 -> CheckResult.UpToDate
            403, 429 -> CheckResult.Failed("Rate limited")
            else -> CheckResult.Failed("GitHub answered ${response.code}")
        }
    }
}
