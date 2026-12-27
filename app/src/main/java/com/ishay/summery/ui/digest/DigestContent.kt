package com.ishay.summery.ui.digest

import com.ishay.summery.domain.DigestRange
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One non-blank Markdown line of a digest. [cites] = 1-based source numbers, distinct, in order of appearance; [task] = a `- [ ]` line. */
data class DigestLine(val markdown: String, val cites: List<Int>, val task: Boolean)

private val TASK_LINE = Regex("""^\s*[-*]\s+\[([ xX])\]\s*(.*)$""")
private val CITATION = Regex("""\s*\[(\d+(?:\s*,\s*\d+)*)]""" + "(?!\\()")
private val STAMP_FORMAT = DateTimeFormatter.ofPattern("dd/MM HH:mm")
private const val DAY_MS = 86_400_000L

/**
 * Splits [markdown] into lines. Citations `[3]` / `[1, 4]` (not followed by `(`) are removed from the text; only numbers in
 * 1..[sourceCount] are kept. A task line `- [ ] x` or `* [x] x` keeps just `x` as its text.
 */
fun digestLines(markdown: String, sourceCount: Int): List<DigestLine> =
    markdown.lineSequence().filter { it.isNotBlank() }.map { raw ->
        val task = TASK_LINE.find(raw)
        val body = task?.groupValues?.get(2) ?: raw
        val cites = LinkedHashSet<Int>()
        val text = CITATION.replace(body) { match ->
            match.groupValues[1].split(',').forEach { number ->
                number.trim().toIntOrNull()?.takeIf { it in 1..sourceCount }?.let(cites::add)
            }
            ""
        }
        DigestLine(
            markdown = if (task != null) text.trim() else text.trimEnd(),
            cites = cites.toList(),
            task = task != null,
        )
    }.toList()

/** Recordings started before this are outside a digest made at [nowMs]; 0 = no limit. */
fun digestSinceMs(range: DigestRange, nowMs: Long): Long = range.days?.let { nowMs - it * DAY_MS } ?: 0L

/** "dd/MM HH:mm" in the local zone: a recording's label in digests. */
fun digestStampLabel(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(STAMP_FORMAT)
