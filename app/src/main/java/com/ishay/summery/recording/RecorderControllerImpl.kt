package com.ishay.summery.recording

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.ishay.summery.R
import com.ishay.summery.domain.RecorderController
import com.ishay.summery.domain.RecorderState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecorderControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val holder: RecorderStateHolder,
    recovery: RecordingRecovery,
) : RecorderController {

    override val state: StateFlow<RecorderState> = holder.state

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { recovery.runOnce() }
    }

    override fun start(presetId: String?) {
        if (holder.state.value is RecorderState.Recording) return
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java)
                    .setAction(RecordingService.ACTION_START)
                    .putExtra(RecordingService.EXTRA_PRESET_ID, presetId),
            )
        } catch (e: Exception) {
            holder.set(RecorderState.Error(context.getString(R.string.rec_error_start, e.message ?: e.javaClass.simpleName)))
        }
    }

    override fun pause() = holder.send(RecorderCommand.PAUSE)

    override fun resume() = holder.send(RecorderCommand.RESUME)

    override fun stop() = holder.send(RecorderCommand.STOP)
}
