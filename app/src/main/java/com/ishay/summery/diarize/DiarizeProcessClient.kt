package com.ishay.summery.diarize

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.ishay.summery.domain.SpeakerStage
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Runs one diarization job in the isolated ":diarize" process. Coroutine cancellation sends "cancel" and unbinds; the
 * service kills its own process on unbind, so a running native call stops immediately. Process death without a result
 * is a [DiarizeException]; a death before the child said anything (process being replaced) is retried once.
 */
internal class DiarizeProcessClient(private val context: Context) {

    private sealed interface Outcome {
        class Success(val turns: List<SpeakerTurn>) : Outcome
        class Failure(val error: DiarizeException) : Outcome
        class Died(val heardFromChild: Boolean) : Outcome
    }

    suspend fun run(request: DiarizeRequest, onProgress: (SpeakerStage, Float) -> Unit): List<SpeakerTurn> {
        var attempt = 0
        while (true) {
            when (val outcome = runOnce(request, onProgress)) {
                is Outcome.Success -> return outcome.turns
                is Outcome.Failure -> throw outcome.error
                is Outcome.Died -> {
                    if (outcome.heardFromChild || ++attempt >= MAX_ATTEMPTS) throw processDied()
                    delay(RETRY_DELAY_MS)
                }
            }
        }
    }

    private suspend fun runOnce(request: DiarizeRequest, onProgress: (SpeakerStage, Float) -> Unit): Outcome =
        suspendCancellableCoroutine { cont ->
            val main = Handler(Looper.getMainLooper())
            var connection: ServiceConnection? = null
            var service: Messenger? = null
            var heard = false

            fun finish(outcome: Outcome) {
                connection?.let { runCatching { context.unbindService(it) } }
                connection = null
                if (cont.isActive) cont.resume(outcome)
            }

            val reply = Messenger(
                Handler(Looper.getMainLooper()) { msg ->
                    heard = true
                    when (msg.what) {
                        DiarizeProcessService.MSG_PROGRESS -> {
                            val stage = SpeakerStage.entries.getOrNull(msg.arg1)
                            if (stage != null && cont.isActive) onProgress(stage, msg.data.getFloat(DiarizeProcessService.KEY_FRACTION))
                        }
                        DiarizeProcessService.MSG_RESULT -> finish(decodeResult(msg))
                    }
                    true
                },
            )

            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    try {
                        val messenger = Messenger(binder)
                        service = messenger
                        val message = Message.obtain(null, DiarizeProcessService.MSG_RUN)
                        message.data = request.toBundle()
                        message.replyTo = reply
                        messenger.send(message)
                    } catch (e: Exception) {
                        finish(Outcome.Died(heard))
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) = finish(Outcome.Died(heard))
                override fun onBindingDied(name: ComponentName?) = finish(Outcome.Died(heard))
                override fun onNullBinding(name: ComponentName?) =
                    finish(Outcome.Failure(engineFailed(IllegalStateException("speaker process unavailable"))))
            }
            connection = conn
            cont.invokeOnCancellation {
                main.post {
                    service?.let { runCatching { it.send(Message.obtain(null, DiarizeProcessService.MSG_CANCEL)) } }
                    connection?.let { runCatching { context.unbindService(it) } }
                    connection = null
                }
            }

            val bound = try {
                context.bindService(Intent(context, DiarizeProcessService::class.java), conn, Context.BIND_AUTO_CREATE)
            } catch (e: SecurityException) {
                false
            }
            if (!bound) finish(Outcome.Failure(engineFailed(IllegalStateException("cannot bind speaker process"))))
        }

    private fun decodeResult(msg: Message): Outcome {
        val data = msg.data
        if (msg.arg1 == 1) {
            return try {
                Outcome.Success(
                    TurnCodec.decode(
                        TurnArrays(
                            data.getLongArray(DiarizeProcessService.KEY_STARTS) ?: LongArray(0),
                            data.getLongArray(DiarizeProcessService.KEY_ENDS) ?: LongArray(0),
                            data.getIntArray(DiarizeProcessService.KEY_SPEAKERS) ?: IntArray(0),
                        ),
                    ),
                )
            } catch (e: IllegalArgumentException) {
                Outcome.Failure(engineFailed(e))
            }
        }
        val text = data.getString(DiarizeProcessService.KEY_ERROR_TEXT).orEmpty()
        val kind = DiarizeErrorKind.entries.getOrNull(data.getInt(DiarizeProcessService.KEY_ERROR_KIND)) ?: DiarizeErrorKind.ENGINE
        val error = when (kind) {
            DiarizeErrorKind.TOO_LONG -> tooLong(DiarizeEngine.MAX_DURATION_MIN)
            DiarizeErrorKind.DECODE -> decodeFailed(RuntimeException(text))
            DiarizeErrorKind.MEMORY -> outOfMemory(OutOfMemoryError(text))
            else -> engineFailed(RuntimeException(text))
        }
        return Outcome.Failure(error)
    }

    private companion object {
        const val MAX_ATTEMPTS = 2
        const val RETRY_DELAY_MS = 500L
    }
}
