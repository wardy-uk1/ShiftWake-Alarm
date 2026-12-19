package uk.wardy.shiftwake.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import uk.wardy.shiftwake.ShiftWakeApp
import java.util.concurrent.TimeUnit

/** The daily check. Whatever happens it reports success: a failed check is simply tried again tomorrow. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as ShiftWakeApp).graph
        if (graph.updateStore.autoCheck) graph.updates.check(notify = true)
        return Result.success()
    }
}

class UpdateScheduler(private val context: Context) {
    /** Queues the once-a-day check (needs a network) when [enabled], keeping an existing queue; cancels it otherwise. */
    fun sync(enabled: Boolean) {
        val work = WorkManager.getInstance(context)
        if (enabled) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            work.cancelUniqueWork(WORK_NAME)
        }
    }

    companion object {
        const val WORK_NAME = "update-check"
    }
}
