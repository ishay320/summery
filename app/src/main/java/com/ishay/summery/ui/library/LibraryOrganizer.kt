package com.ishay.summery.ui.library

import com.ishay.summery.domain.DEFAULT_CALL_NAME_PATTERN
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingSource
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import kotlin.math.abs

/** One recording in the library views. [name] = the caller, else the recording's title. [voices] = saved people heard, owner excluded. */
data class LibraryEntry(
    val recording: Recording,
    val startMs: Long,
    val name: String,
    val voices: List<String>,
    val namedByVoice: Boolean,
    val duplicate: Boolean,
    val isCall: Boolean,
)

/** A person in the 'By person' view. [voiceAlias] = the saved voice name when it differs from the caller [name]. */
data class PersonGroup(val key: String, val name: String, val voiceAlias: String?, val entries: List<LibraryEntry>)

/** [owner] = the saved voice detected as the phone's owner, null when unknown. */
data class OrganizedLibrary(
    val entries: List<LibraryEntry>,
    val people: List<PersonGroup>,
    val unidentified: List<LibraryEntry>,
    val owner: String? = null,
)

/**
 * Library views derived from file names and saved voices. Mirrors the rules of lab/demo_order/build_data.py; display only, nothing
 * stored is changed. Pure: no I/O, no Android.
 */
object LibraryOrganizer {
    private val DEFAULT_CALL = Regex(DEFAULT_CALL_NAME_PATTERN)
    private val DATED = Regex("^הקלטה[ _](\\d{1,2})[ _]ב(\\S+?)[ _](\\d{4})[ _](\\d{2}):?(\\d{2})$")
    private val MONTHS = listOf("ינו׳", "פבר׳", "מרץ", "אפר׳", "מאי", "יוני", "יולי", "אוג׳", "ספט׳", "אוק׳", "נוב׳", "דצמ׳")
    /** Prefixes of the app's default titles (rec_default_title, rec_recovered_title) in both locales. */
    private val DEFAULT_TITLE_PREFIXES = listOf("Recording ", "הקלטה ")
    private val BARE_CALLER = Regex("""\s*\(.*\)$""")
    private val CALL_STAMP = DateTimeFormatter.ofPattern("uuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT)

    private const val ALIAS_MIN_HITS = 2
    private const val ALIAS_SHARE = 0.6
    private const val MINUTE_MS = 60_000L
    private const val DURATION_TOLERANCE_MS = 1_000L

    /** One recording with its parsed caller and start, before grouping. */
    private class Row(val recording: Recording, val caller: String?, val startMs: Long, val custom: Boolean)

    private const val OWNER_MIN_RECORDINGS = 3

    /** The user's call file name [pattern] compiled; null when it is not a valid regex with a caller group. */
    fun callRegex(pattern: String): Regex? =
        runCatching { Regex(pattern) }.getOrNull()?.takeIf { it.toPattern().matcher("").groupCount() >= 1 }

    /**
     * [voices]: recording id -> names of the saved people heard in it, including the phone owner (which is detected here).
     * [callPattern]: see [com.ishay.summery.domain.AppSettings.callNamePattern].
     */
    fun organize(
        library: List<Recording>,
        voices: Map<Long, List<String>>,
        zone: ZoneId,
        callPattern: String = DEFAULT_CALL_NAME_PATTERN,
    ): OrganizedLibrary {
        val owner = owner(library, voices)
        val others = library.associate { r -> r.id to voices[r.id].orEmpty().filter { it != owner }.distinct() }
        val callName = callPattern.takeIf { it.isNotBlank() }?.let(::callRegex) ?: DEFAULT_CALL
        val rows = library.map { parse(it, zone, callName) }
        val heardNames = library.flatMapTo(HashSet()) { voices[it.id].orEmpty() }
        val aliases = aliases(rows, others, heardNames)
        val duplicates = duplicates(rows)

        val sorted = rows.sortedWith(compareByDescending<Row> { it.startMs }.thenByDescending { it.recording.id })
        val entries = ArrayList<LibraryEntry>(sorted.size)
        val people = LinkedHashMap<String, MutableList<LibraryEntry>>()
        val callerOfKey = HashMap<String, String>()
        val unidentified = ArrayList<LibraryEntry>()
        for (row in sorted) {
            val r = row.recording
            val voiceNames = others.getValue(r.id)
            val entry = LibraryEntry(
                recording = r,
                startMs = row.startMs,
                name = if (row.custom) r.title else row.caller ?: r.title,
                voices = voiceNames,
                namedByVoice = row.caller == null && voiceNames.isNotEmpty(),
                duplicate = r.id in duplicates,
                isCall = row.caller != null,
            )
            entries.add(entry)
            val caller = row.caller
            when {
                caller != null -> {
                    val key = aliases[caller] ?: caller
                    people.getOrPut(key) { mutableListOf() }.add(entry)
                    callerOfKey.putIfAbsent(key, caller)
                }
                voiceNames.isEmpty() -> unidentified.add(entry)
                else -> for (name in voiceNames) people.getOrPut(name) { mutableListOf() }.add(entry)
            }
        }
        val groups = people.map { (key, list) ->
            val caller = callerOfKey[key]
            PersonGroup(
                key = key,
                name = caller ?: key,
                voiceAlias = if (caller != null && caller != key) key else null,
                entries = list,
            )
        }.sortedByDescending { it.entries.first().startMs }
        return OrganizedLibrary(entries, groups, unidentified, owner)
    }

    /**
     * The phone owner: the saved voice heard in the most recordings, only when that is at least [OWNER_MIN_RECORDINGS] and more than
     * half of the recordings with any voice. Otherwise a small library would hide the one person the user talks to.
     */
    private fun owner(library: List<Recording>, voices: Map<Long, List<String>>): String? {
        val heard = HashMap<String, Int>()
        for (r in library) for (name in voices[r.id].orEmpty().distinct()) heard.merge(name, 1, Int::plus)
        val top = heard.maxWithOrNull(compareBy<Map.Entry<String, Int>>({ it.value }, { it.key })) ?: return null
        val voiced = library.count { !voices[it.id].isNullOrEmpty() }
        return top.key.takeIf { top.value >= OWNER_MIN_RECORDINGS && top.value * 2 > voiced }
    }

    /** Caller -> saved voice: the same name without a trailing "(..)", else the voice heard in most of that caller's calls. */
    private fun aliases(rows: List<Row>, others: Map<Long, List<String>>, heardNames: Set<String>): Map<String, String> {
        val aliases = HashMap<String, String>()
        for (caller in rows.mapNotNull { it.caller }.distinct()) {
            val bare = caller.replace(BARE_CALLER, "")
            if (bare in heardNames) {
                aliases[caller] = bare
                continue
            }
            val calls = rows.filter { it.caller == caller }.map { others.getValue(it.recording.id) }.filter { it.isNotEmpty() }
            val best = calls.flatten().distinct()
                .map { name -> name to calls.count { name in it } }
                .filter { (_, hits) -> hits >= ALIAS_MIN_HITS && hits >= ALIAS_SHARE * calls.size }
                .maxWithOrNull(compareBy<Pair<String, Int>>({ it.second }, { it.first }))
            if (best != null) aliases[caller] = best.first
        }
        return aliases
    }

    /** Recording ids that have another entry with the same start minute and a duration within 1 s. GROUP recordings are never duplicates. */
    private fun duplicates(rows: List<Row>): Set<Long> {
        val byMinute = rows.groupBy { it.startMs / MINUTE_MS }
        return rows.filter { it.recording.source != RecordingSource.GROUP }
            .filter { row ->
                byMinute.getValue(row.startMs / MINUTE_MS).any { other ->
                    other !== row && abs(other.recording.durationMs - row.recording.durationMs) <= DURATION_TOLERANCE_MS
                }
            }
            .mapTo(HashSet()) { it.recording.id }
    }

    private fun parse(r: Recording, zone: ZoneId, callName: Regex): Row {
        val base = r.sourceName?.substringBeforeLast('.')
        val call = firstMatch(callName, base, r.title)?.takeIf { it.groupValues[1].isNotBlank() }
        val caller: String?
        val startMs: Long
        if (call != null) {
            caller = call.groupValues[1]
            startMs = callStart(call.groupValues.drop(2).joinToString(""), zone) ?: r.createdAt
        } else {
            caller = null
            val dated = if (r.source == RecordingSource.MIC) null else firstMatch(DATED, base, r.title)?.takeIf { it.groupValues[2] in MONTHS }
            startMs = dated?.let { datedStart(it.groupValues, zone) } ?: r.createdAt
        }
        val custom = callName.find(r.title) == null && DATED.find(r.title) == null &&
            r.title != base && DEFAULT_TITLE_PREFIXES.none { r.title.startsWith(it) }
        return Row(r, caller, startMs, custom)
    }

    /** Match on the file name without extension first, then on the title. */
    private fun firstMatch(re: Regex, base: String?, title: String) =
        base?.let { re.find(it) } ?: re.find(title)

    /** [text]'s digits as yyMMddHHmmss or yyyyMMddHHmmss (20xx) in [zone]; null when invalid. */
    private fun callStart(text: String, zone: ZoneId): Long? = runCatching {
        var digits = text.filter { it.isDigit() }
        if (digits.length == 14 && digits.startsWith("20")) digits = digits.substring(2)
        LocalDateTime.parse(digits, CALL_STAMP).atZone(zone).toInstant().toEpochMilli()
    }.getOrNull()

    /** [g] = groupValues of [DATED]: day, Hebrew month, year, hour, minute; null when invalid. */
    private fun datedStart(g: List<String>, zone: ZoneId): Long? = runCatching {
        LocalDateTime.of(g[3].toInt(), MONTHS.indexOf(g[2]) + 1, g[1].toInt(), g[4].toInt(), g[5].toInt())
            .atZone(zone).toInstant().toEpochMilli()
    }.getOrNull()
}
