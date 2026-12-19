package uk.wardy.shiftwake

import android.os.Looper
import kotlinx.coroutines.Job
import org.robolectric.Shadows.shadowOf

/**
 * Waits for [jobs] without blocking Robolectric's main thread: SharedPreferences.commit() in a background
 * coroutine is run on the main thread by Robolectric, so a plain runBlocking { join() } would deadlock.
 */
fun awaitJobs(vararg jobs: Job, timeoutMs: Long = 30_000) {
    val end = System.currentTimeMillis() + timeoutMs
    while (jobs.any { !it.isCompleted }) {
        shadowOf(Looper.getMainLooper()).idle()
        check(System.currentTimeMillis() < end) { "Background job did not finish within ${timeoutMs}ms" }
        Thread.sleep(2)
    }
    shadowOf(Looper.getMainLooper()).idle()
}
