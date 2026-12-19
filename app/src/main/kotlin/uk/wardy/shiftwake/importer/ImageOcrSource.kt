package uk.wardy.shiftwake.importer

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import uk.wardy.shiftwake.core.roster.TextLine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One piece of recognised text with its bounding box. */
internal data class OcrBox(val text: String, val left: Int, val top: Int, val bottom: Int)

/**
 * Joins boxes that sit on the same visual row (a table's date and shift cells often come back as separate
 * lines) into one line, left to right, with rows ordered top to bottom.
 */
internal fun groupIntoRows(boxes: List<OcrBox>): List<TextLine> {
    val rows = mutableListOf<MutableList<OcrBox>>()
    for (b in boxes.sortedBy { it.top }) {
        val row = rows.lastOrNull()?.takeIf { r ->
            val centre = (b.top + b.bottom) / 2
            val first = r.first()
            centre in first.top..first.bottom
        }
        if (row != null) row.add(b) else rows.add(mutableListOf(b))
    }
    return rows.map { r ->
        TextLine(r.sortedBy { it.left }.joinToString(" ") { it.text.trim() }, r.first().top.toFloat())
    }
}

/** Reads text from a screenshot or photo with ML Kit's bundled Latin model (on device, no network). */
class ImageOcrSource(private val context: Context) : ImportSource {
    private var client: TextRecognizer? = null

    @Synchronized
    private fun recogniser(): TextRecognizer =
        client ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { client = it }

    /** Releases the model; the next read loads it again. */
    @Synchronized
    fun close() {
        client?.close()
        client = null
    }

    override suspend fun extract(uri: Uri): Extracted {
        val image = try {
            withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) }
        } catch (e: java.io.IOException) {
            throw ImportException("Couldn't read that file", e)
        }
        return Extracted.Lines(recognise(image))
    }

    suspend fun recognise(bitmap: Bitmap): List<TextLine> = recognise(InputImage.fromBitmap(bitmap, 0))

    private suspend fun recognise(image: InputImage): List<TextLine> {
        val result = try {
            recogniser().process(image).await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ImportException("Couldn't read that file", e)
        }
        val boxes = result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val r = line.boundingBox ?: return@mapNotNull null
            OcrBox(line.text, r.left, r.top, r.bottom)
        }
        return groupIntoRows(boxes)
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
    }
}
