package com.ishay.summery.summarize

import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.ishay.summery.domain.DigestEstimate
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRepository
import com.ishay.summery.domain.DigestRequest
import com.ishay.summery.domain.DigestScheduler
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DigestSchedulerImpl @Inject constructor(
    private val workManager: WorkManager,
    private val repository: DigestRepository,
) : DigestScheduler {

    override suspend fun generate(request: DigestRequest) {
        repository.setPending(request)
        val work = OneTimeWorkRequestBuilder<DigestWorker>()
            .setInputData(
                workDataOf(DigestWorker.KIND to request.kind.name, DigestWorker.KEY to request.key),
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniqueWork(workName(request.kind, request.key), ExistingWorkPolicy.REPLACE, work)
    }

    override suspend fun cancel(kind: DigestKind, key: String) {
        workManager.cancelUniqueWork(workName(kind, key))
        repository.clearPending(kind, key)
    }

    override fun estimate(summaryChars: Int): DigestEstimate {
        val tokens = TranscriptChunker.estimateTokens(summaryChars)
        val calls = if (tokens <= TranscriptChunker.SINGLE_CALL_MAX_TOKENS) {
            1
        } else {
            (tokens + TranscriptChunker.CHUNK_TOKENS - 1) / TranscriptChunker.CHUNK_TOKENS + 1
        }
        return DigestEstimate(tokens, calls)
    }

    private fun workName(kind: DigestKind, key: String) = "digest_${kind.name}_$key"
}
