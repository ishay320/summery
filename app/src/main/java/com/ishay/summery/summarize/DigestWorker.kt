package com.ishay.summery.summarize

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRepository
import com.ishay.summery.domain.DigestResult
import com.ishay.summery.domain.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Input: [KIND] ([DigestKind] name) and [KEY]. Runs the pending request stored for them; no retries.
 * A failure is stored as the digest's error, so the screen shows it.
 */
@HiltWorker
class DigestWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val generator: DigestGenerator,
    private val repository: DigestRepository,
    private val settings: SettingsRepository,
    private val errors: ErrorMessages,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val kind = inputData.getString(KIND)?.let { name -> DigestKind.entries.firstOrNull { it.name == name } }
            ?: return Result.failure()
        val key = inputData.getString(KEY) ?: return Result.failure()
        val request = repository.get(kind, key)?.pending ?: return Result.success()

        return try {
            val markdown = generator.generate(request) { done, total ->
                repository.setProgress(kind, key, done, total)
            }
            repository.save(
                DigestResult(
                    request = request,
                    markdown = markdown,
                    model = settings.current().provider.model,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            repository.setError(kind, key, errors.describe(e))
            Result.failure()
        }
    }

    companion object {
        const val KIND = "kind"
        const val KEY = "key"
    }
}
