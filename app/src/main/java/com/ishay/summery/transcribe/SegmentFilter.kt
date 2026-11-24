package com.ishay.summery.transcribe

import com.ishay.summery.domain.Segment

/**
 * Drops punctuation/blank segments and whisper loop repeats: the 3rd and later consecutive identical text is rejected.
 * Distinct text is never removed, however "typical" a hallucination it looks.
 */
internal class SegmentFilter(seed: List<Segment> = emptyList()) {
    private var lastText: String? = null
    private var run = 0

    init {
        for (s in seed) accept(s.text)
    }

    fun accept(text: String): Boolean {
        val t = text.trim()
        if (t.none { it.isLetterOrDigit() }) return false
        val norm = WHITESPACE.replace(t, " ")
        if (norm == lastText) {
            run++
        } else {
            lastText = norm
            run = 1
        }
        return run < 3
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
