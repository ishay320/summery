package com.ishay.summery.summarize

import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderModelLister
import com.ishay.summery.domain.SecretStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

@Singleton
class ProviderModelListerImpl @Inject constructor(
    private val providers: ProviderRegistry,
    private val secrets: SecretStore,
    private val errors: ErrorMessages,
) : ProviderModelLister {

    override suspend fun listModels(config: ProviderConfig): Result<List<String>> {
        val apiKey = secrets.get(config.type).orEmpty()
        if (apiKey.isBlank() && requiresApiKey(config)) {
            return Result.failure(SummarizeException(errors.noKey(config.type)))
        }
        return try {
            Result.success(providers.get(config.type).listModels(config, apiKey))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(SummarizeException(errors.describe(e), e))
        }
    }
}
