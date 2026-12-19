package uk.wardy.shiftwake.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/** What a downloaded APK says about itself. [certSha256] holds the hex SHA-256 of each signing certificate. */
data class ArchiveFacts(val packageName: String?, val versionCode: Long, val certSha256: Set<String>)

/** What the installed app is. */
data class InstalledFacts(val packageName: String, val versionCode: Long, val certSha256: Set<String>)

enum class VerifyResult { OK, WRONG_PACKAGE, NOT_NEWER, WRONG_CERTIFICATE }

/** The download must be this app, newer, and signed by exactly the certificate(s) of the installed app. */
fun verifyArchive(archive: ArchiveFacts, installed: InstalledFacts): VerifyResult = when {
    archive.packageName != installed.packageName -> VerifyResult.WRONG_PACKAGE
    archive.versionCode <= installed.versionCode -> VerifyResult.NOT_NEWER
    installed.certSha256.isEmpty() || archive.certSha256 != installed.certSha256 -> VerifyResult.WRONG_CERTIFICATE
    else -> VerifyResult.OK
}

/** Reads [ArchiveFacts] and [InstalledFacts] from the package manager. The certificate is read at run time, never hard-coded. */
object PackageFacts {
    fun installed(context: Context): InstalledFacts {
        val info = context.packageManager.getPackageInfoCompat(context.packageName)
        return InstalledFacts(context.packageName, info.versionCodeCompat(), info.certs())
    }

    fun archive(context: Context, apk: File): ArchiveFacts? {
        val info = context.packageManager.getPackageArchiveInfoCompat(apk.path) ?: return null
        return ArchiveFacts(info.packageName, info.versionCodeCompat(), info.certs())
    }

    @Suppress("DEPRECATION")
    private fun PackageManager.getPackageInfoCompat(name: String) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES)
        else getPackageInfo(name, PackageManager.GET_SIGNATURES)

    @Suppress("DEPRECATION")
    private fun PackageManager.getPackageArchiveInfoCompat(path: String) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        else getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)

    @Suppress("DEPRECATION")
    private fun android.content.pm.PackageInfo.versionCodeCompat(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun android.content.pm.PackageInfo.certs(): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) signingInfo?.apkContentsSigners else signatures
        return signatures.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }
}
