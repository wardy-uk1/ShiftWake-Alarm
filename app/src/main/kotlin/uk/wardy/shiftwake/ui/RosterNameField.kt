package uk.wardy.shiftwake.ui

import android.content.SharedPreferences
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import uk.wardy.shiftwake.observe
import uk.wardy.shiftwake.ui.importer.PREF_ROSTER_NAME

/** Settings field for your name as it appears on the roster; saved as you type, and follows outside changes (a restore). */
@Composable
fun RosterNameField(prefs: SharedPreferences) {
    val read = { prefs.getString(PREF_ROSTER_NAME, "").orEmpty() }
    val stored by remember(prefs) { prefs.observe(PREF_ROSTER_NAME) { read() } }.collectAsState(remember { read() })
    var name by remember { mutableStateOf(stored) }
    // Compare with what is saved now, not the emitted value: typing saves the trimmed text, and a late echo of an
    // earlier keystroke must not overwrite newer typing.
    LaunchedEffect(stored) {
        val saved = read()
        if (saved != name.trim()) name = saved
    }
    OutlinedTextField(
        value = name,
        onValueChange = {
            name = it
            prefs.edit().putString(PREF_ROSTER_NAME, it.trim()).apply()
        },
        singleLine = true,
        label = { Text("Your name on the roster") },
        supportingText = { Text("Used to pick your row when importing a roster that lists everyone") },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        modifier = Modifier.fillMaxWidth(),
    )
}
