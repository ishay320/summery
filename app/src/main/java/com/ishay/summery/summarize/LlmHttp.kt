package com.ishay.summery.summarize

import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal val LlmJson = Json { ignoreUnknownKeys = true }

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

internal fun jsonBody(body: JsonObject): RequestBody = body.toString().toRequestBody(JSON_MEDIA)

internal fun JsonElement?.asObject(): JsonObject? = this as? JsonObject
internal fun JsonElement?.asArray(): JsonArray? = this as? JsonArray
internal fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.longOrNull

internal fun parseJsonObject(body: String): JsonObject {
    val parsed = try {
        LlmJson.parseToJsonElement(body)
    } catch (e: SerializationException) {
        throw LlmException.BadRequest("The server reply was not valid JSON (check the address of the provider)")
    }
    return parsed as? JsonObject
        ?: throw LlmException.BadRequest("Unexpected reply format from the provider")
}

/** API keys go into headers; a stray newline would make OkHttp throw, so report it as an auth problem. */
internal fun Request.Builder.secretHeader(name: String, value: String): Request.Builder =
    try {
        header(name, value.trim())
    } catch (e: IllegalArgumentException) {
        throw LlmException.Auth("The API key contains invalid characters")
    }

/** Coroutine-context sink so providers/HTTP can report what they are doing without extra parameters. */
class LlmLog(private val sink: (String) -> Unit) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<LlmLog>
    fun log(message: String) = sink(message)
}

/**
 * Executes requests with the shared "llm" client. Retries only HTTP 429/5xx (max [MAX_ATTEMPTS] attempts total),
 * honouring Retry-After. Everything else is mapped to [LlmException].
 */
@Singleton
class LlmHttp @Inject constructor(
    @Named("llm") private val client: OkHttpClient,
) {
    private class Raw(val code: Int, val body: String, val retryAfterMs: Long?)

    /** Returns the 2xx response body. */
    suspend fun send(request: Request): String {
        var attempt = 0
        val log = currentCoroutineContext()[LlmLog]
        while (true) {
            log?.log("Sending request to ${request.url.host} (attempt ${attempt + 1})")
            val started = System.currentTimeMillis()
            val raw = try {
                call(request)
            } catch (e: LlmException) {
                log?.log("Network error: ${e.message}")
                throw e
            }
            log?.log("Response HTTP ${raw.code} after ${(System.currentTimeMillis() - started) / 1000.0}s")
            if (raw.code in 200..299) return raw.body

            val transient = raw.code == 429 || raw.code in 500..599
            if (transient && attempt < MAX_ATTEMPTS - 1 && !isQuotaExhausted(raw)) {
                val wait = raw.retryAfterMs ?: (BACKOFF_BASE_MS shl attempt)
                if (wait <= MAX_WAIT_MS) {
                    log?.log("HTTP ${raw.code}: ${extractErrorMessage(raw.body)?.take(120).orEmpty()} - waiting ${wait / 1000}s before retry")
                    delay(wait)
                    attempt++
                    continue
                }
            }
            throw mapError(raw)
        }
    }

    private suspend fun call(request: Request): Raw = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(networkError(e))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    try {
                        val text = r.body?.string().orEmpty()
                        val retryAfter = r.header("Retry-After")?.trim()?.toLongOrNull()?.let { it * 1000 }
                        if (cont.isActive) cont.resume(Raw(r.code, text, retryAfter))
                    } catch (e: IOException) {
                        if (cont.isActive) cont.resumeWithException(networkError(e))
                    }
                }
            }
        })
    }

    private fun networkError(e: IOException) =
        LlmException.Network("${e.javaClass.simpleName}: ${e.message.orEmpty()}".trim().take(MAX_MESSAGE), e)

    private fun isQuotaExhausted(raw: Raw): Boolean =
        raw.code == 429 && raw.body.contains("insufficient_quota", ignoreCase = true)

    private fun mapError(raw: Raw): LlmException {
        val message = extractErrorMessage(raw.body) ?: "HTTP ${raw.code}"
        val invalidKeyBody = raw.body.contains("API_KEY_INVALID") || raw.body.contains("API key not valid")
        return when {
            raw.code == 401 || raw.code == 403 || invalidKeyBody -> LlmException.Auth(message)
            raw.code == 429 -> LlmException.RateLimit(message, raw.retryAfterMs)
            raw.code in 500..599 -> LlmException.Server(message, raw.code)
            else -> LlmException.BadRequest(message)
        }
    }

    private fun extractErrorMessage(body: String): String? {
        if (body.isBlank()) return null
        val root = try {
            LlmJson.parseToJsonElement(body)
        } catch (e: SerializationException) {
            return null
        }
        val obj = root.asObject() ?: return null
        val err = obj["error"]
        val message = err.asObject()?.get("message").string()
            ?: err.string()
            ?: obj["message"].string()
        return message?.takeIf { it.isNotBlank() }?.take(MAX_MESSAGE)
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        private const val BACKOFF_BASE_MS = 2_000L
        private const val MAX_WAIT_MS = 60_000L
        private const val MAX_MESSAGE = 300
    }
}
