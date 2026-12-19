package uk.wardy.shiftwake.backup

import android.content.Context
import kotlinx.coroutines.flow.Flow
import uk.wardy.shiftwake.observe
import java.time.Instant

/** Backup state in device-protected prefs, so it is readable before first unlock (e.g. from the ring screen). */
class ClockBackupStore(context: Context) {
    private val prefs = context.createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The "Backup alarm in Clock app" setting; on by default. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** The Clock app could not handle our intents; no more attempts until the setting is changed. */
    var unsupported: Boolean
        get() = prefs.getBoolean(KEY_UNSUPPORTED, false)
        set(value) = prefs.edit().putBoolean(KEY_UNSUPPORTED, value).apply()

    /** Emits [enabled] now and after every change (including a restore). */
    val enabledFlow: Flow<Boolean> = prefs.observe(KEY_ENABLED) { enabled }

    /** Emits [unsupported] now and after every change. */
    val unsupportedFlow: Flow<Boolean> = prefs.observe(KEY_UNSUPPORTED) { unsupported }

    var record: BackupRecord?
        get() = if (!prefs.contains(KEY_INSTANT)) null else BackupRecord(
            label = prefs.getString(KEY_LABEL, "") ?: "",
            hour = prefs.getInt(KEY_HOUR, 0),
            minute = prefs.getInt(KEY_MINUTE, 0),
            instant = Instant.ofEpochMilli(prefs.getLong(KEY_INSTANT, 0)),
        )
        set(value) {
            val edit = prefs.edit()
            if (value == null) {
                edit.remove(KEY_LABEL).remove(KEY_HOUR).remove(KEY_MINUTE).remove(KEY_INSTANT)
            } else {
                edit.putString(KEY_LABEL, value.label).putInt(KEY_HOUR, value.hour)
                    .putInt(KEY_MINUTE, value.minute).putLong(KEY_INSTANT, value.instant.toEpochMilli())
            }
            edit.commit()
        }

    private companion object {
        const val PREFS = "clock_backup"
        const val KEY_ENABLED = "enabled"
        const val KEY_UNSUPPORTED = "unsupported"
        const val KEY_LABEL = "label"
        const val KEY_HOUR = "hour"
        const val KEY_MINUTE = "minute"
        const val KEY_INSTANT = "instant"
    }
}
