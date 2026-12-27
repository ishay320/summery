package com.ishay.summery.summarize

import android.content.Context
import com.ishay.summery.R
import com.ishay.summery.domain.ProviderType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Localized, user-readable texts for everything that can go wrong while summarizing. */
@Singleton
class ErrorMessages @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun noKey(type: ProviderType): String {
        val name = when (type) {
            ProviderType.GEMINI -> R.string.sum_provider_gemini
            ProviderType.OPENAI_COMPATIBLE -> R.string.sum_provider_openai
            ProviderType.ANTHROPIC -> R.string.sum_provider_anthropic
        }
        return context.getString(R.string.sum_err_no_key, context.getString(name))
    }

    fun noModel(): String = context.getString(R.string.sum_err_no_model)

    fun emptyTranscript(): String = context.getString(R.string.sum_err_empty_transcript)

    fun recordingMissing(): String = context.getString(R.string.sum_err_recording_missing)

    fun presetMissing(id: String): String = context.getString(R.string.sum_err_preset_missing, id)

    fun emptySubtitle(): String = context.getString(R.string.sum_err_empty_subtitle)

    fun noTags(): String = context.getString(R.string.sum_err_no_tags)

    fun noDigestSources(): String = context.getString(R.string.sum_err_no_digest_sources)

    fun describe(t: Throwable): String {
        val detail = t.message.orEmpty()
        return when (t) {
            is SummarizeException -> detail
            is LlmException.Auth -> context.getString(R.string.sum_err_auth, detail)
            is LlmException.RateLimit -> context.getString(R.string.sum_err_rate_limit, detail)
            is LlmException.BadRequest -> context.getString(R.string.sum_err_bad_request, detail)
            is LlmException.Server -> context.getString(R.string.sum_err_server, detail)
            is LlmException.Network -> context.getString(R.string.sum_err_network, detail)
            is LlmException.Blocked -> context.getString(R.string.sum_err_blocked, detail)
            else -> context.getString(R.string.sum_err_unknown, detail.ifBlank { t.javaClass.simpleName })
        }
    }
}
