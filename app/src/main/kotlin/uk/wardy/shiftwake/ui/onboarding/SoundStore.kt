package uk.wardy.shiftwake.ui.onboarding

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import java.util.UUID

class SoundTooBigException : IOException(TOO_BIG_MESSAGE)

const val TOO_BIG_MESSAGE = "That file's too big — pick one under 20 MB."

/**
 * Copies chosen music into device-protected storage so it can play before the first unlock after a reboot.
 * A stored ringtoneUri for such a file is `Uri.fromFile(...)`.
 */
class SoundStore(private val context: Context) {
    private val dir: File
        get() = File(context.createDeviceProtectedStorageContext().filesDir, "sounds")

    /** Copies [source] (at most 20 MB) and returns the file Uri string to store as the ringtone. */
    fun import(source: Uri): String {
        val name = sanitise(displayName(source) ?: source.lastPathSegment ?: "sound")
        dir.mkdirs()
        val target = File(dir, "${UUID.randomUUID().toString().take(8)}$SEPARATOR$name")
        try {
            val input = context.contentResolver.openInputStream(source) ?: throw IOException("Can't open that file.")
            input.use { ins ->
                target.outputStream().use { out ->
                    val buf = ByteArray(BUFFER)
                    var total = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw SoundTooBigException()
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return Uri.fromFile(target).toString()
    }

    /** Stores [bytes] as a new copied file named after [displayName] and returns its file Uri string. */
    fun store(displayName: String, bytes: ByteArray): String {
        dir.mkdirs()
        val target = File(dir, "${UUID.randomUUID().toString().take(8)}$SEPARATOR${sanitise(displayName)}")
        try {
            target.writeBytes(bytes)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return Uri.fromFile(target).toString()
    }

    /** The file behind [uri] if it is one of the files this store copied, else null. */
    fun fileFor(uri: String?): File? = if (owns(uri)) fileOf(uri) else null

    /** True if [uri] is one of the files this store copied. */
    fun owns(uri: String?): Boolean {
        val file = fileOf(uri) ?: return false
        return file.parentFile?.canonicalFile == dir.canonicalFile
    }

    /** Deletes the copied file behind [uri]; does nothing for any other Uri. */
    fun delete(uri: String?) {
        if (owns(uri)) fileOf(uri)?.delete()
    }

    /** Deletes every copied file whose Uri is not in [referenced]. */
    fun sweepUnused(referenced: Set<String>) {
        dir.listFiles()?.forEach { f ->
            if (f.isFile && Uri.fromFile(f).toString() !in referenced) f.delete()
        }
    }

    /** The user-facing name of a copied file, or null if [uri] isn't one of ours. */
    fun nameOf(uri: String?): String? =
        if (owns(uri)) fileOf(uri)?.name?.substringAfter(SEPARATOR) else null

    private fun fileOf(uri: String?): File? {
        val u = uri?.toUri() ?: return null
        return if (u.scheme == "file") u.path?.let { File(it) } else null
    }

    private fun displayName(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun sanitise(name: String) = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(60).ifBlank { "sound" }

    companion object {
        const val MAX_BYTES = 20L * 1024 * 1024
        private const val BUFFER = 64 * 1024
        private const val SEPARATOR = "__"
    }
}
