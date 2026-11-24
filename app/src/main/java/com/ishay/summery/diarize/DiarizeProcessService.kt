package com.ishay.summery.diarize

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import com.ishay.summery.domain.SpeakerStage
import java.util.concurrent.CancellationException

/**
 * Runs in its own process (":diarize"): sherpa-onnx diarization cannot be interrupted from Kotlin, so cancelling means
 * killing this process (done on unbind). Deliberately plain code (no Hilt).
 *
 * Protocol (Messenger): client sends [MSG_RUN] (data = [DiarizeRequest] bundle, replyTo) and optionally [MSG_CANCEL].
 * Service replies [MSG_PROGRESS] (arg1 = [SpeakerStage] ordinal, data [KEY_FRACTION] = fraction within the stage) and finally
 * [MSG_RESULT] (arg1 = 1 ok: [KEY_STARTS]/[KEY_ENDS]/[KEY_SPEAKERS]; arg1 = 0: [KEY_ERROR_KIND] ordinal of
 * [DiarizeErrorKind] + [KEY_ERROR_TEXT]).
 */
class DiarizeProcessService : Service() {
    private val messenger = Messenger(
        Handler(Looper.getMainLooper()) { msg ->
            when (msg.what) {
                MSG_RUN -> startRun(msg)
                MSG_CANCEL -> cancelled = true
            }
            true
        },
    )

    @Volatile private var cancelled = false
    private var started = false

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onUnbind(intent: Intent?): Boolean {
        killSelf()
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        killSelf()
    }

    /** Nothing else lives in this process; this is also how a running native call is aborted. */
    private fun killSelf() {
        Process.killProcess(Process.myPid())
    }

    private fun startRun(msg: Message) {
        val replyTo = msg.replyTo ?: return
        if (started) return
        started = true
        val request = DiarizeRequest.fromBundle(msg.data)
        Thread(null, { run(request, replyTo) }, "summery-diarize", STACK_SIZE).start()
    }

    private fun run(request: DiarizeRequest, replyTo: Messenger) {
        var lastNs = 0L
        val progress = { stage: SpeakerStage, local: Float, force: Boolean ->
            val now = System.nanoTime()
            if (force || lastNs == 0L || now - lastNs >= PROGRESS_INTERVAL_NS) {
                lastNs = now
                send(replyTo, Message.obtain(null, MSG_PROGRESS, stage.ordinal, 0).apply {
                    data = Bundle().apply { putFloat(KEY_FRACTION, local) }
                })
            }
        }
        val reply = Message.obtain(null, MSG_RESULT)
        try {
            val turns = DiarizeEngine.run(request, { cancelled }, progress)
            val arrays = TurnCodec.encode(turns)
            reply.arg1 = 1
            reply.data = Bundle().apply {
                putLongArray(KEY_STARTS, arrays.startsMs)
                putLongArray(KEY_ENDS, arrays.endsMs)
                putIntArray(KEY_SPEAKERS, arrays.speakers)
            }
        } catch (e: CancellationException) {
            return
        } catch (e: Throwable) {
            val (kind, text) = when (e) {
                is DiarizeException -> e.kind to (e.message ?: "")
                is OutOfMemoryError -> DiarizeErrorKind.MEMORY to "Out of memory"
                else -> DiarizeErrorKind.ENGINE to (e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
            }
            reply.arg1 = 0
            reply.data = Bundle().apply {
                putInt(KEY_ERROR_KIND, kind.ordinal)
                putString(KEY_ERROR_TEXT, text)
            }
        }
        send(replyTo, reply)
    }

    private fun send(to: Messenger, message: Message) {
        try {
            to.send(message)
        } catch (_: Exception) {
            // client is gone; unbind will kill this process
        }
    }

    companion object {
        const val MSG_RUN = 1
        const val MSG_CANCEL = 2
        const val MSG_PROGRESS = 3
        const val MSG_RESULT = 4
        const val KEY_FRACTION = "fraction"
        const val KEY_STARTS = "starts"
        const val KEY_ENDS = "ends"
        const val KEY_SPEAKERS = "speakers"
        const val KEY_ERROR_KIND = "errorKind"
        const val KEY_ERROR_TEXT = "errorText"
        private const val PROGRESS_INTERVAL_NS = 250_000_000L
        private const val STACK_SIZE = 8L * 1024 * 1024
    }
}
