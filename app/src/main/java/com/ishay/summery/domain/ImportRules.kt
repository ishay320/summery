package com.ishay.summery.domain

/**
 * Decides what happens automatically to an imported recording. Checked in order, first match wins:
 * too short -> NONE; ignored caller -> NONE; only-callers set and no match -> NONE; otherwise [ImportRules.processing].
 */
fun ImportRules.decide(fileName: String?, durationMs: Long): AutoProcess {
    if (durationMs < minDurationSec * 1000L) return AutoProcess.NONE
    val name = fileName?.lowercase()
    if (name != null && ignoreCallers.any { entry -> entry.isNotBlank() && name.matchesEntry(entry) }) {
        return AutoProcess.NONE
    }
    val only = onlyCallers.filter { it.isNotBlank() }
    if (only.isNotEmpty() && (name == null || only.none { name.matchesEntry(it) })) {
        return AutoProcess.NONE
    }
    return processing
}

/**
 * A list line is a phone number when it has at least 7 digits and only digits, spaces, `+`, `-`, `(`, `)`.
 * A number matches when the last 9 digits of the line appear in the file name's digits; any other line
 * is a name matched case-insensitively as a substring.
 */
private fun String.matchesEntry(entry: String): Boolean {
    val text = entry.trim()
    val isNumber = text.all { it in '0'..'9' || it in " +-()" } && text.count { it in '0'..'9' } >= 7
    if (isNumber) {
        val key = text.filter { it in '0'..'9' }.takeLast(9)
        return filter { it in '0'..'9' }.contains(key)
    }
    return contains(text.lowercase())
}
