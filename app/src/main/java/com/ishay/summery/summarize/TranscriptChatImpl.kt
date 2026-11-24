package com.ishay.summery.summarize

import com.ishay.summery.domain.ChatMessage
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.SecretStore
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.TranscriptChat
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.domain.UsageRecord
import com.ishay.summery.domain.UsageRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TranscriptChatImpl @Inject constructor(
    private val recordings: RecordingRepository,
    private val transcripts: TranscriptRepository,
    private val settings: SettingsRepository,
    private val usage: UsageRepository,
    private val secrets: SecretStore,
    private val providers: ProviderRegistry,
    private val errors: ErrorMessages,
) : TranscriptChat {

    override suspend fun ask(recordingId: Long, history: List<ChatMessage>, question: String): String {
        try {
            return run(recordingId, history, question)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SummarizeException) {
            throw e
        } catch (e: Throwable) {
            throw SummarizeException(errors.describe(e))
        }
    }

    private suspend fun run(recordingId: Long, history: List<ChatMessage>, question: String): String {
        val recording = recordings.get(recordingId) ?: throw SummarizeException(errors.recordingMissing())
        val segments = transcripts.get(recordingId)?.segments.orEmpty().filter { it.text.isNotBlank() }
        if (segments.isEmpty()) throw SummarizeException(errors.emptyTranscript())

        val current = settings.current()
        val config = current.provider
        val apiKey = secrets.get(config.type).orEmpty()
        if (apiKey.isBlank() && requiresApiKey(config)) throw SummarizeException(errors.noKey(config.type))
        if (config.model.isBlank()) throw SummarizeException(errors.noModel())

        val labelled = current.diarization.labelsInSummary && PromptBuilder.hasSpeakers(segments)
        val lines = PromptBuilder.formatTranscript(segments, if (labelled) transcripts.getSpeakerNames(recordingId) else null)
        val body = selectRelevant(lines, question + " " + history.takeLast(2).joinToString(" ") { it.text })

        val prompt = buildString {
            append("Recording: ").append(recording.title).append("\n\nTranscript:\n").append(body)
            if (history.isNotEmpty()) {
                append("\n\nConversation so far:\n")
                for (m in history.takeLast(MAX_HISTORY)) append(if (m.fromUser) "Q: " else "A: ").append(m.text).append('\n')
            }
            append("\n\nQuestion: ").append(question)
        }
        val result = providers.get(config.type).generate(PromptBuilder.systemPrompt(SYSTEM, labelled), prompt, config, apiKey)
        usage.record(
            UsageRecord(
                recordingId = recordingId,
                provider = config.type,
                model = config.model,
                inputTokens = result.inputTokens,
                outputTokens = result.outputTokens,
                costUsd = null,
                createdAt = System.currentTimeMillis(),
            ),
        )
        return result.text.trim()
    }

    companion object {
        const val MAX_HISTORY = 10
        private const val CONTEXT_TOKENS = 20_000
        private const val PIECE_TOKENS = 1_500

        const val SYSTEM =
            "You answer questions about a transcribed conversation (automatic speech recognition, Hebrew, may contain " +
                "mis-hearings). Use only the transcript; if the answer is not there, say so. Answer in the language of the " +
                "question, concisely, and cite timestamps like [12:34] for the facts you use. Never invent facts."

        /** Whole transcript if it fits; otherwise the best-matching pieces (by shared words with the question), in original order. */
        fun selectRelevant(lines: List<String>, query: String): String {
            val all = lines.joinToString("\n")
            if (TranscriptChunker.estimateTokens(all) <= CONTEXT_TOKENS) return all
            val pieces = TranscriptChunker.split(lines, PIECE_TOKENS)
            val terms = terms(query)
            val scored = pieces.mapIndexed { i, p ->
                val words = terms(p)
                i to terms.count { it in words }
            }.sortedByDescending { it.second }
            val chosen = ArrayList<Int>()
            var tokens = 0
            for ((i, _) in scored) {
                val t = TranscriptChunker.estimateTokens(pieces[i])
                if (tokens + t > CONTEXT_TOKENS) continue
                chosen += i
                tokens += t
            }
            return chosen.sorted().joinToString("\n[...]\n") { pieces[it] }
        }

        private val HEB_PREFIXES = charArrayOf('ה', 'ו', 'ב', 'ל', 'מ', 'ש', 'כ')

        internal fun terms(text: String): Set<String> =
            text.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.length >= 2 }
                .flatMap { w ->
                    if (w[0] in HEB_PREFIXES && w.length > 3) listOf(w, w.substring(1)) else listOf(w)
                }.toSet()
    }
}
