package com.ishay.summery.transcribe

import android.content.Context
import com.ishay.summery.R
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.VoiceTranscriber
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Short push-to-talk clips: one engine session per call, no DB writes, no service. Shares [WhisperAccelerationImpl.jobLock]
 * with [TranscriberImpl] so a voice command never holds a second model while a recording job runs.
 */
@Singleton
class VoiceTranscriberImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val sessions: AsrSessionFactory,
    private val acceleration: WhisperAccelerationImpl,
) : VoiceTranscriber {

    override suspend fun transcribe(pcm: FloatArray): String {
        if (pcm.size < MIN_SAMPLES || rms(pcm) < SILENCE_RMS) return ""
        try {
            return acceleration.jobLock.withLock { decode(pcm) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val res = (e as? TranscribeException)?.messageRes ?: R.string.tr_error_decode
            throw TranscribeException(res, context.getString(res), e)
        }
    }

    private suspend fun decode(pcm: FloatArray): String {
        val s = settings.current()
        val job = currentCoroutineContext().job
        val isCancelled = { !job.isActive }
        val executor = Executors.newSingleThreadExecutor { r -> Thread(null, r, "summery-voice") }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val session = sessions.open(s, dispatcher)
            try {
                val texts = ArrayList<String>()
                val out = ArrayList<Segment>()
                var offset = 0
                while (offset < pcm.size) {
                    val end = minOf(offset + WINDOW_SAMPLES, pcm.size)
                    val window = SpeechWindow(offset * 1000L / SAMPLE_RATE, pcm.copyOfRange(offset, end), SAMPLE_RATE)
                    out.clear()
                    withContext(dispatcher) { session.decode(window, isCancelled, out) }
                    job.ensureActive()
                    out.mapTo(texts) { it.text.trim() }
                    offset = end
                }
                return texts.filter { it.isNotEmpty() }.joinToString(" ").trim()
            } finally {
                session.closeOn(dispatcher)
            }
        } finally {
            dispatcher.close()
        }
    }

    private fun rms(pcm: FloatArray): Double {
        var sum = 0.0
        for (v in pcm) sum += v.toDouble() * v
        return sqrt(sum / pcm.size)
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val MIN_SAMPLES = SAMPLE_RATE * 3 / 10
        const val WINDOW_SAMPLES = SAMPLE_RATE * 30
        const val SILENCE_RMS = 0.005
    }
}
