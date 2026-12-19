package uk.wardy.shiftwake

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Test application: fixed clock, and no background start-up work racing the tests. */
class TestShiftWakeApp : ShiftWakeApp() {
    override fun createGraph() = AppGraph(this, Clock.fixed(TEST_NOW, ZoneOffset.UTC), fullScreenAllowedOverride = { true })

    override fun startGraph() = Unit

    companion object {
        val TEST_NOW: Instant = Instant.parse("2026-12-18T22:00:00Z")
    }
}
