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
import uk.wardy.shiftwake.ShiftWakeApp
import java.time.LocalDate
import java.time.LocalTime

/** What [RingActivity] shows; published by [RingService] (same process) while an alarm is ringing. */
data class RingUi(val label: String, val start: LocalTime, val canSnooze: Boolean, val snoozeMinutes: Int)

/**
 * Rings an alarm: looping alarm sound ramping 20% to 100% over 30 s, optional vibration, a wake lock and a
 * full-screen-intent notification. Direct-boot aware and database-free unless the DB happens to be readable:
 * if the shift type cannot be read it rings with [RingConfig.fallback]. After 10 minutes it counts as a snooze.
 */
class RingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ringJob: Job? = null
    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var shiftDate: LocalDate = LocalDate.EPOCH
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
            ACTION_SNOOZE -> scope.launch { snoozeNow() }
            ACTION_DISMISS -> scope.launch { dismissNow() }
            else -> begin(intent)
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent?) {
        // A new alarm while one is ringing replaces it.
        ringJob?.cancel()
        releaseSound()
        shiftDate = LocalDate.ofEpochDay(intent?.getLongExtra(EXTRA_SHIFT_DATE, 0) ?: 0)
        shiftStart = LocalTime.ofSecondOfDay((intent?.getIntExtra(EXTRA_SHIFT_START_SECOND, 0) ?: 0).toLong())
        snoozeCount = intent?.getIntExtra(EXTRA_SNOOZE_COUNT, 0) ?: 0
        val cachedLabel = intent?.getStringExtra(EXTRA_LABEL)
        config = RingConfig.fallback(cachedLabel)

        publish()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
        )
        acquireWakeLock()

        ringJob = scope.launch {
            // The database is unreadable before first unlock; do not let that delay the alarm.
            config = withTimeoutOrNull(CONFIG_TIMEOUT_MS) {
                loadRingConfig({ graph.repository.currentResolver() }, shiftDate, shiftStart, cachedLabel)
            } ?: RingConfig.fallback(cachedLabel)
            publish()
            notificationManager().notify(NOTIFICATION_ID, notification())
            startSound()
            if (config.vibrate) startVibration()
            delay(AUTO_STOP_MS)
            Log.i(TAG, "Auto-stop after 10 minutes; counting as a snooze")
            snoozeNow()
        }
    }

    private suspend fun snoozeNow() {
        if (!controller.snooze(config, snoozeCount, shiftDate, shiftStart, config.label)) controller.dismiss()
        finishRinging()
    }

    private suspend fun dismissNow() {
        controller.dismiss()
        finishRinging()
    }

    private fun finishRinging() {
        ringJob?.cancel()
        releaseSound()
        ui.value = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publish() {
        ui.value = RingUi(config.label, shiftStart, snoozeCount < config.maxSnoozes, config.snoozeMinutes)
    }

    private suspend fun startSound() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val candidates = listOfNotNull(
            config.ringtoneUri?.let { Uri.parse(it) },
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
        )
        for (uri in candidates) {
            val mp = MediaPlayer()
            try {
                withContext(Dispatchers.IO) {
                    mp.setAudioAttributes(attrs)
                    mp.setDataSource(this@RingService, uri)
                    mp.isLooping = true
                    mp.setVolume(START_VOLUME, START_VOLUME)
                    mp.prepare()
                }
                mp.start()
                player = mp
                break
            } catch (e: CancellationException) {
                mp.release()
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not play $uri; trying next sound", e)
                mp.release()
            }
        }
        val mp = player ?: return
        // Ramp 20% to 100% over 30 s.
        var elapsed = 0L
        while (elapsed < RAMP_MS) {
            delay(RAMP_STEP_MS)
            elapsed += RAMP_STEP_MS
            val v = START_VOLUME + (1f - START_VOLUME) * (elapsed.toFloat() / RAMP_MS).coerceAtMost(1f)
            try {
                mp.setVolume(v, v)
            } catch (_: IllegalStateException) {
                return
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun startVibration() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 800), 0), attrs)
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
        if (wakeLock?.isHeld == true) return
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
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(config.label)
            .setContentText("Start ${shiftStart.format(RingFormat.time)}")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
        if (snoozeCount < config.maxSnoozes) {
            builder.addAction(0, "Snooze", actionIntent(ACTION_SNOOZE, 1, flags))
        }
        builder.addAction(0, "Dismiss", actionIntent(ACTION_DISMISS, 2, flags))
        return builder.build()
    }

    private fun actionIntent(action: String, code: Int, flags: Int) =
        PendingIntent.getService(this, code, Intent(this, RingService::class.java).setAction(action), flags)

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

        private val ui = MutableStateFlow<RingUi?>(null)

        /** The alarm currently ringing, or null. */
        val state: StateFlow<RingUi?> get() = ui

        fun startIntent(context: Context, shiftDateEpochDay: Long, shiftStartSecond: Int, snoozeCount: Int, label: String?) =
            Intent(context, RingService::class.java)
                .putExtra(EXTRA_SHIFT_DATE, shiftDateEpochDay)
                .putExtra(EXTRA_SHIFT_START_SECOND, shiftStartSecond)
                .putExtra(EXTRA_SNOOZE_COUNT, snoozeCount)
                .putExtra(EXTRA_LABEL, label)

        fun actionIntent(context: Context, action: String) =
            Intent(context, RingService::class.java).setAction(action)
    }
}
