package uk.wardy.shiftwake.importer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.wardy.shiftwake.core.roster.OcrWord
import uk.wardy.shiftwake.core.roster.TextLine

/** What a source found in a file. [notice] is a short message for the user, e.g. that pages were skipped. */
sealed interface Extracted {
    val notice: String?

    data class Lines(val lines: List<TextLine>, override val notice: String? = null) : Extracted
    /** Positioned words per page (from OCR or a PDF's text layer), for reading a grid roster. */
    data class Words(val pages: List<List<OcrWord>>, override val notice: String? = null) : Extracted {
        companion object {
            fun of(words: List<OcrWord>, notice: String? = null) = Words(listOf(words), notice)
        }
    }
    data class Rows(val rows: List<List<String>>, override val notice: String? = null) : Extracted
}

const val MAX_FILE_BYTES = 15L * 1024 * 1024
const val MAX_ENTRY_BYTES = 30L * 1024 * 1024
const val MAX_TOTAL_BYTES = 60L * 1024 * 1024
const val MAX_ROWS = 2_000
const val MAX_COLUMNS = 64
const val TOO_BIG = "That file is too big to import"

/** Reads all of [input], throwing [ImportException] (TOO_BIG) as soon as it passes [limit] bytes. */
fun readBounded(input: java.io.InputStream, limit: Long): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        total += n
        if (total > limit) throw ImportException(TOO_BIG)
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** Reads one kind of file. Throws [ImportException] with a plain-English message when it can't. */
interface ImportSource {
    suspend fun extract(uri: Uri): Extracted
}

class ImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Picks the [ImportSource] for a file from its MIME type, then its file name. */
class ImportSources(private val context: Context) {
    private val csvXlsx by lazy { CsvXlsxSource(::fileSize) { context.contentResolver.openInputStream(it) } }
    private val ocr by lazy { ImageOcrSource(context) }
    private val pdf by lazy { PdfSource(context, ocr, ::fileSize) }

    /** Frees the OCR model when the import screen's ViewModel goes; it is reloaded on next use. */
    fun close() = ocr.close()

    /** Does content-resolver queries, so call it off the main thread. */
    suspend fun forUri(uri: Uri): ImportSource = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri).orEmpty()
        val name = displayName(uri).lowercase()
        when {
            mime == "application/pdf" || name.endsWith(".pdf") -> pdf
            mime.startsWith("image/") || IMAGE_EXTENSIONS.any { name.endsWith(it) } -> ocr
            else -> csvXlsx // CSV or XLSX: the reader tells them apart by content.
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull().orEmpty()

    private fun fileSize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        }
    }.getOrNull()

    private companion object {
        val IMAGE_EXTENSIONS = listOf(".png", ".jpg", ".jpeg", ".webp", ".heic")
    }
}

/** The MIME types offered by the file picker. */
val IMPORT_MIME_TYPES = arrayOf(
    "text/csv",
    "text/comma-separated-values",
    "text/plain",
    "application/vnd.ms-excel",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/pdf",
    "image/*",
    "application/octet-stream",
)
