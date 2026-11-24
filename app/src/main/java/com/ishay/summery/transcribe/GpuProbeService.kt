package com.ishay.summery.transcribe

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Process
import com.ishay.summery.whisper.WhisperContext
import com.ishay.summery.whisper.selfTest

/**
 * Runs in its own process (":gpuprobe") so a native GPU-driver crash kills only this process.
 * Deliberately plain code (no Hilt). Request: [MSG_PROBE] with [KEY_PATH] and replyTo; reply: [MSG_RESULT],
 * arg1 = 1 on success, [KEY_TEXT] = backend name or failure message.
 */
class GpuProbeService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("gpu-probe").also { it.start() }
        messenger = Messenger(
            Handler(thread.looper) { msg ->
                if (msg.what == MSG_PROBE) handleProbe(msg)
                true
            },
        )
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        thread.quitSafely()
        super.onDestroy()
        // Nothing else lives in this process; free the driver/model memory immediately.
        Process.killProcess(Process.myPid())
    }

    private fun handleProbe(msg: Message) {
        val replyTo = msg.replyTo ?: return
        val path = msg.data.getString(KEY_PATH).orEmpty()
        var ok = false
        val text: String = try {
            WhisperContext.create(path, useGpu = true).use { ctx ->
                if (ctx.selfTest()) {
                    ok = true
                    ctx.backendName
                } else {
                    "GPU self-test failed"
                }
            }
        } catch (e: Exception) {
            e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        }
        val reply = Message.obtain(null, MSG_RESULT, if (ok) 1 else 0, 0)
        reply.data = Bundle().apply { putString(KEY_TEXT, text) }
        try {
            replyTo.send(reply)
        } catch (_: Exception) {
            // client is gone
        }
    }

    companion object {
        const val MSG_PROBE = 1
        const val MSG_RESULT = 2
        const val KEY_PATH = "path"
        const val KEY_TEXT = "text"
    }
}
