package uk.wardy.shiftwake.ui.settings

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.backup.BackupException
import uk.wardy.shiftwake.backup.BackupPlan
import uk.wardy.shiftwake.backup.BackupReader
import uk.wardy.shiftwake.backup.BackupRestorer
import uk.wardy.shiftwake.backup.BackupSummary
import uk.wardy.shiftwake.backup.BackupWriter
import uk.wardy.shiftwake.backup.toBackupLabel
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.ZoneId

/** The "settings" preference holding the date of the last saved backup (not itself part of a backup). */
const val PREF_LAST_BACKUP = "last_backup"

data class BackupUi(
    val lastBackup: LocalDate? = null,
    /** Set while the user is asked to confirm a restore. */
    val pending: BackupSummary? = null,
    val busy: Boolean = false,
)

/** Save and restore for the Backup & restore settings section. Files are opened through [openIn] and [openOut]. */
class BackupViewModel(
    private val writer: BackupWriter,
    private val restorer: BackupRestorer,
    private val prefs: SharedPreferences,
    private val zone: ZoneId,
    private val today: () -> LocalDate,
    private val openIn: (Uri) -> InputStream?,
    private val openOut: (Uri) -> OutputStream?,
) : ViewModel() {
    private val _ui = MutableStateFlow(BackupUi(lastBackup = storedLastBackup()))
    val ui: StateFlow<BackupUi> = _ui

    private val _messages = Channel<String>(Channel.BUFFERED)

    /** One-off messages for the snackbar. */
    val messages = _messages.receiveAsFlow()

    private var plan: BackupPlan? = null

    fun suggestedName(): String = writer.suggestedName(zone)

    private fun storedLastBackup(): LocalDate? = try {
        prefs.getString(PREF_LAST_BACKUP, null)?.let(LocalDate::parse)
    } catch (e: Exception) {
        null
    }

    /** [uri] is null when the user backed out of the file picker. */
    fun save(uri: Uri?) {
        if (uri == null || _ui.value.busy) return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            val message = try {
                withContext(Dispatchers.IO) {
                    (openOut(uri) ?: throw java.io.IOException("Can't open that file.")).use { writer.write(it) }
                }
                val date = today()
                prefs.edit().putString(PREF_LAST_BACKUP, date.toString()).apply()
                _ui.update { it.copy(lastBackup = date) }
                "Backup saved"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Couldn't save the backup"
            }
            _ui.update { it.copy(busy = false) }
            _messages.trySend(message)
        }
    }

    /** Reads and checks the chosen file, then asks for confirmation. Nothing changes yet. */
    fun load(uri: Uri?) {
        if (uri == null || _ui.value.busy) return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val read = withContext(Dispatchers.IO) {
                    (openIn(uri) ?: throw java.io.IOException("Can't open that file.")).use { BackupReader.read(it, zone) }
                }
                plan = read
                _ui.update { it.copy(busy = false, pending = read.summary(zone)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupException) {
                _ui.update { it.copy(busy = false) }
                _messages.trySend(e.message ?: "That backup can't be used")
            } catch (e: Exception) {
                _ui.update { it.copy(busy = false) }
                _messages.trySend("Couldn't read that file")
            }
        }
    }

    fun cancelRestore() {
        plan = null
        _ui.update { it.copy(pending = null) }
    }

    fun confirmRestore() {
        val p = plan ?: return
        plan = null
        _ui.update { it.copy(pending = null, busy = true) }
        viewModelScope.launch {
            val message = try {
                restorer.restore(p)
                "Backup restored"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Couldn't restore the backup. Nothing was changed."
            }
            _ui.update { it.copy(busy = false) }
            _messages.trySend(message)
        }
    }

    companion object {
        fun factory(graph: AppGraph, context: Context): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val resolver = context.applicationContext.contentResolver
                BackupViewModel(
                    graph.backupWriter, graph.backupRestorer, graph.settings, graph.zone,
                    today = { LocalDate.now(graph.clock.withZone(graph.zone)) },
                    openIn = { resolver.openInputStream(it) },
                    openOut = { resolver.openOutputStream(it, "wt") },
                )
            }
        }
    }
}

/** Settings > Backup & restore. Messages go to [snackbar]. */
@Composable
fun BackupSection(vm: BackupViewModel, snackbar: SnackbarHostState) {
    val ui by vm.ui.collectAsState()
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { vm.save(it) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { vm.load(it) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Backup & restore", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            "Saves your rota, settings and alarm sounds to a file you keep. Nothing goes online.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            ui.lastBackup?.let { "Last backup: ${it.toBackupLabel()}" } ?: "No backup saved yet",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = { save.launch(vm.suggestedName()) }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Save backup…")
        }
        OutlinedButton(
            onClick = { restore.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
            enabled = !ui.busy,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        ) { Text("Restore from backup…") }
    }

    ui.pending?.let { summary ->
        AlertDialog(
            onDismissRequest = vm::cancelRestore,
            title = { Text("Restore backup?") },
            text = { Text(summary.message()) },
            confirmButton = { TextButton(onClick = vm::confirmRestore) { Text("Restore") } },
            dismissButton = { TextButton(onClick = vm::cancelRestore) { Text("Cancel") } },
        )
    }
}
