package uk.wardy.shiftwake.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import uk.wardy.shiftwake.core.update.ReleaseInfo
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

const val MAX_APK_BYTES = 200L * 1024 * 1024
private const val GENUINE_MESSAGE = "This download isn't a genuine ShiftWake update, so it wasn't installed."

/** A problem with a message that is fine to show to the user as it is. */
class UpdateException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Downloads the APK into [dir] (the app's cacheDir/updates). */
class Downloader(private val dir: File, private val opener: HttpOpener = UrlConnectionOpener()) {
    /** Returns `ShiftWake-<version>.apk` once the whole file is there and its size is the one GitHub listed. */
    suspend fun download(info: ReleaseInfo, onProgress: (done: Long, total: Long) -> Unit): File = withContext(Dispatchers.IO) {
        if (info.apkSize <= 0 || info.apkSize > MAX_APK_BYTES) throw UpdateException("The update is too big to download safely.")
        dir.mkdirs()
        val target = File(dir, "ShiftWake-${info.version}.apk")
        val part = File(dir, "ShiftWake-${info.version}.apk.part")
        try {
            val stream = try {
                opener.open(info.apkUrl)
            } catch (e: IOException) {
                throw UpdateException("Couldn't download the update. Check your connection and try again.", e)
            }
            stream.input.use { input ->
                if (stream.code != 200) throw UpdateException("Couldn't download the update. Try again later.")
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = try {
                            input.read(buffer)
                        } catch (e: IOException) {
                            throw UpdateException("Couldn't download the update. Check your connection and try again.", e)
                        }
                        if (n < 0) break
                        done += n
                        if (done > info.apkSize) throw UpdateException("The download was bigger than expected, so it was stopped.")
                        out.write(buffer, 0, n)
                        onProgress(done, info.apkSize)
                    }
                }
            }
            if (part.length() != info.apkSize) throw UpdateException("The download wasn't complete. Try again.")
            target.delete()
            if (!part.renameTo(target)) throw UpdateException("Couldn't save the update. Check the phone's storage.")
            target
        } catch (e: Throwable) {
            part.delete()
            target.delete()
            if (e is CancellationException || e is UpdateException) throw e
            throw UpdateException("Couldn't download the update. Try again.", e)
        }
    }

    companion object {
        /** Deletes every earlier download. */
        fun cleanOld(dir: File) {
            dir.listFiles()?.forEach { it.delete() }
        }
    }
}

/** Downloads and then verifies the APK; a file that fails verification is deleted. */
class UpdateApplier(
    private val downloader: Downloader,
    private val installed: InstalledFacts,
    private val inspect: (File) -> ArchiveFacts?,
) {
    suspend fun prepare(info: ReleaseInfo, onProgress: (done: Long, total: Long) -> Unit): File {
        val file = downloader.download(info, onProgress)
        val archive = withContext(Dispatchers.IO) { inspect(file) }
        if (archive == null || verifyArchive(archive, installed) != VerifyResult.OK) {
            file.delete()
            throw UpdateException(GENUINE_MESSAGE)
        }
        return file
    }
}
