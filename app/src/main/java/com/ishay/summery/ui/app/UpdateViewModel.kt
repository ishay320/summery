package com.ishay.summery.ui.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ishay.summery.domain.AppUpdate
import com.ishay.summery.domain.UpdateChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface UpdateUiState {
    data object None : UpdateUiState
    data class Available(val update: AppUpdate) : UpdateUiState
    data class Downloading(val update: AppUpdate, val bytes: Long, val total: Long) : UpdateUiState
    /** File ready; install launched or can be launched. */
    data class Downloaded(val update: AppUpdate) : UpdateUiState
    data class Failed(val update: AppUpdate, val message: String) : UpdateUiState
}

@HiltViewModel
class UpdateViewModel @Inject constructor(private val checker: UpdateChecker) : ViewModel() {
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.None)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    /** File name after a successful save to Downloads; null when there is nothing to announce. */
    private val _saved = MutableStateFlow<String?>(null)
    val saved: StateFlow<String?> = _saved.asStateFlow()

    private var job: Job? = null

    init {
        viewModelScope.launch {
            val update = checker.check()
            _state.value = if (update == null) UpdateUiState.None else UpdateUiState.Available(update)
        }
    }

    fun downloadAndInstall() = start { update ->
        if (!ensureDownloaded(update)) return@start
        checker.install().onFailure { _state.value = UpdateUiState.Failed(update, it.message.orEmpty()) }
    }

    fun saveToDownloads() = start { update ->
        if (!ensureDownloaded(update)) return@start
        checker.saveToDownloads()
            .onSuccess {
                _saved.value = it
                _state.value = UpdateUiState.Downloaded(update)
            }
            .onFailure { _state.value = UpdateUiState.Failed(update, it.message.orEmpty()) }
    }

    /** Stops the running download or save; the state goes back to Available. */
    fun cancel() {
        job?.cancel()
    }

    fun dismissSaved() {
        _saved.value = null
    }

    /** Runs [action] for the current update, unless a job is already running or there is no update. */
    private fun start(action: suspend (AppUpdate) -> Unit) {
        if (job?.isActive == true) return
        val update = when (val current = _state.value) {
            UpdateUiState.None -> return
            is UpdateUiState.Available -> current.update
            is UpdateUiState.Downloading -> current.update
            is UpdateUiState.Downloaded -> current.update
            is UpdateUiState.Failed -> current.update
        }
        job = viewModelScope.launch {
            try {
                action(update)
            } catch (e: CancellationException) {
                _state.value = UpdateUiState.Available(update)
                throw e
            }
        }
    }

    /** Downloads the APK unless it is already downloaded; false when the download failed (state is then Failed). */
    private suspend fun ensureDownloaded(update: AppUpdate): Boolean {
        if (_state.value is UpdateUiState.Downloaded) return true
        _state.value = UpdateUiState.Downloading(update, bytes = 0, total = 0)
        val result = checker.download { read, total ->
            _state.value = UpdateUiState.Downloading(update, read, total)
        }
        result
            .onSuccess { _state.value = UpdateUiState.Downloaded(update) }
            .onFailure { _state.value = UpdateUiState.Failed(update, it.message.orEmpty()) }
        return result.isSuccess
    }
}
