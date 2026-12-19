package uk.wardy.shiftwake.importer

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.wardy.shiftwake.core.roster.TextLine

/** Reads the text layer of a PDF; a page with none is rendered at 300 dpi and read by [ocr]. */
class PdfSource(private val context: Context, private val ocr: ImageOcrSource) : ImportSource {
    override suspend fun extract(uri: Uri): Extracted {
        PDFBoxResourceLoader.init(context.applicationContext)
        val lines = mutableListOf<TextLine>()
        var skipped = 0
        try {
            val doc = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { PDDocument.load(it) }
            } ?: throw ImportException("Couldn't read that file")
            doc.use {
                val pages = doc.numberOfPages
                skipped = (pages - MAX_PAGES).coerceAtLeast(0)
                val renderer = PDFRenderer(doc)
                for (page in 0 until minOf(pages, MAX_PAGES)) {
                    val text = withContext(Dispatchers.IO) {
                        PDFTextStripper().apply {
                            sortByPosition = true
                            startPage = page + 1
                            endPage = page + 1
                        }.getText(doc)
                    }
                    if (text.isNotBlank()) {
                        text.lines().filter { it.isNotBlank() }.forEachIndexed { i, l ->
                            lines.add(TextLine(l.trim(), page * PAGE_SPAN + i.toFloat()))
                        }
                    } else {
                        val bitmap = withContext(Dispatchers.IO) { renderer.renderImage(page, DPI / 72f) }
                        try {
                            ocr.recognise(bitmap).forEach { lines.add(TextLine(it.text, page * PAGE_SPAN + it.top)) }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        } catch (e: ImportException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ImportException("Couldn't read that file", e)
        }
        val notice = if (skipped > 0) "Only the first $MAX_PAGES pages were read ($skipped more skipped)." else null
        return Extracted.Lines(lines, notice)
    }

    private companion object {
        const val MAX_PAGES = 10
        const val DPI = 300f
        const val PAGE_SPAN = 1_000_000f
    }
}
