package uk.wardy.shiftwake.widget

/** Told by the scheduler whenever the registered alarm changes, so the widget can redraw. */
fun interface WidgetUpdater {
    fun update()

    companion object {
        val None = WidgetUpdater { }
    }
}
