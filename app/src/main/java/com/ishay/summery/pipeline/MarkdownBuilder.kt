package com.ishay.summery.pipeline

data class MarkdownLabels(
    val summary: String = "Summary",
    val transcript: String = "Transcript",
    val duration: String = "Duration",
    val preset: String = "Preset",
)

data class MarkdownSegment(val startMs: Long, val text: String, val speaker: String? = null)

/** Pure markdown assembly, no Android dependencies. */
object MarkdownBuilder {

    fun build(
        title: String,
        dateText: String,
        durationMs: Long,
        presetName: String?,
        summaryMarkdown: String?,
        segments: List<MarkdownSegment>?,
        labels: MarkdownLabels = MarkdownLabels(),
    ): String = buildString {
        append("# ").append(title.trim()).append("\n\n")
        append(dateText).append("\n\n")
        append("**").append(labels.duration).append(":** ").append(formatTimestamp(durationMs)).append('\n')
        if (summaryMarkdown != null && presetName != null) {
            append("**").append(labels.preset).append(":** ").append(presetName).append('\n')
        }
        if (!summaryMarkdown.isNullOrBlank()) {
            append("\n## ").append(labels.summary).append("\n\n")
            append(summaryMarkdown.trim()).append('\n')
        }
        val lines = segments.orEmpty().filter { it.text.isNotBlank() }
        if (lines.isNotEmpty()) {
            append("\n## ").append(labels.transcript).append("\n\n")
            lines.forEach {
                append("**[").append(formatTimestamp(it.startMs))
                if (it.speaker != null) append("] ").append(it.speaker).append(":** ") else append("]** ")
                append(it.text.trim()).append("\n\n")
            }
        }
    }.trimEnd() + "\n"

    fun formatTimestamp(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0) / 1000)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    fun sanitizeFileName(title: String): String {
        val cleaned = title.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.')
            .take(60)
        return cleaned.ifEmpty { "recording" }
    }

    fun toPlainText(markdown: String): String = markdown.lines().joinToString("\n") { raw ->
        var line = raw.trimEnd()
        line = line.replace(Regex("^#{1,6}\\s+"), "")
        line = line.replace(Regex("^(\\s*)[-*]\\s+\\[( |x|X)]\\s+")) { m -> m.groupValues[1] + (if (m.groupValues[2] == " ") "☐ " else "☑ ") }
        line = line.replace(Regex("^(\\s*)[-*]\\s+"), "$1• ")
        line = line.replace(Regex("^>\\s?"), "")
        line = line.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1").replace(Regex("__(.+?)__"), "$1")
        line = line.replace(Regex("(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![*\\w])"), "$1")
        line.replace("`", "")
    }.replace(Regex("\\n{3,}"), "\n\n").trim() + "\n"
}
