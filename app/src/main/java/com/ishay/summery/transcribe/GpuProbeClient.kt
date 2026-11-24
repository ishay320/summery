package com.ishay.summery.transcribe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Runs one GPU probe in the isolated ":gpuprobe" process. Process death without a reply is reported as CRASHED. */
internal class GpuProbeClient(private val context: Context) {

    suspend fun probe(modelPath: String, timeoutMs: Long = PROBE_TIMEOUT_MS): ProbeOutcome =
        withTimeoutOrNull(timeoutMs) { bindAndAsk(modelPath) } ?: ProbeOutcome(ProbeKind.TIMEOUT)

    private suspend fun bindAndAsk(modelPath: String): ProbeOutcome = suspendCancellableCoroutine { cont ->
        val main = Handler(Looper.getMainLooper())
        var connection: ServiceConnection? = null

        fun finish(outcome: ProbeOutcome) {
            connection?.let { runCatching { context.unbindService(it) } }
            connection = null
            if (cont.isActive) cont.resume(outcome)
        }

        val reply = Messenger(
            Handler(Looper.getMainLooper()) { msg ->
                if (msg.what == GpuProbeService.MSG_RESULT) {
                    val text = msg.data.getString(GpuProbeService.KEY_TEXT)
                    finish(ProbeOutcome(if (msg.arg1 == 1) ProbeKind.OK else ProbeKind.FAILED, text))
                }
                true
            },
        )

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                try {
                    val request = Message.obtain(null, GpuProbeService.MSG_PROBE)
                    request.data = Bundle().apply { putString(GpuProbeService.KEY_PATH, modelPath) }
                    request.replyTo = reply
                    Messenger(service).send(request)
                } catch (e: Exception) {
                    finish(ProbeOutcome(ProbeKind.CRASHED))
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) = finish(ProbeOutcome(ProbeKind.CRASHED))
            override fun onBindingDied(name: ComponentName?) = finish(ProbeOutcome(ProbeKind.CRASHED))
            override fun onNullBinding(name: ComponentName?) = finish(ProbeOutcome(ProbeKind.FAILED, "probe service unavailable"))
        }
        connection = conn
        cont.invokeOnCancellation { main.post { runCatching { context.unbindService(conn) } } }

        val bound = try {
            context.bindService(Intent(context, GpuProbeService::class.java), conn, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            false
        }
        if (!bound) finish(ProbeOutcome(ProbeKind.FAILED, "cannot bind probe service"))
    }

    companion object {
        const val PROBE_TIMEOUT_MS = 90_000L
    }
}
