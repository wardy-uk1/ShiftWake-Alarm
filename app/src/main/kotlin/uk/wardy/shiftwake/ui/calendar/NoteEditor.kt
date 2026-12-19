package uk.wardy.shiftwake.ui.calendar

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import uk.wardy.shiftwake.data.MAX_NOTE_LENGTH
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

const val NOTE_FIELD_TAG = "noteField"
private val NOTE_TITLE_DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

/**
 * Add or edit the note for [date]: a multiline field of up to 500 characters with a counter.
 * Saving blank text removes the note. What is typed survives rotation.
 */
@Composable
fun NoteEditorDialog(
    date: LocalDate,
    initial: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Note for ${date.format(NOTE_TITLE_DATE)}") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(MAX_NOTE_LENGTH) },
                minLines = 3,
                maxLines = 8,
                label = { Text("Note") },
                supportingText = { Text("${text.length}/$MAX_NOTE_LENGTH") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().testTag(NOTE_FIELD_TAG),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
