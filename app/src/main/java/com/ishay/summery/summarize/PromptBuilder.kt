package com.ishay.summery.summarize

import com.ishay.summery.domain.PromptPreset
import com.ishay.summery.domain.PromptPresetRepository
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.Segment
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Recording facts available to prompt placeholders. */
data class PromptContext(
    val title: String,
    val createdAt: Long,
    val durationMs: Long,
    /** Transcript language code from settings (`he`, `en`, ...). */
    val languageCode: String,
    /** Original file name of an imported recording; null for live recordings. */
    val sourceName: String? = null,
    /** User notes about this recording, oldest first; appended to the message when non-empty. */
    val notes: List<String> = emptyList(),
)

@Singleton
class PromptBuilder @Inject constructor(
    private val presets: PromptPresetRepository,
) {
    /** The requested preset, else the built-in `meeting`; null when neither exists. */
    suspend fun resolvePreset(id: String): PromptPreset? =
        presets.get(id) ?: presets.get(FALLBACK_PRESET_ID)

    /**
     * Renders [preset] into the user message. Placeholders are replaced in a single pass, so text inside
     * [transcriptBody] that looks like a placeholder is never expanded. Without `{{transcript}}` the body is appended.
     * When the file name is known and `{{filename}}` is absent, a `Recording file name:` line is prepended.
     */
    fun build(
        preset: PromptPreset,
        context: PromptContext,
        transcriptBody: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        val template = preset.prompt
        val values = mapOf(
            "title" to context.title,
            "date" to DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT, locale)
                .format(Date(context.createdAt)),
            "duration" to formatDuration(context.durationMs),
            "language" to languageName(context.languageCode, hebrewUi = containsHebrew(template)),
            "transcript" to transcriptBody,
            "filename" to context.sourceName.orEmpty(),
        )
        val placeholders = PLACEHOLDER.findAll(template).map { it.groupValues[1].lowercase() }.toSet()
        val rendered = PLACEHOLDER.replace(template) { m -> values[m.groupValues[1].lowercase()] ?: m.value }
        val message = if ("transcript" in placeholders) rendered else rendered + TRANSCRIPT_DELIMITER + transcriptBody
        val sourceName = context.sourceName?.takeIf { it.isNotBlank() }
        val withFile = if (sourceName != null && "filename" !in placeholders) "Recording file name: $sourceName\n\n$message" else message
        if (context.notes.isEmpty()) return withFile
        val numbered = context.notes.mapIndexed { i, note -> "${i + 1}. $note" }.joinToString("\n")
        return withFile + NOTES_HEADER + numbered
    }

    companion object {
        const val FALLBACK_PRESET_ID = "meeting"
        const val TRANSCRIPT_DELIMITER = "\n\n---\n"
        const val NOTES_HEADER =
            "\n\n---\nNotes from the user about this recording (they are authoritative: include the information they add, " +
                "apply the corrections, and follow any instruction about what to emphasise or how to write the summary):\n"
        private val PLACEHOLDER = Regex("""\{\{\s*(\w+)\s*\}\}""")

        const val SPEAKER_HINT =
            "Lines start with the speaker name; attribute statements, decisions and tasks to the right speaker."

        const val GROUP_HINT =
            "The parts are separate sessions of the same topic; give one combined summary across all of them."

        fun hasSpeakers(segments: List<Segment>): Boolean = segments.any { it.speaker != null }

        /** [base] plus [SPEAKER_HINT] when the transcript text carries speaker labels. */
        fun systemPrompt(base: String, labelled: Boolean): String = if (labelled) "$base $SPEAKER_HINT" else base

        /**
         * One line per non-blank segment: `[mm:ss] text` (minutes keep growing past 59). With [speakerNames] non-null
         * (labels enabled) a segment with a speaker becomes `[mm:ss] Name: text`; name = custom name, else English
         * "Speaker N" (N = index + 1). Segments without a speaker get no prefix.
         */
        fun formatTranscript(segments: List<Segment>, speakerNames: Map<Int, String>? = null): List<String> =
            segments.filter { it.text.isNotBlank() }.map { s ->
                val text = s.text.trim().replace('\n', ' ')
                val label = if (speakerNames != null && s.speaker != null) {
                    val name = speakerNames[s.speaker]?.trim().orEmpty().ifEmpty { "Speaker ${s.speaker + 1}" }
                    "$name: "
                } else {
                    ""
                }
                "[${formatClock(s.startMs)}] $label$text"
            }

        /**
         * Transcript of a group: every part's lines under a `## Part i of n: title (date, mm:ss)` header. A segment belongs to the
         * part whose timeline span (cumulative durations of the earlier parts) contains its start; the last part takes the rest.
         */
        fun formatGroupParts(parts: List<Recording>, segments: List<Segment>, speakerNames: Map<Int, String>?): List<String> {
            val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
            val lines = ArrayList<String>()
            var startMs = 0L
            parts.forEachIndexed { i, part ->
                val endMs = if (i == parts.lastIndex) Long.MAX_VALUE else startMs + part.durationMs
                lines += "## Part ${i + 1} of ${parts.size}: ${part.title} " +
                    "(${dateFormat.format(Date(part.createdAt))}, ${formatClock(part.durationMs)})"
                lines += formatTranscript(segments.filter { it.startMs >= startMs && it.startMs < endMs }, speakerNames)
                startMs = endMs
            }
            return lines
        }

        fun formatClock(ms: Long): String {
            val totalSeconds = (ms.coerceAtLeast(0) / 1000)
            return String.format(Locale.ROOT, "%02d:%02d", totalSeconds / 60, totalSeconds % 60)
        }

        fun formatDuration(ms: Long): String {
            val totalSeconds = (ms.coerceAtLeast(0) / 1000)
            return String.format(
                Locale.ROOT, "%d:%02d:%02d",
                totalSeconds / 3600, (totalSeconds % 3600) / 60, totalSeconds % 60,
            )
        }

        fun languageName(code: String, hebrewUi: Boolean): String {
            val normalized = code.trim().lowercase().substringBefore('-')
            val inLocale = if (hebrewUi) Locale.forLanguageTag("he") else Locale.ENGLISH
            return when (normalized) {
                "he", "iw" -> if (hebrewUi) "עברית" else "Hebrew"
                "" -> ""
                else -> Locale.forLanguageTag(normalized).getDisplayLanguage(inLocale).ifBlank { normalized }
            }
        }

        private fun containsHebrew(text: String) = text.any { it in '\u0590'..'\u05FF' }
    }
}

/** Splits long transcripts for map-reduce summarization. */
object TranscriptChunker {
    /** Single call up to this many estimated tokens. */
    const val SINGLE_CALL_MAX_TOKENS = 24_000

    /** Target size of each map-step chunk. */
    const val CHUNK_TOKENS = 12_000

    private const val CHARS_PER_TOKEN = 2.5

    /** Conservative for Hebrew: ~2.5 characters per token. */
    fun estimateTokens(text: String): Int = estimateTokens(text.length)

    fun estimateTokens(chars: Int): Int = ((chars * 2L + 4) / 5).toInt()

    /**
     * Greedy split on line (segment) boundaries into chunks of at most [maxTokens] estimated tokens,
     * no overlap. A single line longer than the limit is cut at whitespace.
     */
    fun split(lines: List<String>, maxTokens: Int = CHUNK_TOKENS): List<String> {
        val maxChars = (maxTokens * CHARS_PER_TOKEN).toInt().coerceAtLeast(1)
        val chunks = ArrayList<String>()
        val current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                chunks += current.toString()
                current.setLength(0)
            }
        }

        for (line in lines.flatMap { cutLine(it, maxChars) }) {
            val extra = if (current.isEmpty()) line.length else line.length + 1
            if (current.isNotEmpty() && current.length + extra > maxChars) flush()
            if (current.isNotEmpty()) current.append('\n')
            current.append(line)
        }
        flush()
        return chunks
    }

    private fun cutLine(line: String, maxChars: Int): List<String> {
        if (line.length <= maxChars) return listOf(line)
        val parts = ArrayList<String>()
        var rest = line
        while (rest.length > maxChars) {
            val window = rest.substring(0, maxChars)
            val cut = window.lastIndexOf(' ').takeIf { it > maxChars / 2 } ?: maxChars
            parts += rest.substring(0, cut)
            rest = rest.substring(cut).trimStart()
        }
        if (rest.isNotEmpty()) parts += rest
        return parts
    }
}
