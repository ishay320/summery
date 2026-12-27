package com.ishay.summery.domain

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow

/** A summary across recordings: one calendar day, or one person of the library's "By person" view. */
enum class DigestKind { DAY, PERSON }

/** Time window of a person digest, counted back from the moment it is requested. */
enum class DigestRange(val days: Int?) { WEEK(7), MONTH(30), ALL(null) }

/** [DigestRequest.key] of a day: the ISO local date, e.g. "2026-12-22". */
fun digestDayKey(startMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate().toString()

/**
 * A summarized recording as it was when the digest was requested. [summaryAt] = [Summary.createdAt];
 * [included] = left checked by the user.
 */
data class DigestSource(val recordingId: Long, val title: String, val startMs: Long, val summaryAt: Long, val included: Boolean)

data class DigestRequest(
    val kind: DigestKind,
    /** DAY: [digestDayKey]. PERSON: the library's person group key. */
    val key: String,
    /** Screen title, also given to the LLM: the day label or the person's name. */
    val title: String,
    /** Always ALL for days. */
    val range: DigestRange,
    /** Recordings started before this are outside the window; 0 = no limit. */
    val sinceMs: Long,
    /** Every summarized recording of the group inside the window, oldest first (unchecked ones too, so they don't count as new later). */
    val sources: List<DigestSource>,
    /** The phone owner's saved voice name, null when unknown. */
    val ownerName: String?,
) {
    /** The recordings sent to the LLM; the citation `[n]` in the Markdown is `cited[n - 1]`. */
    val cited: List<DigestSource> get() = sources.filter { it.included }
}

/** A finished generation of [request]. */
data class DigestResult(val request: DigestRequest, val markdown: String, val model: String, val createdAt: Long)

data class Digest(
    val kind: DigestKind,
    val key: String,
    /** The last successful generation; kept while a new one runs or fails. */
    val result: DigestResult?,
    /** Queued, running, or (with [error]) failed generation. */
    val pending: DigestRequest?,
    val error: String?,
    /** LLM calls finished / planned by the pending generation; 0/0 before it starts. */
    val callsDone: Int,
    val callsTotal: Int,
) {
    val running: Boolean get() = pending != null && error == null
}

/** Recordings that differ from the ones a digest was built from. */
data class DigestChanges(val added: Int, val changed: Int, val removed: Int) {
    val any: Boolean get() = added + changed + removed > 0
}

/** [current] = every summarized recording of the group now. */
fun digestChanges(request: DigestRequest, current: List<DigestSource>): DigestChanges {
    val seen = request.sources.mapTo(HashSet()) { it.recordingId }
    val now = current.filter { it.startMs >= request.sinceMs }.associateBy { it.recordingId }
    return DigestChanges(
        added = now.keys.count { it !in seen },
        changed = request.cited.count { then -> now[then.recordingId]?.let { it.summaryAt != then.summaryAt } == true },
        removed = request.cited.count { it.recordingId !in now },
    )
}

/** Estimated input tokens and LLM calls of one generation. */
data class DigestEstimate(val tokens: Int, val calls: Int)

/** Setting "" = this text. It is the user-editable part of the prompt; citation and task-line rules are added by the app. */
fun defaultDigestTemplate(kind: DigestKind): String = when (kind) {
    DigestKind.DAY -> digestTemplate("## סקירה כללית", "## החלטות", "## המשימות שלי", "## שאלות פתוחות")
    DigestKind.PERSON -> digestTemplate(
        "## מי ובאיזה הקשר",
        "## נושאים אחרונים",
        "## מה הבטחתי",
        "## מה הבטיחו לי",
        "## שאלות פתוחות",
        "## לפני השיחה הבאה",
    )
}

private fun digestTemplate(vararg sections: String): String =
    "כתוב את הסיכום בעברית, בפורמט Markdown.\n" +
        "השתמש בכותרות הבאות, בסדר הזה. דלג על כותרת שאין תחתיה תוכן.\n" +
        sections.joinToString("\n")

/** Impl: data slice (Room, table `digests`, one row per kind + key). */
interface DigestRepository {
    fun observe(kind: DigestKind, key: String): Flow<Digest?>
    /** Every stored digest, for the library's section buttons. */
    fun observeAll(): Flow<List<Digest>>
    suspend fun get(kind: DigestKind, key: String): Digest?
    /** Stores [request] as the pending generation: clears error and progress, keeps the result. */
    suspend fun setPending(request: DigestRequest)
    suspend fun setProgress(kind: DigestKind, key: String, callsDone: Int, callsTotal: Int)
    suspend fun setError(kind: DigestKind, key: String, message: String)
    /** Stores [result] and clears the pending generation. Ignored unless result.request is still the pending one (else cancelled or replaced). */
    suspend fun save(result: DigestResult)
    /** Drops the pending generation and its error; removes the row when there is no result. */
    suspend fun clearPending(kind: DigestKind, key: String)
    suspend fun delete(kind: DigestKind, key: String)
}

/** Impl: summarize slice. Background generation (WorkManager): survives leaving the screen, needs network. */
interface DigestScheduler {
    /** Stores [request] as pending and (re)starts its worker. */
    suspend fun generate(request: DigestRequest)
    /** Stops the worker and drops the pending generation. */
    suspend fun cancel(kind: DigestKind, key: String)
    /** [summaryChars] = total length of the summaries to send. */
    fun estimate(summaryChars: Int): DigestEstimate
}
