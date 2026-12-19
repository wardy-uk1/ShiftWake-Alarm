package uk.wardy.shiftwake.core.roster

/** One recognised word with its bounding box, in pixels (or points for a PDF); y grows downwards. */
data class OcrWord(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centreX: Float get() = (left + right) / 2
    val centreY: Float get() = (top + bottom) / 2
    val height: Float get() = bottom - top
}

/** Words on the same visual row (centre inside the row's first word) joined left to right, rows top to bottom. */
fun List<OcrWord>.toLines(): List<TextLine> {
    val rows = mutableListOf<MutableList<OcrWord>>()
    for (w in sortedBy { it.top }) {
        val row = rows.lastOrNull()?.takeIf { r -> w.centreY in r.first().top..r.first().bottom }
        if (row != null) row.add(w) else rows.add(mutableListOf(w))
    }
    return rows.map { r -> TextLine(r.sortedBy { it.left }.joinToString(" ") { it.text.trim() }, r.first().top) }
}
