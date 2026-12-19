package uk.wardy.shiftwake.widget

import kotlinx.coroutines.Job

/** Told by the scheduler whenever the registered alarm changes, so the widget can redraw. */
fun interface WidgetUpdater {
    /** Starts a redraw and returns the job that completes when it is done. */
    fun update(): Job

    companion object {
        val None = WidgetUpdater { Job().apply { complete() } }
    }
}
