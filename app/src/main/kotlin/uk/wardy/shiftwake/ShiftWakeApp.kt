package uk.wardy.shiftwake

import android.app.Application

open class ShiftWakeApp : Application() {
    val graph: AppGraph by lazy { createGraph() }

    override fun onCreate() {
        super.onCreate()
        startGraph()
    }

    protected open fun createGraph(): AppGraph = AppGraph(this)

    protected open fun startGraph() = graph.start()
}
