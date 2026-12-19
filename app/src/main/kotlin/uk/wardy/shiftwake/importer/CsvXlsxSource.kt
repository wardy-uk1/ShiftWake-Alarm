package uk.wardy.shiftwake.importer

import android.net.Uri
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import uk.wardy.shiftwake.core.roster.CellNormaliser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Reads CSV and XLSX into rows of normalised cell text (dates dd/MM/yyyy, times HH:mm). The format is told
 * apart by content: an XLSX is a zip, so it starts with "PK".
 *
 * XLSX uses a small reader (ZipInputStream and XmlPullParser) rather than fastexcel-reader, which needs
 * javax.xml.stream, missing on Android.
 */
class CsvXlsxSource(private val open: (Uri) -> InputStream?) : ImportSource {
    override suspend fun extract(uri: Uri): Extracted = withContext(Dispatchers.IO) {
        val bytes = try {
            open(uri)?.use { it.readBytes() }
        } catch (e: java.io.IOException) {
            throw ImportException("Couldn't read that file", e)
        } ?: throw ImportException("Couldn't read that file")
        Extracted.Rows(parse(bytes))
    }

    fun parse(bytes: ByteArray): List<List<String>> = try {
        val rows = if (bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            XlsxReader.read(bytes)
        } else {
            CsvReader.read(bytes.toString(Charsets.UTF_8))
        }
        rows.map { row -> row.map { CellNormaliser.normalise(it) } }.filter { r -> r.any { it.isNotEmpty() } }
    } catch (e: ImportException) {
        throw e
    } catch (e: Exception) {
        throw ImportException("Couldn't read that file", e)
    }
}

internal object CsvReader {
    fun read(raw: String): List<List<String>> {
        val text = raw.removePrefix("\uFEFF")
        val first = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val delimiter = listOf(',', ';', '\t').maxBy { d -> first.count { it == d } }
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endCell() { row.add(cell.toString()); cell.clear() }
        fun endRow() { endCell(); rows.add(row); row = mutableListOf() }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                quoted -> cell.append(c)
                c == delimiter -> endCell()
                c == '\r' -> { if (text.getOrNull(i + 1) == '\n') i++; endRow() }
                c == '\n' -> endRow()
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}

internal object XlsxReader {
    private val BUILT_IN_DATE_TIME = (14..22).toSet() + (45..47).toSet()

    fun read(bytes: ByteArray): List<List<String>> {
        var sheet: ByteArray? = null
        var sheetName = ""
        var shared: ByteArray? = null
        var styles: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                when {
                    e.name == "xl/sharedStrings.xml" -> shared = zip.readBytes()
                    e.name == "xl/styles.xml" -> styles = zip.readBytes()
                    e.name.startsWith("xl/worksheets/") && e.name.endsWith(".xml") ->
                        // sheet1 wins; otherwise the first by name.
                        if (sheet == null || e.name == "xl/worksheets/sheet1.xml" ||
                            (sheetName != "xl/worksheets/sheet1.xml" && e.name < sheetName)
                        ) {
                            sheet = zip.readBytes()
                            sheetName = e.name
                        }
                }
            }
        }
        val data = sheet ?: throw ImportException("Couldn't read that file")
        val strings = shared?.let { sharedStrings(it) }.orEmpty()
        val dateStyles = styles?.let { dateStyleIndexes(it) }.orEmpty()
        return sheetRows(data, strings, dateStyles)
    }

    private fun parser(bytes: ByteArray): XmlPullParser =
        Xml.newPullParser().apply { setInput(ByteArrayInputStream(bytes), "UTF-8") }

    /** Text of each <si>: all <t> runs joined (rich text has several, phonetic <rPh> runs are skipped). */
    private fun sharedStrings(bytes: ByteArray): List<String> {
        val p = parser(bytes)
        val out = mutableListOf<String>()
        var current: StringBuilder? = null
        var inT = false
        var phonetic = 0
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "si" -> current = StringBuilder()
                    "rPh" -> phonetic++
                    "t" -> inT = phonetic == 0
                }
                XmlPullParser.TEXT -> if (inT) current?.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "t" -> inT = false
                    "rPh" -> phonetic--
                    "si" -> { out.add(current.toString()); current = null }
                }
            }
        }
        return out
    }

    /** Indexes into cellXfs whose number format is a date or time. */
    private fun dateStyleIndexes(bytes: ByteArray): Set<Int> {
        val p = parser(bytes)
        val customDate = mutableSetOf<Int>()
        val xfFormats = mutableListOf<Int>()
        var inCellXfs = false
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG) {
                when (p.name) {
                    "numFmt" -> {
                        val id = p.getAttributeValue(null, "numFmtId")?.toIntOrNull()
                        if (id != null && isDateFormat(p.getAttributeValue(null, "formatCode").orEmpty())) customDate.add(id)
                    }
                    "cellXfs" -> inCellXfs = true
                    "xf" -> if (inCellXfs) xfFormats.add(p.getAttributeValue(null, "numFmtId")?.toIntOrNull() ?: 0)
                }
            } else if (p.eventType == XmlPullParser.END_TAG && p.name == "cellXfs") {
                inCellXfs = false
            }
        }
        return xfFormats.withIndex().filter { it.value in BUILT_IN_DATE_TIME || it.value in customDate }.map { it.index }.toSet()
    }

    /** A custom format is a date/time one when it has d, m, y, h or s outside quotes, brackets and escapes. */
    private fun isDateFormat(code: String): Boolean {
        val stripped = code.replace(Regex("\"[^\"]*\"|\\[[^\\]]*]|\\\\."), "")
        return stripped.any { it.lowercaseChar() in "dmyhs" }
    }

    private fun sheetRows(bytes: ByteArray, strings: List<String>, dateStyles: Set<Int>): List<List<String>> {
        val p = parser(bytes)
        val rows = mutableListOf<List<String>>()
        var row: MutableList<String>? = null
        var col = 0
        var type: String? = null
        var style = 0
        var value = StringBuilder()
        var inValue = false
        fun finishCell() {
            val v = value.toString()
            val text = when (type) {
                "s" -> v.trim().toIntOrNull()?.let { strings.getOrNull(it) }.orEmpty()
                "inlineStr", "str", "e" -> v
                "b" -> if (v.trim() == "1") "TRUE" else "FALSE"
                else -> v.trim().toDoubleOrNull()?.let { d ->
                    if (style in dateStyles) CellNormaliser.fromExcelSerial(d)
                    else if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else v.trim()
                } ?: v
            }
            val r = row ?: return
            while (r.size < col) r.add("")
            r.add(text)
        }
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> row = mutableListOf()
                    "c" -> {
                        col = columnIndex(p.getAttributeValue(null, "r")) ?: row?.size ?: 0
                        type = p.getAttributeValue(null, "t")
                        style = p.getAttributeValue(null, "s")?.toIntOrNull() ?: 0
                        value = StringBuilder()
                    }
                    "v", "t" -> inValue = true
                }
                XmlPullParser.TEXT -> if (inValue) value.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "v", "t" -> inValue = false
                    "c" -> finishCell()
                    "row" -> { row?.let { rows.add(it) }; row = null }
                }
            }
        }
        return rows
    }

    /** "C12" gives 2 (zero-based column). */
    private fun columnIndex(ref: String?): Int? {
        val letters = ref?.takeWhile { it.isLetter() }?.uppercase().orEmpty()
        if (letters.isEmpty()) return null
        return letters.fold(0) { acc, c -> acc * 26 + (c - 'A' + 1) } - 1
    }
}
