package com.ishay.summery.summarize

import com.ishay.summery.domain.LlmCompletion
import com.ishay.summery.domain.SecretStore
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.UsageRecord
import com.ishay.summery.domain.UsageRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LlmCompletionImpl @Inject constructor(
    private val settings: SettingsRepository,
    private val usage: UsageRepository,
    private val secrets: SecretStore,
    private val providers: ProviderRegistry,
    private val errors: ErrorMessages,
) : LlmCompletion {

    override suspend fun complete(system: String, user: String): String {
        try {
            return run(system, user)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SummarizeException) {
            throw e
        } catch (e: Throwable) {
            throw SummarizeException(errors.describe(e))
        }
    }

    private suspend fun run(system: String, user: String): String {
        val config = settings.current().provider
        val apiKey = secrets.get(config.type).orEmpty()
        if (apiKey.isBlank() && requiresApiKey(config)) throw SummarizeException(errors.noKey(config.type))
        if (config.model.isBlank()) throw SummarizeException(errors.noModel())

        val result = providers.get(config.type).generate(system, user, config, apiKey)
        usage.record(
            UsageRecord(
                recordingId = null,
                provider = config.type,
                model = config.model,
                inputTokens = result.inputTokens,
                outputTokens = result.outputTokens,
                costUsd = null,
                createdAt = System.currentTimeMillis(),
            ),
        )
        return result.text.trim()
    }
}
