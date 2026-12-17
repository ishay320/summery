package com.ishay.summery.domain

/**
 * Decides what happens automatically to an imported recording. Checked in order, first match wins:
 * too short -> NONE; ignored caller -> NONE; only-callers set and no match -> NONE; otherwise [ImportRules.processing].
 */
fun ImportRules.decide(fileName: String?, durationMs: Long): AutoProcess {
    if (durationMs < minDurationSec * 1000L) return AutoProcess.NONE
    val name = fileName?.lowercase()
    if (name != null && ignoreCallers.any { entry -> entry.isNotBlank() && name.contains(entry.trim().lowercase()) }) {
        return AutoProcess.NONE
    }
    val only = onlyCallers.filter { it.isNotBlank() }
    if (only.isNotEmpty() && (name == null || only.none { name.contains(it.trim().lowercase()) })) {
        return AutoProcess.NONE
    }
    return processing
}
