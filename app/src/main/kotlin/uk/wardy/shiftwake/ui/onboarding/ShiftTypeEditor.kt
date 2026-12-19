package uk.wardy.shiftwake.ui.onboarding

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.core.model.ShiftType
import java.time.LocalTime

/** Eight muted colours for shift types (the first six are the seeded types' colours). */
val ShiftColours: List<Int> = listOf(
    0xFF4F8FC0.toInt(), 0xFFC08A4F.toInt(), 0xFF7B6BB5.toInt(), 0xFF6B7280.toInt(),
    0xFF5FA37A.toInt(), 0xFFB5646B.toInt(), 0xFFA3A34F.toInt(), 0xFF4FA3A3.toInt(),
)

const val PREVIEW_MS = 5_000L

fun blankShiftType() = ShiftType(
    id = 0, name = "", shortCode = "", colorArgb = ShiftColours[0],
    start = LocalTime.of(9, 0), end = LocalTime.of(17, 0), alarmOffsetMinutes = 60,
    ringtoneUri = null, vibrate = true, snoozeMinutes = 9, maxSnoozes = 3, isWorking = true, unpaidBreakMinutes = 30,
)

/** Edit or create one shift type (put it inside a scrolling parent). State lives in rememberSaveable, so it survives rotation. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShiftTypeEditor(
    initial: ShiftType,
    vm: OnboardingViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var code by rememberSaveable { mutableStateOf(initial.shortCode) }
    var colour by rememberSaveable { mutableStateOf(initial.colorArgb) }
    var startSec by rememberSaveable { mutableStateOf(initial.start.toSecondOfDay()) }
    var endSec by rememberSaveable { mutableStateOf(initial.end.toSecondOfDay()) }
    var offset by rememberSaveable { mutableStateOf(initial.alarmOffsetMinutes) }
    var sound by rememberSaveable { mutableStateOf(initial.ringtoneUri) }
    var vibrate by rememberSaveable { mutableStateOf(initial.vibrate) }
    var snooze by rememberSaveable { mutableStateOf(initial.snoozeMinutes) }
    var maxSnoozes by rememberSaveable { mutableStateOf(initial.maxSnoozes) }
    var unpaidBreak by rememberSaveable { mutableStateOf(initial.unpaidBreakMinutes) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var soundMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var pickingTime by rememberSaveable { mutableStateOf<Int?>(null) } // 0 = start, 1 = end
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val preview = rememberSoundPreview()
    val context = LocalContext.current

    /** Deletes imported sounds in this editor that were replaced; [keep] is the one now chosen. */
    fun dropDraftSounds(keep: String? = null) {
        scope.launch { vm.discardDraftSounds(keep) }
    }

    fun close() {
        preview.stop()
        onClose()
    }

    val systemPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            val picked = r.data?.let { IntentCompat.getParcelableExtra(it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java) }
            sound = picked?.toString()
            dropDraftSounds()
            soundMessage = null
        }
    }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            vm.importSound(uri)
                .onSuccess {
                    sound = it
                    dropDraftSounds(keep = it)
                    soundMessage = null
                }
                .onFailure { soundMessage = it.message }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        OutlinedTextField(
            value = name, onValueChange = { name = it }, label = { Text("Name") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = code, onValueChange = { if (it.length <= 2) code = it }, label = { Text("Short code (1–2 characters)") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )

        Text("Colour", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShiftColours.forEach { c ->
                Box(
                    Modifier
                        .size(44.dp)
                        .background(Color(c), CircleShape)
                        .border(
                            if (c == colour) BorderStroke(3.dp, MaterialTheme.colorScheme.onBackground) else BorderStroke(0.dp, Color.Transparent),
                            CircleShape,
                        )
                        .semantics { contentDescription = if (c == colour) "Colour, selected" else "Colour" }
                        .clickable(role = Role.RadioButton) { colour = c },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { pickingTime = 0 }) { Text("Start ${formatTime(startSec)}") }
            OutlinedButton(onClick = { pickingTime = 1 }) { Text("End ${formatTime(endSec)}") }
        }

        Stepper(
            label = "Alarm before shift", value = offset, range = 0..240, step = 5,
            display = { "$it min" }, onChange = { offset = it },
        )

        if (initial.isWorking) {
            Stepper(
                label = "Unpaid break", value = unpaidBreak, range = 0..120, step = 5,
                display = { "$it min" }, onChange = { unpaidBreak = it },
            )
        }

        Text("Sound", style = MaterialTheme.typography.titleMedium)
        Text(soundLabel(context, sound, vm), color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { preview.stop(); sound = null; dropDraftSounds(); soundMessage = null }) { Text("Default alarm") }
            OutlinedButton(onClick = {
                preview.stop()
                systemPicker.launch(
                    Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, sound?.let(Uri::parse)),
                )
            }) { Text("Phone alarm sounds") }
            OutlinedButton(onClick = { preview.stop(); musicPicker.launch(arrayOf("audio/*")) }) { Text("Your own music…") }
            OutlinedButton(onClick = { preview.toggle(sound) }) { Text(if (preview.playing) "Stop" else "Preview 5 s") }
        }
        soundMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Vibrate", Modifier.weight(1f))
            Switch(checked = vibrate, onCheckedChange = { vibrate = it })
        }
        Stepper(
            label = "Snooze length", value = snooze, range = 1..30, step = 1,
            display = { "$it min" }, onChange = { snooze = it },
        )
        Stepper(
            label = "Max snoozes", value = maxSnoozes, range = 0..10, step = 1,
            display = { "$it" }, onChange = { maxSnoozes = it },
        )

        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                scope.launch {
                    val t = initial.copy(
                        name = name, shortCode = code, colorArgb = colour,
                        start = LocalTime.ofSecondOfDay(startSec.toLong()), end = LocalTime.ofSecondOfDay(endSec.toLong()),
                        alarmOffsetMinutes = offset, ringtoneUri = sound, vibrate = vibrate,
                        snoozeMinutes = snooze, maxSnoozes = maxSnoozes, unpaidBreakMinutes = unpaidBreak,
                    )
                    val problem = vm.saveShiftType(t)
                    if (problem == null) {
                        preview.stop()
                        onClose()
                    } else {
                        message = problem
                    }
                }
            }) { Text("Save") }
            OutlinedButton(onClick = ::close) { Text("Cancel") }
            if (initial.id != 0L) {
                TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${initial.name}?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        val problem = vm.deleteShiftType(initial.id)
                        if (problem == null) onClose() else message = problem
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
        )
    }

    pickingTime?.let { which ->
        val current = LocalTime.ofSecondOfDay((if (which == 0) startSec else endSec).toLong())
        Time24Dialog(
            title = if (which == 0) "Shift start" else "Shift end",
            initial = current,
            onDismiss = { pickingTime = null },
            onConfirm = { t ->
                if (which == 0) startSec = t.toSecondOfDay() else endSec = t.toSecondOfDay()
                pickingTime = null
            },
        )
    }
}

private fun formatTime(secondOfDay: Int) = LocalTime.ofSecondOfDay(secondOfDay.toLong()).toString()

private fun soundLabel(context: Context, uri: String?, vm: OnboardingViewModel): String {
    if (uri == null) return "Default alarm"
    vm.soundName(uri)?.let { return it }
    return try {
        RingtoneManager.getRingtone(context, Uri.parse(uri))?.getTitle(context) ?: "Chosen sound"
    } catch (_: Exception) {
        "Chosen sound"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Time24Dialog(title: String, initial: LocalTime, onDismiss: () -> Unit, onConfirm: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state, layoutType = TimePickerDefaults.layoutType()) },
        confirmButton = { TextButton(onClick = { onConfirm(LocalTime.of(state.hour, state.minute)) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A labelled − / + control that moves by [step] within [range]. */
@Composable
fun Stepper(
    label: String,
    value: Int,
    range: IntRange,
    step: Int,
    display: (Int) -> String,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f))
        OutlinedButton(
            onClick = { onChange((value - step).coerceAtLeast(range.first)) },
            enabled = value > range.first,
            modifier = Modifier.semantics { contentDescription = "Decrease $label" },
        ) { Text("−") }
        Text(display(value), Modifier.widthIn(min = 64.dp), style = MaterialTheme.typography.titleMedium)
        OutlinedButton(
            onClick = { onChange((value + step).coerceAtMost(range.last)) },
            enabled = value < range.last,
            modifier = Modifier.semantics { contentDescription = "Increase $label" },
        ) { Text("+") }
    }
}

/** Plays the chosen sound for [PREVIEW_MS], then stops. */
@Stable
class SoundPreview(private val context: Context) {
    var playing by mutableStateOf(false)
        private set
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val stopper = Runnable { stop() }

    fun toggle(uri: String?) {
        if (playing) {
            stop()
            return
        }
        val target = uri?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: return
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                setDataSource(context, target)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { stop() }
                setOnErrorListener { _, _, _ -> stop(); true }
                prepareAsync()
            }
            playing = true
            handler.postDelayed(stopper, PREVIEW_MS)
        } catch (_: Exception) {
            stop()
        }
    }

    fun stop() {
        handler.removeCallbacks(stopper)
        player?.let {
            try {
                it.release()
            } catch (_: Exception) {
            }
        }
        player = null
        playing = false
    }
}

@Composable
fun rememberSoundPreview(): SoundPreview {
    val context = LocalContext.current
    val preview = remember { SoundPreview(context) }
    DisposableEffect(preview) { onDispose { preview.stop() } }
    return preview
}
