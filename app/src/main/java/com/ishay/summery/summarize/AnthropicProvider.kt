package com.ishay.summery.summarize

import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderType
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.Request

@Singleton
class AnthropicProvider @Inject constructor(
    private val http: LlmHttp,
) : LlmProvider {
    override val type = ProviderType.ANTHROPIC

    override suspend fun generate(system: String?, user: String, config: ProviderConfig, apiKey: String): LlmResult {
        val url = HttpUrl.Builder().scheme("https").host(HOST).addPathSegments("v1/messages").build()
        val body = buildJsonObject {
            put("model", config.model.trim())
            put("max_tokens", MAX_OUTPUT_TOKENS)
            if (!system.isNullOrBlank()) put("system", system)
            putJsonArray("messages") {
                addJsonObject { put("role", "user"); put("content", user) }
            }
        }
        val request = authorized(Request.Builder().url(url), apiKey).post(jsonBody(body)).build()
        val root = parseJsonObject(http.send(request))

        val text = root["content"].asArray().orEmpty()
            .mapNotNull { block ->
                val b = block.asObject() ?: return@mapNotNull null
                if (b["type"].string() == "text") b["text"].string() else null
            }
            .joinToString("")
        if (text.isBlank()) {
            val stop = root["stop_reason"].string()
            if (stop == "refusal") throw LlmException.Blocked("Claude declined to answer (refusal)")
            throw LlmException.BadRequest("Claude returned an empty answer" + (stop?.let { " ($it)" } ?: ""))
        }
        val usage = root["usage"].asObject()
        return LlmResult(
            text = text,
            inputTokens = usage?.get("input_tokens").long() ?: 0L,
            outputTokens = usage?.get("output_tokens").long() ?: 0L,
        )
    }

    override suspend fun listModels(config: ProviderConfig, apiKey: String): List<String> {
        val out = sortedSetOf<String>()
        var afterId: String? = null
        repeat(MAX_PAGES) {
            val url = HttpUrl.Builder().scheme("https").host(HOST)
                .addPathSegments("v1/models")
                .addQueryParameter("limit", "100")
                .apply { if (afterId != null) addQueryParameter("after_id", afterId) }
                .build()
            val request = authorized(Request.Builder().url(url), apiKey).get().build()
            val root = parseJsonObject(http.send(request))
            root["data"].asArray().orEmpty().forEach { m -> m.asObject()?.get("id").string()?.let { out += it } }
            val hasMore = (root["has_more"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
            afterId = root["last_id"].string()
            if (!hasMore || afterId == null) return out.toList()
        }
        return out.toList()
    }

    private fun authorized(builder: Request.Builder, apiKey: String): Request.Builder =
        builder.secretHeader("x-api-key", apiKey).header("anthropic-version", VERSION)

    private companion object {
        const val HOST = "api.anthropic.com"
        const val VERSION = "2023-06-01"
        const val MAX_OUTPUT_TOKENS = 8192
        const val MAX_PAGES = 5
    }
}
