package com.ishay.summery.tasks.google

import android.content.Context
import com.ishay.summery.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Singleton
internal class GoogleTasksRemoteImpl @Inject constructor(
    @Named("google") private val client: OkHttpClient,
    private val auth: GoogleAuth,
    @ApplicationContext private val context: Context,
) : GoogleTasksRemote {

    override suspend fun lists(): List<GTaskList> {
        val out = mutableListOf<GTaskList>()
        var pageToken: String? = null
        do {
            val url = apiUrl("users", "@me", "lists").pageParams(pageToken).build()
            val page = decode<GTaskListsPageDto>(execute(Request.Builder().url(url).get()))
            out += page.items.map { it.toGTaskList() }
            pageToken = page.nextPageToken
        } while (pageToken != null)
        return out
    }

    override suspend fun tasks(listId: String): List<GTask> {
        val out = mutableListOf<GTask>()
        var pageToken: String? = null
        do {
            val url = apiUrl("lists", listId, "tasks")
                .addQueryParameter("showCompleted", "true")
                .addQueryParameter("showHidden", "true")
                .addQueryParameter("showDeleted", "true")
                .pageParams(pageToken)
                .build()
            val page = decode<GTasksPageDto>(execute(Request.Builder().url(url).get()))
            out += page.items.map { it.toGTask() }
            pageToken = page.nextPageToken
        } while (pageToken != null)
        return out
    }

    override suspend fun insert(listId: String, task: GTaskWrite, parent: String?, previous: String?): GTask {
        val url = apiUrl("lists", listId, "tasks").apply {
            parent?.let { addQueryParameter("parent", it) }
            previous?.let { addQueryParameter("previous", it) }
        }.build()
        val request = Request.Builder().url(url).post(task.toInsertBody().requestBody())
        return decode<GTaskDto>(execute(request)).toGTask()
    }

    override suspend fun patch(listId: String, taskId: String, task: GTaskWrite): GTask {
        val url = apiUrl("lists", listId, "tasks", taskId).build()
        val request = Request.Builder().url(url).patch(task.toPatchBody().requestBody())
        return decode<GTaskDto>(execute(request)).toGTask()
    }

    override suspend fun delete(listId: String, taskId: String) {
        val url = apiUrl("lists", listId, "tasks", taskId).build()
        val reply = send(Request.Builder().url(url).delete())
        if (reply.code !in 200..299 && reply.code != 404 && reply.code != 410) throw failure(reply)
    }

    private fun apiUrl(vararg segments: String): HttpUrl.Builder {
        val builder = BASE_URL.newBuilder()
        segments.forEach { builder.addPathSegment(it) }
        return builder
    }

    private fun HttpUrl.Builder.pageParams(pageToken: String?): HttpUrl.Builder = apply {
        addQueryParameter("maxResults", "100")
        pageToken?.let { addQueryParameter("pageToken", it) }
    }

    private fun JsonObject.requestBody() = toString().toRequestBody(JSON_MEDIA)

    private suspend fun execute(request: Request.Builder): Reply {
        val reply = send(request)
        if (reply.code !in 200..299) throw failure(reply)
        return reply
    }

    private suspend fun send(request: Request.Builder): Reply {
        val token = auth.accessToken()
        val newCall = client.newCall(request.header("Authorization", "Bearer $token").build())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { newCall.cancel() }
            newCall.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(GoogleTasksException.Network(str(R.string.gtasks_err_network), e))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        try {
                            cont.resume(Reply(r.code, r.body?.string().orEmpty()))
                        } catch (e: IOException) {
                            cont.resumeWithException(GoogleTasksException.Network(str(R.string.gtasks_err_network), e))
                        }
                    }
                }
            })
        }
    }

    private fun failure(reply: Reply): GoogleTasksException = when (reply.code) {
        401 -> GoogleTasksException.Auth(str(R.string.gtasks_err_reconnect))
        403 -> if (reply.body.contains("RateLimitExceeded", ignoreCase = true)) {
            GoogleTasksException.RateLimit(str(R.string.gtasks_err_rate_limit))
        } else {
            GoogleTasksException.Auth(str(R.string.gtasks_err_reconnect))
        }
        404, 410 -> GoogleTasksException.NotFound(str(R.string.gtasks_err_not_found))
        429 -> GoogleTasksException.RateLimit(str(R.string.gtasks_err_rate_limit))
        in 500..599 -> GoogleTasksException.Server(str(R.string.gtasks_err_server, reply.code), reply.code)
        else -> GoogleTasksException.Server(str(R.string.gtasks_err_rejected, reply.code), reply.code)
    }

    private inline fun <reified T> decode(reply: Reply): T = try {
        GoogleJson.decodeFromString<T>(reply.body)
    } catch (e: SerializationException) {
        throw GoogleTasksException.Server(str(R.string.gtasks_err_bad_reply), reply.code)
    }

    private fun str(id: Int, vararg args: Any): String = context.getString(id, *args)

    private class Reply(val code: Int, val body: String)

    private companion object {
        val BASE_URL = "https://tasks.googleapis.com/tasks/v1/".toHttpUrl()
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
