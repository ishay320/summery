package com.ishay.summery.summarize

import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderType
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.Request

/** OpenAI, OpenRouter, Ollama, LM Studio and anything else speaking `/chat/completions`. */
@Singleton
class OpenAiCompatibleProvider @Inject constructor(
    private val http: LlmHttp,
) : LlmProvider {
    override val type = ProviderType.OPENAI_COMPATIBLE

    override suspend fun generate(system: String?, user: String, config: ProviderConfig, apiKey: String): LlmResult {
        val url = endpoint(config, "chat/completions")
        val model = config.model.trim()
        val root = try {
            parseJsonObject(http.send(chatRequest(url, apiKey, model, system, user, withTemperature = true)))
        } catch (e: LlmException.BadRequest) {
            // newer reasoning models only accept the default temperature
            if (e.message.orEmpty().contains("temperature", ignoreCase = true)) {
                parseJsonObject(http.send(chatRequest(url, apiKey, model, system, user, withTemperature = false)))
            } else {
                throw e
            }
        }
        return parse(root, system.orEmpty().length + user.length)
    }

    private fun chatRequest(
        url: HttpUrl,
        apiKey: String,
        model: String,
        system: String?,
        user: String,
        withTemperature: Boolean,
    ): Request {
        val body = buildJsonObject {
            put("model", model)
            putJsonArray("messages") {
                if (!system.isNullOrBlank()) addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject { put("role", "user"); put("content", user) }
            }
            if (withTemperature) put("temperature", 0.3)
        }
        return authorized(Request.Builder().url(url), apiKey).post(jsonBody(body)).build()
    }

    private fun parse(root: JsonObject, promptChars: Int): LlmResult {
        root["error"]?.takeIf { it !is JsonNull }?.let { err ->
            val message = err.asObject()?.get("message").string() ?: err.string() ?: "The provider reported an error"
            throw LlmException.BadRequest(message.take(300))
        }
        val choice = root["choices"].asArray()?.firstOrNull().asObject()
            ?: throw LlmException.BadRequest("The provider returned no answer")
        val message = choice["message"].asObject()
        val text = contentText(message?.get("content"))
        if (text.isBlank()) {
            val finish = choice["finish_reason"].string()
            if (finish == "content_filter") throw LlmException.Blocked("The provider filtered the answer")
            throw LlmException.BadRequest("The provider returned an empty answer" + (finish?.let { " ($it)" } ?: ""))
        }
        val usage = root["usage"].asObject()
        val input = usage?.get("prompt_tokens").long() ?: estimateTokens(promptChars)
        val output = usage?.get("completion_tokens").long() ?: estimateTokens(text.length)
        return LlmResult(text, input, output)
    }

    private fun contentText(content: JsonElement?): String =
        content.string() ?: content.asArray()
            ?.mapNotNull { it.asObject()?.get("text").string() }
            ?.joinToString("")
            .orEmpty()

    override suspend fun listModels(config: ProviderConfig, apiKey: String): List<String> {
        val request = authorized(Request.Builder().url(endpoint(config, "models")), apiKey).get().build()
        val root = parseJsonObject(http.send(request))
        return root["data"].asArray().orEmpty()
            .mapNotNull { it.asObject()?.get("id").string() }
            .distinct()
            .sorted()
    }

    private fun authorized(builder: Request.Builder, apiKey: String): Request.Builder =
        if (apiKey.isBlank()) builder else builder.secretHeader("Authorization", "Bearer ${apiKey.trim()}")

    private fun endpoint(config: ProviderConfig, path: String): HttpUrl {
        val base = normalizeBaseUrl(config.baseUrl)
            ?: throw LlmException.BadRequest("The base URL is not valid")
        if (!base.isHttps && !isPrivateHost(base.host)) {
            throw LlmException.BadRequest("Plain http is only allowed for servers on the local network; use https")
        }
        return base.newBuilder().addPathSegments(path).build()
    }
}
