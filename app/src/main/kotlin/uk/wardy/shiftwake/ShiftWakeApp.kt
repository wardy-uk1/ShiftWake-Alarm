package uk.wardy.shiftwake

import android.app.Application

class ShiftWakeApp : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        graph.start()
    }
}
