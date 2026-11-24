package com.ishay.summery.summarize

import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderType
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.Request

@Singleton
class GeminiProvider @Inject constructor(
    private val http: LlmHttp,
) : LlmProvider {
    override val type = ProviderType.GEMINI

    override suspend fun generate(system: String?, user: String, config: ProviderConfig, apiKey: String): LlmResult {
        val model = config.model.trim().removePrefix("models/")
        val url = HttpUrl.Builder()
            .scheme("https").host(HOST)
            .addPathSegments("v1beta/models")
            .addPathSegment("$model:generateContent")
            .build()
        val body = buildJsonObject {
            if (!system.isNullOrBlank()) {
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") { addJsonObject { put("text", system) } }
                }
            }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { addJsonObject { put("text", user) } }
                }
            }
            putJsonObject("generationConfig") { put("temperature", 0.3) }
        }
        val request = Request.Builder().url(url)
            .secretHeader("x-goog-api-key", apiKey)
            .post(jsonBody(body))
            .build()
        return parse(parseJsonObject(http.send(request)))
    }

    private fun parse(root: JsonObject): LlmResult {
        val usage = root["usageMetadata"].asObject()
        val input = usage?.get("promptTokenCount").long() ?: 0L
        val output = (usage?.get("candidatesTokenCount").long() ?: 0L) +
            (usage?.get("thoughtsTokenCount").long() ?: 0L)

        val candidate = root["candidates"].asArray()?.firstOrNull().asObject()
        if (candidate == null) {
            val block = root["promptFeedback"].asObject()?.get("blockReason").string()
            if (block != null) throw LlmException.Blocked("Gemini blocked the request ($block)")
            throw LlmException.BadRequest("Gemini returned no answer")
        }

        val text = candidate["content"].asObject()?.get("parts").asArray()
            ?.mapNotNull { part ->
                val p = part.asObject() ?: return@mapNotNull null
                if ((p["thought"] as? JsonPrimitive)?.booleanOrNull == true) null else p["text"].string()
            }
            ?.joinToString("")
            .orEmpty()

        val finish = candidate["finishReason"].string()
        if (text.isBlank()) {
            if (finish in BLOCKING_FINISH) throw LlmException.Blocked("Gemini stopped the answer ($finish)")
            throw LlmException.BadRequest("Gemini returned an empty answer" + (finish?.let { " ($it)" } ?: ""))
        }
        return LlmResult(text, input, output)
    }

    override suspend fun listModels(config: ProviderConfig, apiKey: String): List<String> {
        val out = sortedSetOf<String>()
        var pageToken: String? = null
        repeat(MAX_PAGES) {
            val url = HttpUrl.Builder()
                .scheme("https").host(HOST)
                .addPathSegments("v1beta/models")
                .addQueryParameter("pageSize", "200")
                .apply { if (pageToken != null) addQueryParameter("pageToken", pageToken) }
                .build()
            val request = Request.Builder().url(url).secretHeader("x-goog-api-key", apiKey).get().build()
            val root = parseJsonObject(http.send(request))
            root["models"].asArray()?.forEach { m ->
                val obj = m.asObject() ?: return@forEach
                val methods = obj["supportedGenerationMethods"].asArray()?.mapNotNull { it.string() }.orEmpty()
                val name = obj["name"].string()
                if (name != null && "generateContent" in methods) out += name.removePrefix("models/")
            }
            pageToken = root["nextPageToken"].string()?.takeIf { it.isNotEmpty() }
            if (pageToken == null) return out.toList()
        }
        return out.toList()
    }

    private companion object {
        const val HOST = "generativelanguage.googleapis.com"
        const val MAX_PAGES = 5
        val BLOCKING_FINISH = setOf(
            "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION", "IMAGE_SAFETY", "LANGUAGE",
        )
    }
}
