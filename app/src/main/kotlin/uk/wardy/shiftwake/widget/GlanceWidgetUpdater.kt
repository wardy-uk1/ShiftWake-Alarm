package uk.wardy.shiftwake.widget

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Redraws every placed [ShiftWidget]; failures are logged and never reach the alarm scheduling. */
class GlanceWidgetUpdater(private val context: Context) : WidgetUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun update(): Job =
        scope.launch {
            try {
                ShiftWidget().updateAll(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Widget update failed", e)
            }
        }

    private companion object {
        const val TAG = "GlanceWidgetUpdater"
    }
}
