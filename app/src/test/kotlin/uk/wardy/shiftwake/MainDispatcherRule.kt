package uk.wardy.shiftwake

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Installs a test Main dispatcher for one test, and tears everything down in a fixed order
 * once the test (and any Compose rule nested inside this one) has finished: registered cleanups
 * run last-in first-out (cancel a ViewModel's scope, then close its database), and only then
 * is Main reset. Declare it with `@get:Rule(order = 0)` and any Compose rule with `order = 1`,
 * so Compose has disposed its content before the cleanups run and no collector outlives its source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule : TestWatcher() {
    private val cleanups = mutableListOf<() -> Unit>()

    override fun starting(description: Description) {
        cleanups.clear()
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    /** Runs [block] after the test, before Main is reset. Later registrations run first. */
    fun onFinished(block: () -> Unit) {
        cleanups += block
    }

    /** Cancels [vm]'s scope after the test. Register it after the database it reads from. */
    fun <T : ViewModel> track(vm: T): T {
        onFinished { vm.viewModelScope.cancel() }
        return vm
    }

    override fun finished(description: Description) {
        try {
            cleanups.asReversed().forEach { runCatching(it) }
        } finally {
            cleanups.clear()
            Dispatchers.resetMain()
        }
    }
}
