package uk.wardy.shiftwake.importer

import android.net.Uri
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import uk.wardy.shiftwake.core.roster.CellNormaliser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream

/**
 * Reads CSV and XLSX into rows of normalised cell text (dates dd/MM/yyyy, times HH:mm). The format is told
 * apart by content: an XLSX is a zip, so it starts with "PK".
 *
 * XLSX uses a small reader (ZipInputStream and XmlPullParser) rather than fastexcel-reader, which needs
 * javax.xml.stream, missing on Android.
 */
class CsvXlsxSource(
    private val size: (Uri) -> Long? = { null },
    private val open: (Uri) -> InputStream?,
) : ImportSource {
    override suspend fun extract(uri: Uri): Extracted = withContext(Dispatchers.IO) {
        if ((size(uri) ?: 0L) > MAX_FILE_BYTES) throw ImportException(TOO_BIG)
        val bytes = try {
            open(uri)?.use { readBounded(it, MAX_FILE_BYTES) }
        } catch (e: java.io.IOException) {
            throw ImportException("Couldn't read that file", e)
        } ?: throw ImportException("Couldn't read that file")
        val rows = parse(bytes)
        Extracted.Rows(rows, if (rows.size >= MAX_ROWS) "Only the first $MAX_ROWS rows were read." else null)
    }

    /** Rows of normalised cells, at most [MAX_ROWS] rows of [MAX_COLUMNS] columns. */
    fun parse(bytes: ByteArray): List<List<String>> = try {
        val rows = if (bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            XlsxReader.read(bytes)
        } else {
            CsvReader.read(bytes.toString(Charsets.UTF_8))
        }
        rows.asSequence()
            .map { row -> row.take(MAX_COLUMNS).map { CellNormaliser.normalise(it) } }
            .filter { r -> r.any { it.isNotEmpty() } }
            .take(MAX_ROWS)
            .toList()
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
        while (i < text.length && rows.size <= MAX_ROWS * 2) {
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
        val files = mutableMapOf<String, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val wanted = e.name == "xl/workbook.xml" || e.name == "xl/_rels/workbook.xml.rels" ||
                    e.name == "xl/sharedStrings.xml" || e.name == "xl/styles.xml" ||
                    (e.name.startsWith("xl/worksheets/") && e.name.endsWith(".xml"))
                if (!wanted) continue
                val data = readBounded(zip, MAX_ENTRY_BYTES)
                total += data.size
                if (total > MAX_TOTAL_BYTES) throw ImportException(TOO_BIG)
                files[e.name] = data
            }
        }
        val sheetName = firstSheetPath(files) ?: throw ImportException("Couldn't read that file")
        val data = files[sheetName] ?: throw ImportException("Couldn't read that file")
        val strings = files["xl/sharedStrings.xml"]?.let { sharedStrings(it) }.orEmpty()
        val dateStyles = files["xl/styles.xml"]?.let { dateStyleIndexes(it) }.orEmpty()
        val date1904 = files["xl/workbook.xml"]?.let { isDate1904(it) } ?: false
        return sheetRows(data, strings, dateStyles, date1904)
    }

    /** The first sheet in workbook order, via its relationship; falls back to sheet1, then the first by name. */
    private fun firstSheetPath(files: Map<String, ByteArray>): String? {
        val fromWorkbook = runCatching {
            val wb = files["xl/workbook.xml"] ?: return@runCatching null
            val rels = files["xl/_rels/workbook.xml.rels"] ?: return@runCatching null
            var rid: String? = null
            val p = parser(wb)
            while (rid == null && p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.eventType == XmlPullParser.START_TAG && p.name == "sheet") {
                    for (i in 0 until p.attributeCount) {
                        if (p.getAttributeName(i).substringAfterLast(':') == "id") rid = p.getAttributeValue(i)
                    }
                }
            }
            val r = parser(rels)
            var target: String? = null
            while (target == null && r.next() != XmlPullParser.END_DOCUMENT) {
                if (r.eventType == XmlPullParser.START_TAG && r.name == "Relationship" &&
                    r.getAttributeValue(null, "Id") == rid
                ) target = r.getAttributeValue(null, "Target")
            }
            target?.let { if (it.startsWith("/")) it.removePrefix("/") else "xl/$it" }
        }.getOrNull()
        if (fromWorkbook != null && fromWorkbook in files) return fromWorkbook
        if ("xl/worksheets/sheet1.xml" in files) return "xl/worksheets/sheet1.xml"
        return files.keys.filter { it.startsWith("xl/worksheets/") }.minOrNull()
    }

    private fun isDate1904(bytes: ByteArray): Boolean = runCatching {
        val p = parser(bytes)
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && p.name == "workbookPr") {
                val v = p.getAttributeValue(null, "date1904")
                return@runCatching v == "1" || v.equals("true", ignoreCase = true)
            }
        }
        false
    }.getOrDefault(false)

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

    private fun sheetRows(bytes: ByteArray, strings: List<String>, dateStyles: Set<Int>, date1904: Boolean): List<List<String>> {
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
                    if (style in dateStyles) CellNormaliser.fromExcelSerial(d, date1904)
                    else if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else v.trim()
                } ?: v
            }
            val r = row ?: return
            if (col >= MAX_COLUMNS) return // also stops "XFD1" padding a row with 16,000 blanks
            while (r.size < col) r.add("")
            r.add(text)
        }
        while (rows.size < MAX_ROWS * 2 && p.next() != XmlPullParser.END_DOCUMENT) {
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
