package uk.wardy.shiftwake.ring

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uk.wardy.shiftwake.R
import uk.wardy.shiftwake.ShiftWakeApp
import java.time.LocalDate
import java.time.LocalTime

/** What [RingActivity] shows; published by [RingService] (same process) while an alarm is ringing. */
data class RingUi(
    val label: String,
    val shiftDate: LocalDate,
    val start: LocalTime,
    val snoozeCount: Int,
    val canSnooze: Boolean,
    val snoozeMinutes: Int,
)

/**
 * Rings an alarm: looping alarm sound ramping 20% to 100% over 30 s, optional vibration, a wake lock and a
 * full-screen-intent notification. Direct-boot aware and database-free unless the DB happens to be readable:
 * if the shift type cannot be read it rings with [RingConfig.fallback]. After 10 minutes it counts as a snooze.
 * Snooze/Dismiss intents carry the identity of the alarm they were meant for and are ignored if it is not the
 * one ringing now.
 */
class RingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ringJob: Job? = null
    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var ringing = false
    /** Bumped by every [begin]; an older alarm's completion must not stop a newer ring. */
    private var generation = 0
    private var volume = START_VOLUME
    private var candidateIndex = -1
    private var candidates: List<Candidate> = emptyList()

    private var shiftDate: LocalDate = LocalDate.ofEpochDay(0)
    private var shiftStart: LocalTime = LocalTime.MIDNIGHT
    private var snoozeCount = 0
    private var config = RingConfig.fallback(null)

    private val graph get() = (applicationContext as ShiftWakeApp).graph
    private val controller by lazy {
        RingController(
            snoozes = graph.snoozes,
            registerSnooze = { s, label -> graph.scheduler.registerSnooze(s, label) },
            reschedule = { graph.requestReschedule() },
            clock = graph.clock,
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SNOOZE, ACTION_DISMISS -> handleAction(intent)
            else -> begin(intent)
        }
        return START_NOT_STICKY
    }

    private fun handleAction(intent: Intent) {
        val matches = ringing &&
            intent.getLongExtra(EXTRA_SHIFT_DATE, Long.MIN_VALUE) == shiftDate.toEpochDay() &&
            intent.getIntExtra(EXTRA_SHIFT_START_SECOND, -1) == shiftStart.toSecondOfDay() &&
            intent.getIntExtra(EXTRA_SNOOZE_COUNT, -1) == snoozeCount
        if (matches) {
            finish(snooze = intent.action == ACTION_SNOOZE)
        } else if (!ringing) {
            stopSelf() // a stale action reached an idle service
        }
    }

    private fun begin(intent: Intent?) {
        // A new alarm while one is ringing replaces it.
        generation++
        ringJob?.cancel()
        releaseSound()
        shiftDate = LocalDate.ofEpochDay(intent?.getLongExtra(EXTRA_SHIFT_DATE, 0) ?: 0)
        shiftStart = LocalTime.ofSecondOfDay((intent?.getIntExtra(EXTRA_SHIFT_START_SECOND, 0) ?: 0).toLong())
        snoozeCount = intent?.getIntExtra(EXTRA_SNOOZE_COUNT, 0) ?: 0
        val cachedLabel = intent?.getStringExtra(EXTRA_LABEL)
        config = RingConfig.fallback(cachedLabel)
        ringing = true

        publish()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
        )
        acquireWakeLock()
        val startedAt = SystemClock.elapsedRealtime()
        val gen = generation

        ringJob = scope.launch {
            // The database is unreadable before first unlock; do not let that delay the alarm.
            config = withTimeoutOrNull(CONFIG_TIMEOUT_MS) {
                loadRingConfig({ graph.repository.currentResolver() }, shiftDate, shiftStart, cachedLabel)
            } ?: RingConfig.fallback(cachedLabel)
            publish()
            notificationManager().notify(NOTIFICATION_ID, notification())
            if (config.vibrate) startVibration()
            launch { ring(gen) }
            // Auto-stop is timed from the start of the ring, not from when the config was read.
            delay(AUTO_STOP_MS - (SystemClock.elapsedRealtime() - startedAt))
            Log.i(TAG, "Auto-stop after 10 minutes; counting as a snooze")
            finish(snooze = true)
        }
    }

    /** Ends the current ring: snoozes (or dismisses when the limit is reached / [snooze] is false). */
    private fun finish(snooze: Boolean) {
        if (!ringing) return
        ringing = false // a second tap or a late action now finds nothing ringing
        val gen = generation
        val date = shiftDate
        val start = shiftStart
        val cfg = config
        val count = snoozeCount
        ringJob?.cancel()
        releaseSound()
        ui.value = null
        scope.launch {
            if (!snooze || !controller.snooze(cfg, count, date, start)) controller.dismiss(date, start)
            graph.requestReschedule().join() // the controller's own reschedule is fire-and-forget; wait for the plan to settle
            actionDone.value += 1
            // Only stop if no newer alarm took over the service meanwhile.
            if (gen == generation && !ringing) {
                ServiceCompat.stopForeground(this@RingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun publish() {
        ui.value = RingUi(
            config.label, shiftDate, shiftStart, snoozeCount,
            snoozeCount < config.maxSnoozes, config.snoozeMinutes,
        )
    }

    private sealed interface Candidate {
        data class Sound(val uri: Uri) : Candidate
        data object Bundled : Candidate
    }

    /** Plays the first candidate that works and ramps the volume; an error moves on to the next candidate. */
    private suspend fun ring(gen: Int) {
        candidates = listOfNotNull(
            config.ringtoneUri?.let { Candidate.Sound(Uri.parse(it)) },
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)?.let { Candidate.Sound(it) },
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)?.let { Candidate.Sound(it) },
            Candidate.Bundled,
        )
        candidateIndex = -1
        volume = START_VOLUME
        if (!playNext(gen)) return
        // Ramp 20% to 100% over 30 s; touches whichever player is current.
        var elapsed = 0L
        while (elapsed < RAMP_MS) {
            delay(RAMP_STEP_MS)
            elapsed += RAMP_STEP_MS
            volume = START_VOLUME + (1f - START_VOLUME) * (elapsed.toFloat() / RAMP_MS).coerceAtMost(1f)
            try {
                player?.setVolume(volume, volume)
            } catch (_: IllegalStateException) {
            }
        }
    }

    private suspend fun playNext(gen: Int): Boolean {
        while (++candidateIndex < candidates.size) {
            val mp = MediaPlayer()
            try {
                withContext(Dispatchers.IO) {
                    mp.setAudioAttributes(ALARM_ATTRS)
                    when (val c = candidates[candidateIndex]) {
                        is Candidate.Sound -> mp.setDataSource(this@RingService, c.uri)
                        Candidate.Bundled -> resources.openRawResourceFd(R.raw.shiftwake_alarm).use {
                            mp.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                        }
                    }
                    mp.isLooping = true
                    mp.prepare()
                }
                if (gen != generation || !ringing) {
                    mp.release()
                    return false
                }
                mp.setVolume(volume, volume)
                mp.setOnErrorListener { failed, what, extra ->
                    Log.w(TAG, "Player error $what/$extra; trying next sound")
                    if (player === failed) player = null
                    failed.release()
                    scope.launch { if (gen == generation && ringing) playNext(gen) }
                    true
                }
                mp.start()
                player = mp
                return true
            } catch (e: CancellationException) {
                mp.release()
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not play ${candidates[candidateIndex]}; trying next sound", e)
                mp.release()
            }
        }
        Log.e(TAG, "No alarm sound could be played")
        return false
    }

    @Suppress("DEPRECATION")
    private fun startVibration() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 800), 0), ALARM_ATTRS)
    }

    private fun releaseSound() {
        player?.let {
            try {
                it.stop()
            } catch (_: IllegalStateException) {
            }
            it.release()
        }
        player = null
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
        vibrator?.cancel()
    }

    private fun acquireWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shiftwake:ring")
            .also { it.acquire(AUTO_STOP_MS + 60_000L) }
    }

    private fun notificationManager() = getSystemService(NotificationManager::class.java)

    private fun notification(): Notification {
        val manager = notificationManager()
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Alarm ringing", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, RingActivity::class.java), flags)
        val tap = PendingIntent.getActivity(this, 3, Intent(this, NotificationActionActivity::class.java), flags)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(config.label)
            .setContentText("Start ${shiftStart.format(RingFormat.time)}")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(tap)
            .setFullScreenIntent(open, true)
        if (snoozeCount < config.maxSnoozes) {
            builder.addAction(0, "Snooze", actionIntent(ACTION_SNOOZE, 1, flags))
        }
        builder.addAction(0, "Dismiss", actionIntent(ACTION_DISMISS, 2, flags))
        return builder.build()
    }

    /** Snooze/Dismiss go through [NotificationActionActivity] so the Clock backup can be dismissed too. */
    private fun actionIntent(action: String, code: Int, flags: Int) = PendingIntent.getActivity(
        this, code,
        Intent(this, NotificationActionActivity::class.java).setAction(action)
            .putExtras(actionIntent(this, action, shiftDate.toEpochDay(), shiftStart.toSecondOfDay(), snoozeCount)),
        flags,
    )

    override fun onDestroy() {
        ringJob?.cancel()
        releaseSound()
        wakeLock?.takeIf { it.isHeld }?.release()
        ui.value = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SNOOZE = "uk.wardy.shiftwake.SNOOZE"
        const val ACTION_DISMISS = "uk.wardy.shiftwake.DISMISS"
        const val CHANNEL_ID = "alarm_ringing"
        private const val EXTRA_SHIFT_DATE = "shiftDate"
        private const val EXTRA_SHIFT_START_SECOND = "shiftStartSecond"
        private const val EXTRA_SNOOZE_COUNT = "snoozeCount"
        private const val EXTRA_LABEL = "label"
        private const val NOTIFICATION_ID = 2001
        private const val START_VOLUME = 0.2f
        private const val RAMP_MS = 30_000L
        private const val RAMP_STEP_MS = 500L
        private const val AUTO_STOP_MS = 10 * 60_000L
        private const val CONFIG_TIMEOUT_MS = 3_000L
        private const val TAG = "RingService"
        private val ALARM_ATTRS: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        private val ui = MutableStateFlow<RingUi?>(null)

        /** Bumped each time a Dismiss/Snooze has been fully applied and the alarm re-planned. */
        internal val actionDone = MutableStateFlow(0)

        /** The alarm currently ringing, or null. */
        val state: StateFlow<RingUi?> get() = ui

        fun startIntent(context: Context, shiftDateEpochDay: Long, shiftStartSecond: Int, snoozeCount: Int, label: String?) =
            Intent(context, RingService::class.java)
                .putExtra(EXTRA_SHIFT_DATE, shiftDateEpochDay)
                .putExtra(EXTRA_SHIFT_START_SECOND, shiftStartSecond)
                .putExtra(EXTRA_SNOOZE_COUNT, snoozeCount)
                .putExtra(EXTRA_LABEL, label)

        fun actionIntent(context: Context, action: String, shiftDateEpochDay: Long, shiftStartSecond: Int, snoozeCount: Int) =
            Intent(context, RingService::class.java).setAction(action)
                .putExtra(EXTRA_SHIFT_DATE, shiftDateEpochDay)
                .putExtra(EXTRA_SHIFT_START_SECOND, shiftStartSecond)
                .putExtra(EXTRA_SNOOZE_COUNT, snoozeCount)
    }
}
