package com.ishay.summery.summarize

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Summarizer
import com.ishay.summery.domain.WorkKeys
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Input: [WorkKeys.RECORDING_ID] (Long), optional [WorkKeys.PRESET_ID] (String).
 * Network/rate-limit/server errors are retried (3 attempts total); everything else fails at once.
 * The Summarizer has already stored FAILED + message; on a retry the status is put back to QUEUED.
 */
@HiltWorker
class SummarizeWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val summarizer: Summarizer,
    private val recordings: RecordingRepository,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val recordingId = inputData.getLong(WorkKeys.RECORDING_ID, -1L)
        if (recordingId < 0) return Result.failure()
        val presetId = inputData.getString(WorkKeys.PRESET_ID)?.takeIf { it.isNotBlank() }

        return try {
            summarizer.summarize(recordingId, presetId)
            Result.success(workDataOf(WorkKeys.RECORDING_ID to recordingId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            if (e.isTransient && runAttemptCount < MAX_ATTEMPTS - 1) {
                recordings.setSummaryStatus(recordingId, StageStatus.QUEUED, e.message)
                Result.retry()
            } else {
                Result.failure()
            }
        } catch (e: Exception) {
            Result.failure()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}
