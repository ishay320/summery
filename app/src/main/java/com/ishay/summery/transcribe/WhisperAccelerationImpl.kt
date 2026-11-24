package com.ishay.summery.transcribe

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ishay.summery.R
import com.ishay.summery.domain.AccelerationBenchmark
import com.ishay.summery.domain.AccelerationStatus
import com.ishay.summery.domain.ModelManager
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.WhisperAcceleration
import com.ishay.summery.whisper.GpuUnavailableException
import com.ishay.summery.whisper.WhisperContext
import com.ishay.summery.whisper.WhisperGpu
import com.ishay.summery.whisper.WhisperParams
import com.ishay.summery.whisper.selfTest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A loaded whisper model plus whether it runs on the GPU (the only case needing the crash marker). */
internal class LoadedWhisper(val context: WhisperContext, val gpu: Boolean) {
    var released = false
}

/**
 * Owns whisper context loading (GPU attempt with CPU fallback), the GPU failure/crash guard and the benchmark.
 * Transcription and benchmark share [jobLock] so only one model is in RAM at a time.
 * All load/release/decode helpers are blocking and must run on the whisper thread.
 */
@Singleton
class WhisperAccelerationImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val models: ModelManager,
    private val settings: SettingsRepository,
) : WhisperAcceleration {

    internal val jobLock = Mutex()

    private val guard = GpuGuard(
        store = PrefsGuardStore(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)),
        clock = System::currentTimeMillis,
        crashReason = context.getString(R.string.tr_gpu_reason_crash),
        log = { Log.i(TAG, it) },
    )

    private val _status = MutableStateFlow(
        AccelerationStatus(
            gpuInBuild = WhisperGpu.availableInBuild,
            lastBackend = null,
            gpuDisabledReason = guard.disabledReason,
        ),
    )
    override val status: StateFlow<AccelerationStatus> = _status.asStateFlow()

    private val probeStore = PrefsGuardStore(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    private val probeCache = GpuProbeCache(probeStore)
    private val probeClient = GpuProbeClient(context)

    override fun resetGpuFailure() {
        guard.reset()
        probeCache.clear()
        publishDisabledReason()
    }

    // ---------------------------------------------------------------- GPU gate (suspend; callers hold jobLock)

    /**
     * Decides whether an in-process GPU load may be attempted. Before the first in-process GPU use for a given
     * (model, app build, GPU library) the GPU is exercised in the isolated ":gpuprobe" process: a driver crash then
     * only kills that process. Any non-OK probe disables the GPU until [resetGpuFailure].
     */
    internal suspend fun gpuAllowed(modelPath: String, useGpuSetting: Boolean): Boolean {
        when {
            !useGpuSetting -> Log.i(TAG, "GPU not requested (setting off)")
            !WhisperGpu.availableInBuild -> Log.i(TAG, "GPU not in this build")
            guard.isDisabled -> Log.i(TAG, "GPU disabled (${guard.disabledReason})")
            else -> return probeGate(modelPath)
        }
        return false
    }

    private suspend fun probeGate(modelPath: String): Boolean {
        val key = probeKey(modelPath)
        val outcome = probeCache.lookup(key) ?: run {
            Log.i(TAG, "No cached GPU probe for this model/build: probing in isolated process")
            probeClient.probe(modelPath).also {
                probeCache.save(key, it)
                Log.i(TAG, "GPU probe finished: ${it.kind} ${it.message.orEmpty()}")
            }
        }
        if (outcome.ok) {
            Log.i(TAG, "GPU probe OK (${outcome.message}): in-process GPU load allowed")
            return true
        }
        if (!guard.isDisabled) fail(probeReason(outcome))
        return false
    }

    private fun probeReason(o: ProbeOutcome): String = when (o.kind) {
        ProbeKind.CRASHED -> context.getString(R.string.tr_gpu_reason_probe_crashed)
        ProbeKind.TIMEOUT -> context.getString(R.string.tr_gpu_reason_probe_timeout)
        else -> context.getString(R.string.tr_gpu_reason_probe_failed, o.message?.takeIf { it.isNotBlank() } ?: "?")
    }

    private fun probeKey(modelPath: String): String {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        val lib = java.io.File(context.applicationInfo.nativeLibraryDir, "libwhisper_vulkan.so").lastModified()
        return GpuProbeKey.of(modelPath, java.io.File(modelPath).length(), pi.longVersionCode, if (lib > 0) lib else pi.lastUpdateTime)
    }

    // ---------------------------------------------------------------- loading (blocking, whisper thread)

    /** [tryGpu] must come from [gpuAllowed]. */
    internal fun load(modelPath: String, tryGpu: Boolean): LoadedWhisper {
        if (tryGpu) tryLoadGpu(modelPath)?.let { return it }
        return loadCpu(modelPath)
    }

    internal fun loadCpu(modelPath: String): LoadedWhisper {
        val ctx = WhisperContext.create(modelPath, useGpu = false)
        val loaded = LoadedWhisper(ctx, gpu = false)
        publishBackend(loaded)
        return loaded
    }

    /** Null = GPU failed (already recorded and disabled); the caller loads the CPU. */
    private fun tryLoadGpu(modelPath: String): LoadedWhisper? {
        Log.i(TAG, "Attempting GPU load")
        guard.beginProbe()
        var ctx: WhisperContext? = null
        try {
            ctx = WhisperContext.create(modelPath, useGpu = true)
            if (!ctx.selfTest()) {
                closeQuietly(ctx)
                fail(context.getString(R.string.tr_gpu_reason_selftest))
                return null
            }
            val loaded = LoadedWhisper(ctx, gpu = true)
            Log.i(TAG, "GPU self-test passed; marker kept until the first window decodes")
            publishBackend(loaded)
            return loaded
        } catch (e: GpuUnavailableException) {
            closeQuietly(ctx)
            fail(context.getString(R.string.tr_gpu_reason_unavailable, detail(e)))
        } catch (e: Exception) {
            closeQuietly(ctx)
            fail(context.getString(R.string.tr_gpu_reason_error, detail(e)))
        }
        return null
    }

    /** First successful window on GPU proves it; clears the crash marker. */
    internal fun onWindowDecoded(w: LoadedWhisper) {
        if (w.gpu) guard.endProbe()
    }

    /** A GPU decode threw mid-job: disable the GPU; the caller reloads the CPU and continues. */
    internal fun onGpuDecodeFailure(e: Exception) {
        fail(context.getString(R.string.tr_gpu_reason_decode, detail(e)))
    }

    internal fun release(w: LoadedWhisper) {
        if (w.released) return
        w.released = true
        closeQuietly(w.context)
        if (w.gpu) guard.endProbe()
    }

    private fun fail(reason: String) {
        guard.recordFailure(reason)
        publishDisabledReason()
    }

    private fun closeQuietly(ctx: WhisperContext?) {
        if (ctx == null) return
        try {
            ctx.close()
        } catch (e: Exception) {
            Log.w(TAG, "Closing whisper context failed", e)
        }
    }

    private fun detail(e: Throwable): String = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    private fun publishBackend(w: LoadedWhisper) {
        val base = runCatching { w.context.backendName }.getOrNull()?.takeIf { it.isNotBlank() } ?: "CPU"
        val name = if (w.gpu) context.getString(R.string.tr_gpu_backend_probed, base) else base
        Log.i(TAG, "Loaded backend: $name")
        _status.update { it.copy(lastBackend = name) }
    }

    private fun publishDisabledReason() {
        _status.update { it.copy(gpuDisabledReason = guard.disabledReason) }
    }

    // ---------------------------------------------------------------- benchmark

    override suspend fun benchmark(): AccelerationBenchmark = jobLock.withLock {
        val modelPath = models.activeModelPath() ?: throw NoModelException()
        val s = settings.current()
        val threads = if (s.whisperThreads > 0) s.whisperThreads else WhisperContext.recommendedThreads()
        val params = WhisperParams(language = "he", threads = threads, beamSize = 1, initialPrompt = null, useContext = false)
        val warmup = SyntheticSpeech.generate(WARMUP_MS)
        val sample = SyntheticSpeech.generate(BENCH_MS)
        val job = currentCoroutineContext().job
        val isCancelled = { !job.isActive }

        val dispatcher = Executors.newSingleThreadExecutor { r -> Thread(null, r, "summery-whisper-bench") }.asCoroutineDispatcher()
        try {
            val cpuMs = withContext(dispatcher) {
                val loaded = loadCpu(modelPath)
                try {
                    timed(loaded, warmup, sample, params, isCancelled)
                } finally {
                    release(loaded)
                }
            }
            Log.i(TAG, "Benchmark CPU: ${cpuMs}ms")

            var gpuMs: Long? = null
            var gpuError: String? = null
            when {
                !WhisperGpu.availableInBuild -> gpuError = context.getString(R.string.tr_gpu_not_in_build)
                guard.isDisabled -> gpuError = guard.disabledReason
                !gpuAllowed(modelPath, useGpuSetting = true) -> gpuError = guard.disabledReason
                else -> {
                    val result = withContext(dispatcher) {
                        val loaded = tryLoadGpu(modelPath) ?: return@withContext null
                        try {
                            val ms = timed(loaded, warmup, sample, params, isCancelled)
                            onWindowDecoded(loaded)
                            ms
                        } catch (e: Exception) {
                            onGpuDecodeFailure(e)
                            null
                        } finally {
                            release(loaded)
                        }
                    }
                    if (result != null) gpuMs = result else gpuError = guard.disabledReason
                }
            }
            Log.i(TAG, "Benchmark GPU: ${gpuMs}ms error=$gpuError")
            AccelerationBenchmark(cpuMs = cpuMs, gpuMs = gpuMs, gpuError = gpuError)
        } finally {
            withContext(NonCancellable) { dispatcher.close() }
        }
    }

    /** Discards a short warm-up pass (kernel/pipeline compilation), then times one 30 s window. */
    private fun timed(
        loaded: LoadedWhisper,
        warmup: FloatArray,
        sample: FloatArray,
        params: WhisperParams,
        isCancelled: () -> Boolean,
    ): Long {
        loaded.context.transcribe(warmup, 0L, params, isCancelled) { }
        val t0 = SystemClock.elapsedRealtime()
        loaded.context.transcribe(sample, 0L, params, isCancelled) { }
        return SystemClock.elapsedRealtime() - t0
    }

    private companion object {
        const val TAG = "WhisperAccel"
        const val PREFS = "whisper_accel"
        const val WARMUP_MS = 2_000
        const val BENCH_MS = 30_000
    }
}

private class PrefsGuardStore(private val prefs: android.content.SharedPreferences) : GuardStore {
    override fun getBoolean(key: String) = prefs.getBoolean(key, false)
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun getLong(key: String) = prefs.getLong(key, 0L)
    override fun commit(values: Map<String, Any?>) {
        val e = prefs.edit()
        for ((k, v) in values) {
            when (v) {
                null -> e.remove(k)
                is Boolean -> e.putBoolean(k, v)
                is String -> e.putString(k, v)
                is Long -> e.putLong(k, v)
                else -> error("Unsupported pref value for $k")
            }
        }
        e.commit()
    }
}
