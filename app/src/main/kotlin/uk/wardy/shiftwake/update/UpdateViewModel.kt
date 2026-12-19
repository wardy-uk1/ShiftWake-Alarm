package uk.wardy.shiftwake.update

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.BuildConfig
import uk.wardy.shiftwake.core.update.ReleaseInfo
import uk.wardy.shiftwake.ui.settings.CheckStatus
import java.io.File

data class UpdateUiState(
    val current: String,
    val release: ReleaseInfo? = null,
    val loading: Boolean = false,
    /** 0..1 while downloading; null otherwise. */
    val progress: Float? = null,
    val needsInstallPermission: Boolean = false,
    /** An error (or a short status line) in plain English. */
    val message: String? = null,
) {
    val busy: Boolean get() = loading || progress != null
}

/** Drives the Update screen (download, verify, install) and the "Check for updates" button in Settings. */
class UpdateViewModel(
    private val manager: UpdateManager,
    private val applier: UpdateApplier,
    private val installFile: suspend (File) -> Unit,
    private val canRequestInstalls: () -> Boolean,
    current: String,
) : ViewModel() {
    private val _ui = MutableStateFlow(UpdateUiState(current))
    val ui: StateFlow<UpdateUiState> = _ui

    private val _checkStatus = MutableStateFlow(CheckStatus.IDLE)
    val checkStatus: StateFlow<CheckStatus> = _checkStatus

    private var ready: File? = null

    /** Shows the release the last check found, or checks now if this process hasn't (e.g. opened from the notification). */
    fun load(): Job = viewModelScope.launch {
        val known = manager.latest.value
        if (known != null) {
            _ui.update { it.copy(release = known) }
            return@launch
        }
        _ui.update { it.copy(loading = true) }
        val result = manager.check(notify = false)
        _ui.update {
            when (result) {
                is CheckResult.Available -> it.copy(loading = false, release = result.info)
                is CheckResult.UpToDate -> it.copy(loading = false)
                is CheckResult.NoAppFile -> it.copy(loading = false, message = "Latest release has no app file yet")
                is CheckResult.Failed -> it.copy(loading = false, message = "Couldn't check for updates. Try again later.")
            }
        }
    }

    /** The Settings button. [CheckStatus.FOUND] tells the screen to open the Update screen. */
    fun checkNow(): Job = viewModelScope.launch {
        _checkStatus.value = CheckStatus.CHECKING
        _checkStatus.value = when (manager.check(notify = false)) {
            is CheckResult.Available -> CheckStatus.FOUND
            is CheckResult.UpToDate, is CheckResult.NoAppFile -> CheckStatus.UP_TO_DATE
            is CheckResult.Failed -> CheckStatus.FAILED
        }
    }

    fun statusHandled() {
        _checkStatus.value = CheckStatus.IDLE
    }

    fun install(): Job {
        val release = _ui.value.release
        if (release == null || _ui.value.busy) return Job().also { it.complete() }
        return viewModelScope.launch {
            try {
                _ui.update { it.copy(progress = 0f, message = null, needsInstallPermission = false) }
                val file = ready?.takeIf { it.isFile } ?: applier.prepare(release) { done, total ->
                    _ui.update { it.copy(progress = if (total > 0) done.toFloat() / total else 0f) }
                }
                ready = file
                if (!canRequestInstalls()) {
                    _ui.update { it.copy(progress = null, needsInstallPermission = true) }
                    return@launch
                }
                installFile(file)
                _ui.update { it.copy(progress = null, message = "Follow the prompts on screen to finish installing.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UpdateException) {
                ready = null
                _ui.update { it.copy(progress = null, message = e.message) }
            } catch (e: Exception) {
                ready = null
                _ui.update { it.copy(progress = null, message = "Something went wrong with the update. Try again.") }
            }
        }
    }

    /** Back from the "install unknown apps" settings: carry on if the permission is now granted. */
    fun onResumed(): Job =
        if (_ui.value.needsInstallPermission && ready != null && canRequestInstalls()) install() else Job().also { it.complete() }

    fun notNow() {
        _ui.value.release?.let { manager.dismiss(it.version) }
    }

    companion object {
        fun factory(graph: AppGraph, context: Context): ViewModelProvider.Factory {
            val app = context.applicationContext
            return viewModelFactory {
                initializer {
                    UpdateViewModel(
                        graph.updates,
                        UpdateApplier(Downloader(graph.updatesDir), PackageFacts.installed(app)) { PackageFacts.archive(app, it) },
                        ApkInstaller(app).let { installer -> { file: File -> installer.install(file, graph.updates.latest.value?.version.orEmpty()) } },
                        { app.packageManager.canRequestPackageInstalls() },
                        BuildConfig.VERSION_NAME,
                    )
                }
            }
        }
    }
}
