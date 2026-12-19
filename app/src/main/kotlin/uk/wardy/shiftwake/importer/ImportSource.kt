package uk.wardy.shiftwake.importer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import uk.wardy.shiftwake.core.roster.TextLine

/** What a source found in a file. [notice] is a short message for the user, e.g. that pages were skipped. */
sealed interface Extracted {
    val notice: String?

    data class Lines(val lines: List<TextLine>, override val notice: String? = null) : Extracted
    data class Rows(val rows: List<List<String>>, override val notice: String? = null) : Extracted
}

/** Reads one kind of file. Throws [ImportException] with a plain-English message when it can't. */
interface ImportSource {
    suspend fun extract(uri: Uri): Extracted
}

class ImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Picks the [ImportSource] for a file from its MIME type, then its file name. */
class ImportSources(private val context: Context) {
    private val csvXlsx by lazy { CsvXlsxSource { context.contentResolver.openInputStream(it) } }
    private val ocr by lazy { ImageOcrSource(context) }
    private val pdf by lazy { PdfSource(context, ocr) }

    fun forUri(uri: Uri): ImportSource {
        val mime = context.contentResolver.getType(uri).orEmpty()
        val name = displayName(uri).lowercase()
        return when {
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

    private companion object {
        val IMAGE_EXTENSIONS = listOf(".png", ".jpg", ".jpeg", ".webp", ".heic")
    }
}

/** The MIME types offered by the file picker. */
val IMPORT_MIME_TYPES = arrayOf(
    "text/csv",
    "text/comma-separated-values",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/pdf",
    "image/*",
)
