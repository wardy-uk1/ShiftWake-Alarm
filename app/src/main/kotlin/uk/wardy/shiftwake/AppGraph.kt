package uk.wardy.shiftwake

import android.content.Context
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb

/** Manual dependency graph; one instance is held by [ShiftWakeApp]. */
class AppGraph(private val context: Context) {
    val db: ShiftWakeDb by lazy { ShiftWakeDb.create(context) }
    val repository: RotaRepository by lazy { RotaRepository(db) }
}
