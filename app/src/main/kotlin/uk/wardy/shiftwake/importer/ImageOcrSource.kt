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
import uk.wardy.shiftwake.core.roster.OcrWord
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
        return Extracted.Words.of(recogniseWords(image))
    }

    suspend fun recognise(bitmap: Bitmap): List<OcrWord> = recogniseWords(InputImage.fromBitmap(bitmap, 0))

    private suspend fun recogniseWords(image: InputImage): List<OcrWord> {
        val result = try {
            recogniser().process(image).await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ImportException("Couldn't read that file", e)
        }
        return result.textBlocks.flatMap { it.lines }.flatMap { it.elements }.mapNotNull { e ->
            val r = e.boundingBox ?: return@mapNotNull null
            OcrWord(e.text, r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
    }
}
