package uk.wardy.shiftwake.update

import android.content.SharedPreferences
import kotlinx.coroutines.flow.Flow
import uk.wardy.shiftwake.observe

/** Only this one is saved in a backup; the rest is bookkeeping for the daily check. */
const val PREF_UPDATE_AUTO_CHECK = "update_auto_check"
const val PREF_UPDATE_LAST_CHECK = "update_last_check"
const val PREF_UPDATE_LAST_SEEN = "update_last_seen_version"
const val PREF_UPDATE_DISMISSED = "update_dismissed_version"

/** Update settings and bookkeeping in the credential-protected "settings" preferences. */
class UpdateStore(private val prefs: SharedPreferences) {
    /** Daily check on or off; on by default (and if the preferences can't be read). */
    var autoCheck: Boolean
        get() = try { prefs.getBoolean(PREF_UPDATE_AUTO_CHECK, true) } catch (e: Exception) { true }
        set(value) = prefs.edit().putBoolean(PREF_UPDATE_AUTO_CHECK, value).apply()

    /** When a check last got an answer from GitHub, in epoch milliseconds (0 = never). */
    var lastCheckMs: Long
        get() = try { prefs.getLong(PREF_UPDATE_LAST_CHECK, 0L) } catch (e: Exception) { 0L }
        set(value) = prefs.edit().putLong(PREF_UPDATE_LAST_CHECK, value).apply()

    /** The newest version already announced in a notification. */
    var lastSeenVersion: String?
        get() = try { prefs.getString(PREF_UPDATE_LAST_SEEN, null) } catch (e: Exception) { null }
        set(value) = prefs.edit().putString(PREF_UPDATE_LAST_SEEN, value).apply()

    /** The version the user said "Not now" to; it is not announced again. */
    var dismissedVersion: String?
        get() = try { prefs.getString(PREF_UPDATE_DISMISSED, null) } catch (e: Exception) { null }
        set(value) = prefs.edit().putString(PREF_UPDATE_DISMISSED, value).apply()

    val autoCheckFlow: Flow<Boolean> get() = prefs.observe(PREF_UPDATE_AUTO_CHECK) { autoCheck }
    val lastCheckFlow: Flow<Long> get() = prefs.observe(PREF_UPDATE_LAST_CHECK) { lastCheckMs }

    private val SharedPreferences.autoCheck: Boolean get() = getBoolean(PREF_UPDATE_AUTO_CHECK, true)
    private val SharedPreferences.lastCheckMs: Long get() = getLong(PREF_UPDATE_LAST_CHECK, 0L)
}
