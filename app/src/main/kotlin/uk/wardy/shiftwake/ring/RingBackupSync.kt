package uk.wardy.shiftwake.ring

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import uk.wardy.shiftwake.AppGraph

/**
 * Called from a visible activity after the user's Dismiss/Snooze tap: dismisses the ringing alarm's Clock backup,
 * waits (briefly) for [RingService] to finish re-planning (snooze registered / next alarm chosen), then sets the
 * next backup if one is due.
 */
suspend fun syncBackupAfterRingAction(graph: AppGraph, actionsDoneBefore: Int) {
    graph.clockBackup.dismissForRing()
    withTimeoutOrNull(3_000) { RingService.actionDone.first { it > actionsDoneBefore } }
    graph.clockBackup.syncForeground()
}
