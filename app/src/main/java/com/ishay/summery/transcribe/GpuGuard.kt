package com.ishay.summery.transcribe

/** Synchronous key-value persistence (SharedPreferences in production). `null` value removes the key. */
interface GuardStore {
    fun getBoolean(key: String): Boolean
    fun getString(key: String): String?
    fun getLong(key: String): Long
    fun commit(values: Map<String, Any?>)
}

/**
 * Persistent GPU failure/crash state machine. Pure Kotlin.
 *
 * [beginProbe] writes a marker before any GPU native work; [endProbe] clears it once the GPU has proven itself.
 * If the process dies in between, the marker survives and the next construction disables the GPU with [crashReason].
 * A disabled GPU stays disabled (across restarts) until [reset].
 */
class GpuGuard(
    private val store: GuardStore,
    private val clock: () -> Long,
    crashReason: String,
    private val log: (String) -> Unit = {},
) {
    @get:Synchronized
    var disabledReason: String? = store.getString(KEY_REASON)
        private set

    @get:Synchronized
    var disabledAtMs: Long? = if (disabledReason != null) store.getLong(KEY_AT) else null
        private set

    val isDisabled: Boolean get() = disabledReason != null

    init {
        if (store.getBoolean(KEY_PENDING)) {
            log("GPU probe marker found at startup: previous process died during GPU use")
            recordFailure(crashReason)
        }
    }

    @Synchronized
    fun beginProbe() {
        store.commit(mapOf(KEY_PENDING to true))
    }

    @Synchronized
    fun endProbe() {
        if (store.getBoolean(KEY_PENDING)) store.commit(mapOf(KEY_PENDING to null))
    }

    @Synchronized
    fun recordFailure(reason: String) {
        val now = clock()
        disabledReason = reason
        disabledAtMs = now
        store.commit(mapOf(KEY_REASON to reason, KEY_AT to now, KEY_PENDING to null))
        log("GPU disabled: $reason")
    }

    @Synchronized
    fun reset() {
        disabledReason = null
        disabledAtMs = null
        store.commit(mapOf(KEY_REASON to null, KEY_AT to null, KEY_PENDING to null))
        log("GPU failure state reset")
    }

    private companion object {
        const val KEY_PENDING = "gpu_probe_pending"
        const val KEY_REASON = "gpu_disabled_reason"
        const val KEY_AT = "gpu_disabled_at"
    }
}
