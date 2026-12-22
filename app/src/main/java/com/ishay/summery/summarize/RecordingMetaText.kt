package com.ishay.summery.summarize

import com.ishay.summery.domain.Tag
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Prompt and answer parsing for the one call that writes the recording subtitle and picks its tags. */
object RecordingMetaText {
    const val SYSTEM =
        "You label recordings: you write a very short, accurate title and choose the tags that apply. " +
            "Reply with ONE JSON object only, no markdown fences, no other text."

    const val TAGS_SYSTEM =
        "You label recordings with tags. Reply with ONE JSON array only, no markdown fences, no other text."

    const val SUGGEST_SYSTEM =
        "You propose short tags for recordings. Reply with ONE JSON array of strings only, no markdown fences, no other text."

    const val MAX_TAGS = 5
    const val MAX_SUGGESTIONS = 6
    const val MAX_SUGGESTION_CHARS = 30

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val TRIMMED_FROM_NAMES = "\"'`“”„‘’«»״[]".toSet()
    private val NAME_PREFIX = Regex("^(\\d+[.)]|[-*•])\\s*")

    fun prompt(source: String, fromSummary: Boolean, tags: List<Tag>): String {
        val basis = if (fromSummary) "summary" else "transcript"
        return "Write a very short descriptive title (at most 8 words, no quotes, no trailing period, no markdown, " +
            "same language as the text) for this recording based on its $basis, and choose its tags.\n\n" +
            "Available tags:\n" + formatTags(tags) + "\n\n" +
            "Reply ONLY with JSON: {\"subtitle\": \"<very short title, at most 8 words, same language as the text, " +
            "no quotes, no trailing period>\", \"tags\": [\"<tag name>\", ...]}. " +
            "\"tags\" may only contain names copied exactly from the list above; choose all that clearly apply, " +
            "at most $MAX_TAGS, or an empty array if none apply.\n\n" +
            "Recording $basis:\n\n" + source.take(SubtitleText.SOURCE_CHARS)
    }

    fun tagsPrompt(source: String, fromSummary: Boolean, tags: List<Tag>): String {
        val basis = if (fromSummary) "summary" else "transcript"
        return "Choose which of the available tags clearly apply to this recording based on its $basis.\n\n" +
            "Available tags:\n" + formatTags(tags) + "\n\n" +
            "Reply ONLY with a JSON array of tag names, e.g. [\"<tag name>\", ...]. " +
            "Names must be copied exactly from the list above; at most $MAX_TAGS, or [] if none clearly apply.\n\n" +
            "Recording $basis:\n\n" + source.take(SubtitleText.SOURCE_CHARS)
    }

    /**
     * Null when the reply has no readable JSON array. Names are matched to [available] ignoring case and whitespace;
     * unknown and repeated names are dropped.
     */
    fun parseTags(raw: String, available: List<Tag>): List<Tag>? {
        val names = decodeList(raw) ?: return null
        val byName = available.associateBy { normalizeName(it.name) }
        return names.asSequence()
            .mapNotNull { byName[normalizeName(it)] }
            .distinctBy { it.id }
            .take(MAX_TAGS)
            .toList()
    }

    fun suggestPrompt(source: String, fromSummary: Boolean, existing: List<Tag>): String {
        val basis = if (fromSummary) "summary" else "transcript"
        val existingNames = if (existing.isEmpty()) "(none yet)" else existing.joinToString(", ") { it.name }
        return "Propose up to $MAX_SUGGESTIONS NEW short tags (1-2 words each, same language as the text) that would fit " +
            "this recording based on its $basis.\n\n" +
            "Existing tags: $existingNames\n\n" +
            "Do not repeat existing tags or merely rephrase them.\n" +
            "Reply ONLY with a JSON array of strings, e.g. [\"<tag>\", ...], or [] if none fit.\n\n" +
            "Recording $basis:\n\n" + source.take(SubtitleText.SOURCE_CHARS)
    }

    /**
     * Tag names from a JSON array, or from the lines and commas of the reply when no array can be read.
     * Blank, too long, existing (ignoring case) and repeated names are dropped; at most [MAX_SUGGESTIONS].
     */
    fun parseSuggestions(raw: String, existing: List<Tag>): List<String> {
        val candidates = decodeList(raw)
            ?: raw.lineSequence().flatMap { it.split(',').asSequence() }.toList()
        val existingNames = existing.map { normalizeName(it.name) }.toSet()
        return candidates.asSequence()
            .map { cleanSuggestion(it) }
            .filter { it.isNotEmpty() && it.length <= MAX_SUGGESTION_CHARS && normalizeName(it) !in existingNames }
            .distinctBy { normalizeName(it) }
            .take(MAX_SUGGESTIONS)
            .toList()
    }

    private fun formatTags(tags: List<Tag>): String =
        tags.joinToString("\n") { tag ->
            val description = tag.description.trim()
            if (description.isEmpty()) "- ${tag.name}" else "- ${tag.name}: $description"
        }

    private fun decodeList(raw: String): List<String>? {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end < start) return null
        return runCatching { json.decodeFromString<List<String>>(raw.substring(start, end + 1)) }.getOrNull()
    }

    private fun normalizeName(name: String): String = name.filterNot { it.isWhitespace() }.lowercase()

    private fun cleanSuggestion(input: String): String {
        val withoutPrefix = input.trim().replace(NAME_PREFIX, "")
        return withoutPrefix.trim { it.isWhitespace() || it in TRIMMED_FROM_NAMES }
    }

    /**
     * [Result.tags] is null when the reply has no readable JSON object: the whole reply is then used as a plain subtitle
     * and the recording's LLM tags must stay unchanged.
     */
    fun parse(raw: String, available: List<Tag>): Result {
        val meta = decodeMeta(raw) ?: return Result(SubtitleText.clean(raw), null)
        val byName = available.associateBy { it.name.trim().lowercase() }
        val tags = meta.tags.asSequence()
            .mapNotNull { byName[it.trim().lowercase()] }
            .distinctBy { it.id }
            .take(MAX_TAGS)
            .toList()
        return Result(SubtitleText.clean(meta.subtitle.orEmpty()), tags)
    }

    data class Result(val subtitle: String?, val tags: List<Tag>?)

    private fun decodeMeta(raw: String): Meta? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end < start) return null
        return runCatching { json.decodeFromString(Meta.serializer(), raw.substring(start, end + 1)) }.getOrNull()
    }

    @Serializable
    private data class Meta(val subtitle: String? = null, val tags: List<String> = emptyList())
}
