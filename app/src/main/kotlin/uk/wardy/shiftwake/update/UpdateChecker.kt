package uk.wardy.shiftwake.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.wardy.shiftwake.core.update.ReleaseInfo
import uk.wardy.shiftwake.core.update.isNewer
import uk.wardy.shiftwake.core.update.isPublishedRelease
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

/** The bits of an HTTP connection the update code uses; a seam so redirects and hosts can be tested. */
interface HttpConn {
    val responseCode: Int
    fun header(name: String): String?
    val inputStream: InputStream
    val errorStream: InputStream?
    fun disconnect()
}

fun interface ConnectionFactory {
    fun open(url: URL, headers: Map<String, String>): HttpConn
}

internal object HttpsConnectionFactory : ConnectionFactory {
    override fun open(url: URL, headers: Map<String, String>): HttpConn {
        val conn = url.openConnection() as HttpsURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.instanceFollowRedirects = false
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        return object : HttpConn {
            override val responseCode: Int get() = conn.responseCode
            override fun header(name: String): String? = conn.getHeaderField(name)
            override val inputStream: InputStream get() = conn.inputStream
            override val errorStream: InputStream? get() = conn.errorStream
            override fun disconnect() = conn.disconnect()
        }
    }
}

internal val API_HOSTS = setOf("api.github.com")
internal val DOWNLOAD_HOSTS = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

/**
 * Opens an https connection with the 15 s timeouts. The first address and every redirect target must be https
 * and on one of [allowedHosts], or an [IOException] is thrown before anything is requested from it.
 */
internal fun openHttps(
    url: String,
    headers: Map<String, String>,
    allowedHosts: Set<String>,
    factory: ConnectionFactory = HttpsConnectionFactory,
): HttpConn {
    var target = url
    repeat(MAX_REDIRECTS + 1) {
        val parsed = URL(target)
        if (parsed.protocol != "https") throw IOException("Refusing a non-https address")
        if (parsed.host !in allowedHosts) throw IOException("Refusing an address on another host")
        val conn = factory.open(parsed, headers)
        val code = try {
            conn.responseCode
        } catch (e: Exception) {
            conn.disconnect()
            throw e
        }
        if (code in 300..399) {
            val location = conn.header("Location")
            conn.disconnect()
            target = URL(parsed, location ?: throw IOException("Redirect without a location")).toString()
        } else {
            return conn
        }
    }
    throw IOException("Too many redirects")
}

class UrlConnectionHttpGet(private val factory: ConnectionFactory = HttpsConnectionFactory) : HttpGet {
    override fun get(url: String, headers: Map<String, String>): HttpResponse {
        val conn = openHttps(url, headers, API_HOSTS, factory)
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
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
            return HttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }
}

class UrlConnectionOpener(private val factory: ConnectionFactory = HttpsConnectionFactory) : HttpOpener {
    override fun open(url: String): HttpStream {
        val conn = openHttps(url, mapOf("User-Agent" to "ShiftWake"), DOWNLOAD_HOSTS, factory)
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            return HttpStream(code, -1, java.io.ByteArrayInputStream(ByteArray(0)))
        }
        val stream = conn.inputStream
        return HttpStream(code, -1, object : java.io.FilterInputStream(stream) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    conn.disconnect()
                }
            }
        })
    }
}

sealed interface CheckResult {
    data object UpToDate : CheckResult
    data class Available(val info: ReleaseInfo) : CheckResult
    /** The latest release exists but has no app file (yet); counts as up to date. */
    data object NoAppFile : CheckResult
    data class Failed(val reason: String) : CheckResult
}

/** Asks GitHub for the latest release. Only the version being run is sent (in the User-Agent). */
class UpdateChecker(
    private val http: HttpGet = UrlConnectionHttpGet(),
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
                val info = parseLatestRelease(response.body)
                    ?: return@withContext if (isPublishedRelease(response.body)) CheckResult.NoAppFile else CheckResult.Failed("Unreadable release")
                if (isNewer(info.version, current)) CheckResult.Available(info) else CheckResult.UpToDate
            }
            404 -> CheckResult.UpToDate
            403, 429 -> CheckResult.Failed("Rate limited")
            else -> CheckResult.Failed("GitHub answered ${response.code}")
        }
    }
}
