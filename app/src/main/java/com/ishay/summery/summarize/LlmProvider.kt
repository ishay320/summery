package com.ishay.summery.summarize

import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderType

data class LlmResult(
    val text: String,
    val inputTokens: Long,
    val outputTokens: Long,
)

interface LlmProvider {
    val type: ProviderType

    suspend fun generate(system: String?, user: String, config: ProviderConfig, apiKey: String): LlmResult

    /** Model ids the provider currently offers (usable for text generation). Sorted. */
    suspend fun listModels(config: ProviderConfig, apiKey: String): List<String>
}

/**
 * Provider failures. Messages are English detail strings (server message or short description);
 * user-facing localized text is produced by [ErrorMessages]. Never contains keys or transcript text from our side.
 */
sealed class LlmException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Auth(message: String) : LlmException(message)
    class RateLimit(message: String, val retryAfterMs: Long? = null) : LlmException(message)
    class BadRequest(message: String) : LlmException(message)
    class Server(message: String, val code: Int) : LlmException(message)
    class Network(message: String, cause: Throwable? = null) : LlmException(message, cause)
    class Blocked(message: String) : LlmException(message)

    /** Worth another attempt later without user action. */
    val isTransient: Boolean get() = this is Network || this is RateLimit || this is Server
}

/** Non-provider failure with an already user-readable (localized) message. */
class SummarizeException(message: String, cause: Throwable? = null) : Exception(message, cause)
