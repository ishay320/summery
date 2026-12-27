package com.ishay.summery.summarize

import com.ishay.summery.domain.DigestKind
import com.ishay.summery.domain.DigestRequest
import com.ishay.summery.domain.LlmCompletion
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.defaultDigestTemplate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Combines the stored summaries of a digest's cited recordings into one Markdown digest. */
@Singleton
class DigestGenerator @Inject constructor(
    private val summaries: SummaryRepository,
    private val llm: LlmCompletion,
    private val errors: ErrorMessages,
    private val settings: SettingsRepository,
) {
    /** [onProgress] reports (calls done, calls planned) before the first call and after each one. */
    suspend fun generate(request: DigestRequest, onProgress: suspend (done: Int, total: Int) -> Unit): String {
        val zone = ZoneId.systemDefault()
        // The number is the position in cited, so a missing summary leaves a gap rather than renumbering.
        val blocks = request.cited.mapIndexedNotNull { i, source ->
            val summary = summaries.get(source.recordingId)?.markdown?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            DigestPrompt.block(i + 1, source.title, source.startMs, summary, zone)
        }
        if (blocks.isEmpty()) throw SummarizeException(errors.noDigestSources())

        val joined = blocks.joinToString("\n\n")
        if (TranscriptChunker.estimateTokens(joined) <= TranscriptChunker.SINGLE_CALL_MAX_TOKENS) {
            return finalCall(request, joined, done = 0, onProgress)
        }

        var done = 0
        var source = blocks
        var text: String
        var round = 0
        do {
            val chunks = TranscriptChunker.split(source)
            val total = done + chunks.size + 1
            val notes = chunks.map { chunk ->
                onProgress(done, total)
                val answer = llm.complete(DigestPrompt.SYSTEM, DigestPrompt.map(chunk)).trim()
                done++
                onProgress(done, total)
                answer
            }
            text = notes.joinToString("\n\n")
            source = text.lines()
            round++
        } while (TranscriptChunker.estimateTokens(text) > TranscriptChunker.SINGLE_CALL_MAX_TOKENS && round < MAX_MAP_ROUNDS)
        return finalCall(request, text, done, onProgress)
    }

    private suspend fun finalCall(
        request: DigestRequest,
        body: String,
        done: Int,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): String {
        val total = done + 1
        onProgress(done, total)
        val current = settings.current()
        val template = when (request.kind) {
            DigestKind.DAY -> current.digestDayTemplate
            DigestKind.PERSON -> current.digestPersonTemplate
        }.ifBlank { defaultDigestTemplate(request.kind) }
        val answer = llm.complete(DigestPrompt.SYSTEM, DigestPrompt.final(request, body, template))
        onProgress(total, total)
        return answer
    }

    private companion object {
        const val MAX_MAP_ROUNDS = 3
    }
}
