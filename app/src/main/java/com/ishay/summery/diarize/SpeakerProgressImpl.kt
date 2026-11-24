package com.ishay.summery.diarize

import com.ishay.summery.domain.SpeakerProgress
import com.ishay.summery.domain.SpeakerProgressState
import com.ishay.summery.domain.SpeakerStage
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Maps a stage-local fraction to the overall job fraction. */
object SpeakerProgressMath {
    private fun start(stage: SpeakerStage) = when (stage) {
        SpeakerStage.DECODING -> 0f
        SpeakerStage.ANALYZING -> 0.25f
        SpeakerStage.GROUPING -> 0.9f
        SpeakerStage.SAVING -> 0.97f
    }

    private fun end(stage: SpeakerStage) = when (stage) {
        SpeakerStage.DECODING -> 0.25f
        SpeakerStage.ANALYZING -> 0.9f
        SpeakerStage.GROUPING -> 0.97f
        SpeakerStage.SAVING -> 1f
    }

    fun overall(stage: SpeakerStage, local: Float): Float {
        val l = if (local.isNaN()) 0f else local.coerceIn(0f, 1f)
        return start(stage) + (end(stage) - start(stage)) * l
    }
}

@Singleton
class SpeakerProgressImpl @Inject constructor() : SpeakerProgress {
    private val states = MutableStateFlow<Map<Long, SpeakerProgressState>>(emptyMap())

    override fun observe(recordingId: Long): Flow<SpeakerProgressState?> = states.map { it[recordingId] }.distinctUntilChanged()

    override fun observeAll(): Flow<Map<Long, SpeakerProgressState>> = states

    fun update(recordingId: Long, stage: SpeakerStage, localFraction: Float) {
        val startedAt = states.value[recordingId]?.startedAtMs?.takeIf { it > 0 } ?: System.currentTimeMillis()
        val state = SpeakerProgressState(stage, SpeakerProgressMath.overall(stage, localFraction), startedAt)
        states.value = states.value + (recordingId to state)
    }

    fun clear(recordingId: Long) {
        states.value = states.value - recordingId
    }
}
