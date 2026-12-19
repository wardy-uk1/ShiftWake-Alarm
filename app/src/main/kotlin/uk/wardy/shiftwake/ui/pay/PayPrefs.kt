package uk.wardy.shiftwake.ui.pay

import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import uk.wardy.shiftwake.core.pay.OvertimeMode
import uk.wardy.shiftwake.core.pay.PaySettings
import java.math.BigDecimal

const val PREF_PAY_HOURLY_PENCE = "pay_hourly_pence"
const val PREF_PAY_OVERTIME_MODE = "pay_overtime_mode"
const val PREF_PAY_OVERTIME_MULTIPLIER = "pay_overtime_multiplier"
const val PREF_PAY_OVERTIME_PENCE = "pay_overtime_pence"

val DEFAULT_OVERTIME_MULTIPLIER = BigDecimal("1.5")

/** The pay settings, kept in the "settings" preferences. A missing rate means "not set". */
class PayPrefs(private val prefs: SharedPreferences) {
    fun load(): PaySettings = try {
        PaySettings(
            hourlyRatePence = prefs.takeIf { it.contains(PREF_PAY_HOURLY_PENCE) }?.getLong(PREF_PAY_HOURLY_PENCE, 0)?.takeIf { it > 0 },
            overtimeMode = prefs.getString(PREF_PAY_OVERTIME_MODE, null)
                ?.let { stored -> OvertimeMode.entries.firstOrNull { it.name == stored } } ?: OvertimeMode.MULTIPLIER,
            overtimeMultiplier = prefs.getString(PREF_PAY_OVERTIME_MULTIPLIER, null)?.toBigDecimalOrNull()
                ?: DEFAULT_OVERTIME_MULTIPLIER,
            overtimeRatePence = prefs.takeIf { it.contains(PREF_PAY_OVERTIME_PENCE) }?.getLong(PREF_PAY_OVERTIME_PENCE, 0),
        )
    } catch (e: Exception) {
        PaySettings(null, OvertimeMode.MULTIPLIER, DEFAULT_OVERTIME_MULTIPLIER, null)
    }

    /** Emits the pay settings now and after every change to them. */
    val flow: Flow<PaySettings> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key.startsWith("pay_")) trySend(load())
        }
        trySend(load())
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun save(s: PaySettings) {
        prefs.edit().apply {
            s.hourlyRatePence.let { if (it == null || it <= 0) remove(PREF_PAY_HOURLY_PENCE) else putLong(PREF_PAY_HOURLY_PENCE, it) }
            putString(PREF_PAY_OVERTIME_MODE, s.overtimeMode.name)
            putString(PREF_PAY_OVERTIME_MULTIPLIER, s.overtimeMultiplier.toPlainString())
            s.overtimeRatePence.let { if (it == null) remove(PREF_PAY_OVERTIME_PENCE) else putLong(PREF_PAY_OVERTIME_PENCE, it) }
        }.apply()
    }
}
