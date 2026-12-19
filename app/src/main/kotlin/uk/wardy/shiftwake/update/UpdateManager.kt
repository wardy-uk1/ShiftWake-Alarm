package uk.wardy.shiftwake.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uk.wardy.shiftwake.core.update.ReleaseInfo
import java.time.Clock

/** Runs update checks, remembers the answer and announces a new version once. */
class UpdateManager(
    private val store: UpdateStore,
    private val checker: UpdateChecker,
    private val notifier: UpdateNotifier,
    private val clock: Clock,
) {
    private val _latest = MutableStateFlow<ReleaseInfo?>(null)

    /** The newest release found by the last check in this process, if it is newer than the running app. */
    val latest: StateFlow<ReleaseInfo?> = _latest

    /**
     * Checks GitHub. A check that gets an answer counts as "last checked". With [notify], a version that is
     * newer, not dismissed and not announced before gets one notification.
     */
    suspend fun check(notify: Boolean): CheckResult {
        val result = checker.check()
        when (result) {
            is CheckResult.Failed -> Unit
            is CheckResult.UpToDate, is CheckResult.NoAppFile -> {
                store.lastCheckMs = clock.millis()
                _latest.value = null
            }
            is CheckResult.Available -> {
                store.lastCheckMs = clock.millis()
                _latest.value = result.info
                val version = result.info.version
                if (notify && version != store.dismissedVersion && version != store.lastSeenVersion) {
                    // Only once it was really posted: with notifications off, a later check tries again.
                    if (notifier.notifyAvailable(version)) store.lastSeenVersion = version
                }
            }
        }
        return result
    }

    fun dismiss(version: String) {
        store.dismissedVersion = version
        notifier.clearAvailable()
    }
}
