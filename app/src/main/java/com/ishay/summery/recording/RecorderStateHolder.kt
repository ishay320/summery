package com.ishay.summery.recording

import com.ishay.summery.domain.RecorderState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

internal enum class RecorderCommand { PAUSE, RESUME, STOP }

/** Process-wide bridge between [RecorderControllerImpl] and [RecordingService]; the service is never injected. */
@Singleton
class RecorderStateHolder @Inject constructor() {
    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    private val _commands = MutableSharedFlow<RecorderCommand>(extraBufferCapacity = 8)
    internal val commands: SharedFlow<RecorderCommand> = _commands.asSharedFlow()

    /** Absolute path of the file the service is writing right now; recovery must not touch it. */
    @Volatile
    internal var activeFile: String? = null

    internal fun set(state: RecorderState) {
        _state.value = state
    }

    internal fun send(command: RecorderCommand) {
        _commands.tryEmit(command)
    }
}
