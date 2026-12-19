package uk.wardy.shiftwake

import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Emits [read] now and again whenever [key] changes (or the whole file is cleared), e.g. after a restore. */
fun <T> SharedPreferences.observe(key: String, read: SharedPreferences.() -> T): Flow<T> = callbackFlow {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, changed ->
        if (changed == key || changed == null) trySend(prefs.read())
    }
    trySend(read())
    registerOnSharedPreferenceChangeListener(listener)
    awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}.distinctUntilChanged()
