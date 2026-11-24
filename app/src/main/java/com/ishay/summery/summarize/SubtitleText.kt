package com.ishay.summery.summarize

/** Prompt texts and answer cleanup for the one-line recording subtitle. */
object SubtitleText {
    const val MAX_CHARS = 80
    const val SOURCE_CHARS = 6_000

    const val SYSTEM =
        "You write very short, accurate titles for recordings. Reply with the title only."

    private val QUOTES = "\"'`“”„‘’«»״".toSet()
    private val LEADING_MARKERS = "#*-•>".toSet()

    fun prompt(source: String, fromSummary: Boolean): String =
        "Write a very short descriptive title (at most 8 words, no quotes, no trailing period, no markdown, " +
            "same language as the text) for this recording based on its " +
            (if (fromSummary) "summary" else "transcript") + ":\n\n" + source.take(SOURCE_CHARS)

    /** First non-blank line of the model answer with quotes, markdown and bullets stripped, capped; null when nothing is left. */
    fun clean(raw: String): String? {
        val line = raw.lineSequence().map { cleanLine(it) }.firstOrNull { it.isNotEmpty() } ?: return null
        return cap(line).takeIf { it.isNotEmpty() }
    }

    private fun cleanLine(input: String): String {
        var s = input.trim()
        while (true) {
            val before = s
            s = s.trimStart { it.isWhitespace() || it in LEADING_MARKERS }
                .trimEnd { it.isWhitespace() || it == '*' || it == '.' || it == '。' }
                .trim { it in QUOTES || it.isWhitespace() }
            if (s == before) return s
        }
    }

    private fun cap(s: String): String {
        if (s.length <= MAX_CHARS) return s
        val window = s.substring(0, MAX_CHARS)
        val cut = window.lastIndexOf(' ').takeIf { it > MAX_CHARS / 2 } ?: MAX_CHARS
        return window.substring(0, cut).trimEnd()
    }
}
