package com.ishay.summery.transcribe

enum class ProbeKind { OK, FAILED, CRASHED, TIMEOUT }

/** [message] = backend name when OK, otherwise the failure text reported by the probe process (null for crash/timeout). */
data class ProbeOutcome(val kind: ProbeKind, val message: String? = null) {
    val ok: Boolean get() = kind == ProbeKind.OK
}

/** The probe result is only valid for the exact model file, app build and native GPU library it was measured with. */
object GpuProbeKey {
    fun of(modelPath: String, modelSizeBytes: Long, versionCode: Long, libStamp: Long): String =
        "$modelPath|$modelSizeBytes|$versionCode|$libStamp"
}

/** Persists the last probe outcome with its key. One entry: a new key (new model/build) simply misses and re-probes. */
class GpuProbeCache(private val store: GuardStore) {
    fun lookup(key: String): ProbeOutcome? {
        if (store.getString(KEY) != key) return null
        val kind = runCatching { ProbeKind.valueOf(store.getString(KIND).orEmpty()) }.getOrNull() ?: return null
        return ProbeOutcome(kind, store.getString(MESSAGE))
    }

    fun save(key: String, outcome: ProbeOutcome) {
        store.commit(mapOf(KEY to key, KIND to outcome.kind.name, MESSAGE to outcome.message))
    }

    fun clear() {
        store.commit(mapOf(KEY to null, KIND to null, MESSAGE to null))
    }

    private companion object {
        const val KEY = "gpu_probe_key"
        const val KIND = "gpu_probe_kind"
        const val MESSAGE = "gpu_probe_message"
    }
}
