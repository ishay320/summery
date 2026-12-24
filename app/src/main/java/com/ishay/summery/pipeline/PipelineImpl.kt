package com.ishay.summery.pipeline

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import android.content.Context
import com.ishay.summery.R
import com.ishay.summery.diarize.DiarizeWorker
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.AutoProcess
import com.ishay.summery.domain.Pipeline
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.domain.WorkKeys
import com.ishay.summery.summarize.SummarizeWorker
import com.ishay.summery.transcribe.TranscribeWorker
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Chain semantics: WorkManager default. If a stage fails (or is cancelled) the following stages
 * do not run; the failing worker records FAILED + error on the Recording itself.
 */
@Singleton
class PipelineImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workManager: WorkManager,
    private val settingsRepository: SettingsRepository,
    private val recordings: RecordingRepository,
    private val transcripts: TranscriptRepository,
    private val summaries: SummaryRepository,
) : Pipeline {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewRecording(recordingId: Long, mode: AutoProcess?) {
        if (mode == AutoProcess.NONE) return
        scope.launch {
            val s = settingsRepository.current()
            val transcribed = recordings.get(recordingId)?.transcriptStatus == StageStatus.DONE
            if (mode == AutoProcess.TRANSCRIPT_ONLY) {
                enqueueFullChain(recordingId, s.copy(autoSummarize = false), ExistingWorkPolicy.KEEP, skipTranscribe = transcribed)
            } else {
                if (!s.autoTranscribe) return@launch
                enqueueFullChain(recordingId, s, ExistingWorkPolicy.KEEP, skipTranscribe = transcribed)
            }
        }
    }

    override fun transcribe(recordingId: Long, summarize: Boolean) {
        scope.launch {
            val s = settingsRepository.current().let { if (summarize) it else it.copy(autoSummarize = false) }
            workManager.cancelUniqueWork(summarizeName(recordingId))
            workManager.cancelUniqueWork(speakersName(recordingId))
            transcripts.clear(recordingId)
            transcripts.clearSpeakers(recordingId)
            recordings.setSpeakersStatus(recordingId, StageStatus.NONE)
            summaries.clear(recordingId)
            enqueueFullChain(recordingId, s, ExistingWorkPolicy.REPLACE)
        }
    }

    override fun summarize(recordingId: Long, presetId: String?) {
        scope.launch {
            val s = settingsRepository.current()
            recordings.setSummaryStatus(recordingId, StageStatus.QUEUED)
            val data = if (presetId != null) {
                workDataOf(WorkKeys.RECORDING_ID to recordingId, WorkKeys.PRESET_ID to presetId)
            } else {
                idData(recordingId)
            }
            var chain = workManager.beginUniqueWork(
                summarizeName(recordingId),
                ExistingWorkPolicy.REPLACE,
                request<SummarizeWorker>(data),
            )
            if (s.notifyOnDone) chain = chain.then(request<NotifyWorker>(idData(recordingId)))
            chain.enqueue()
        }
    }

    override fun cancel(recordingId: Long) {
        workManager.cancelUniqueWork(chainName(recordingId))
        workManager.cancelUniqueWork(summarizeName(recordingId))
        workManager.cancelUniqueWork(speakersName(recordingId))
        scope.launch {
            val r = recordings.get(recordingId) ?: return@launch
            if (r.transcriptStatus == StageStatus.QUEUED || r.transcriptStatus == StageStatus.RUNNING) {
                recordings.setTranscriptStatus(recordingId, StageStatus.NONE)
            }
            if (r.summaryStatus == StageStatus.QUEUED || r.summaryStatus == StageStatus.RUNNING) {
                recordings.setSummaryStatus(recordingId, StageStatus.NONE)
            }
            if (r.speakersStatus == StageStatus.QUEUED || r.speakersStatus == StageStatus.RUNNING) {
                recordings.setSpeakersStatus(recordingId, StageStatus.NONE)
            }
        }
    }

    override fun identifySpeakers(recordingId: Long) {
        scope.launch {
            val s = settingsRepository.current()
            if (!diarizationConfigured(s)) {
                recordings.setSpeakersStatus(
                    recordingId,
                    StageStatus.FAILED,
                    context.getString(R.string.pipe_speakers_not_configured),
                )
                return@launch
            }
            recordings.setSpeakersStatus(recordingId, StageStatus.QUEUED)
            workManager.enqueueUniqueWork(
                speakersName(recordingId),
                ExistingWorkPolicy.REPLACE,
                request<DiarizeWorker>(idData(recordingId), heavyConstraints(s)),
            )
        }
    }

    override fun mergeSummarize(groupId: Long) {
        scope.launch {
            val s = settingsRepository.current()
            recordings.setSummaryStatus(groupId, StageStatus.QUEUED)
            var chain = workManager.beginUniqueWork(
                summarizeName(groupId),
                ExistingWorkPolicy.REPLACE,
                request<MergeWorker>(idData(groupId), heavyConstraints(s)),
            )
            if (s.notifyOnDone) chain = chain.then(request<NotifyWorker>(idData(groupId)))
            chain.enqueue()
        }
    }

    private fun diarizationConfigured(s: AppSettings): Boolean =
        s.diarization.enabled && s.diarization.embeddingModelId != null

    private fun heavyConstraints(s: AppSettings): Constraints =
        Constraints.Builder().setRequiresCharging(s.transcribeOnlyWhileCharging).build()

    /** [skipTranscribe]: transcript already complete (live transcription), chain starts at the next stage. */
    private suspend fun enqueueFullChain(
        recordingId: Long,
        s: AppSettings,
        policy: ExistingWorkPolicy,
        skipTranscribe: Boolean = false,
    ) {
        if (!skipTranscribe) recordings.setTranscriptStatus(recordingId, StageStatus.QUEUED)
        val diarize = s.diarization.autoRun && diarizationConfigured(s)
        if (diarize) recordings.setSpeakersStatus(recordingId, StageStatus.QUEUED)
        if (s.autoSummarize) recordings.setSummaryStatus(recordingId, StageStatus.QUEUED)
        val data = idData(recordingId)
        val heavy = heavyConstraints(s)
        val requests = buildList {
            if (!skipTranscribe) add(request<TranscribeWorker>(data, heavy))
            if (diarize) add(request<DiarizeWorker>(data, heavy))
            if (s.autoSummarize) add(request<SummarizeWorker>(data))
            if (s.notifyOnDone) add(request<NotifyWorker>(data))
        }
        if (requests.isEmpty()) return
        var chain = workManager.beginUniqueWork(chainName(recordingId), policy, requests.first())
        for (r in requests.drop(1)) chain = chain.then(r)
        chain.enqueue()
    }

    private fun idData(id: Long): Data = workDataOf(WorkKeys.RECORDING_ID to id)

    private inline fun <reified W : androidx.work.ListenableWorker> request(
        data: Data,
        constraints: Constraints = Constraints.NONE,
    ): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<W>()
            .setInputData(data)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

    private fun chainName(id: Long) = "pipeline-$id"
    private fun summarizeName(id: Long) = "summarize-$id"
    private fun speakersName(id: Long) = "speakers-$id"
}
