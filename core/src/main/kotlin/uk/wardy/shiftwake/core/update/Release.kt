package uk.wardy.shiftwake.core.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.time.Instant

/** The newest published release and its APK. [version] has no leading "v". */
data class ReleaseInfo(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val publishedAt: Instant,
)

@Serializable
private data class ReleaseDto(
    @SerialName("tag_name") val tagName: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<AssetDto> = emptyList(),
)

@Serializable
private data class AssetDto(
    val name: String? = null,
    val size: Long = 0,
    @SerialName("browser_download_url") val url: String? = null,
)

private val releaseJson = Json { ignoreUnknownKeys = true }
private val SEMVER = Regex("""(\d+)\.(\d+)\.(\d+)""")

/**
 * Reads GitHub's "latest release" response. Returns null for anything unusable: malformed JSON, a draft or
 * prerelease, a tag that isn't a version, or no asset named `ShiftWake-Alarm-v<version>.apk` served over
 * https from github.com.
 */
fun parseLatestRelease(body: String): ReleaseInfo? {
    val dto = try {
        releaseJson.decodeFromString(ReleaseDto.serializer(), body)
    } catch (e: Exception) {
        return null
    }
    if (dto.draft || dto.prerelease) return null
    val version = dto.tagName?.removePrefix("v") ?: return null
    if (!SEMVER.matches(version)) return null
    val asset = dto.assets.firstOrNull { it.name == "ShiftWake-Alarm-v$version.apk" } ?: return null
    val url = asset.url ?: return null
    if (!isGitHubHttps(url) || asset.size <= 0) return null
    val published = try {
        Instant.parse(dto.publishedAt ?: return null)
    } catch (e: Exception) {
        return null
    }
    return ReleaseInfo(version, dto.body.orEmpty(), url, asset.size, published)
}

/** True for a real (not draft, not prerelease) release with a version tag, whether or not it has the app file yet. */
fun isPublishedRelease(body: String): Boolean = try {
    val dto = releaseJson.decodeFromString(ReleaseDto.serializer(), body)
    !dto.draft && !dto.prerelease && SEMVER.matches(dto.tagName?.removePrefix("v") ?: "")
} catch (e: Exception) {
    false
}

private const val DOWNLOAD_PATH = "/wardy-uk1/ShiftWake-Alarm/releases/download/"

private fun isGitHubHttps(url: String): Boolean = try {
    val uri = URI(url)
    uri.scheme == "https" && uri.host == "github.com" && uri.path.startsWith(DOWNLOAD_PATH)
} catch (e: Exception) {
    false
}

/** True if [candidate] is a higher x.y.z version than [current]. A leading "v" is ignored; non-versions give false. */
fun isNewer(candidate: String, current: String): Boolean {
    val a = parse(candidate) ?: return false
    val b = parse(current) ?: return false
    for (i in 0..2) if (a[i] != b[i]) return a[i] > b[i]
    return false
}

private fun parse(v: String): List<Long>? {
    val m = SEMVER.matchEntire(v.removePrefix("v")) ?: return null
    return m.groupValues.drop(1).map { it.toLongOrNull() ?: return null }
}
