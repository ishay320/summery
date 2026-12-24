package com.ishay.summery.summarize

import com.ishay.summery.domain.GroupRepository
import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.RecordingRepository
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.SecretStore
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.StageStatus
import com.ishay.summery.domain.Summarizer
import com.ishay.summery.domain.Summary
import com.ishay.summery.domain.SummaryNoteRepository
import com.ishay.summery.domain.SummaryRepository
import com.ishay.summery.domain.TagRepository
import com.ishay.summery.domain.TranscriptRepository
import com.ishay.summery.domain.UsageRecord
import com.ishay.summery.domain.UsageRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

@Singleton
class SummarizerImpl @Inject constructor(
    private val recordings: RecordingRepository,
    private val groups: GroupRepository,
    private val transcripts: TranscriptRepository,
    private val summaries: SummaryRepository,
    private val noteRepository: SummaryNoteRepository,
    private val settings: SettingsRepository,
    private val usage: UsageRepository,
    private val secrets: SecretStore,
    private val providers: ProviderRegistry,
    private val promptBuilder: PromptBuilder,
    private val errors: ErrorMessages,
    private val progress: SummaryProgressImpl,
    private val tagRepository: TagRepository,
) : Summarizer {

    override suspend fun summarize(recordingId: Long, presetId: String?) {
        try {
            recordings.setSummaryStatus(recordingId, StageStatus.RUNNING)
            progress.start(recordingId)
            val usedPresetId = withContext(LlmLog { progress.log(recordingId, it) }) { run(recordingId, presetId) }
            progress.log(recordingId, "Done")
            recordings.get(recordingId)?.let { recordings.update(it.copy(presetId = usedPresetId)) }
            recordings.setSummaryStatus(recordingId, StageStatus.DONE)
        } catch (e: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable) { recordings.setSummaryStatus(recordingId, StageStatus.QUEUED) }
            throw e
        } catch (e: Throwable) {
            progress.log(recordingId, "Failed: ${errors.describe(e)}")
            withContext(NonCancellable) {
                recordings.setSummaryStatus(recordingId, StageStatus.FAILED, errors.describe(e))
            }
            throw e
        }
        autoSubtitle(recordingId)
    }

    override suspend fun generateSubtitle(recordingId: Long) {
        logged(recordingId) { makeSubtitle(recordingId) }
    }

    override suspend fun generateTags(recordingId: Long) {
        logged(recordingId) { makeTags(recordingId) }
    }

    override suspend fun suggestTags(recordingId: Long): List<String> =
        logged(recordingId) { makeSuggestions(recordingId) }

    /** Runs [block] with LLM progress logged for [recordingId]; wraps failures in [SummarizeException] (cancellation passes). */
    private suspend fun <T> logged(recordingId: Long, block: suspend () -> T): T {
        try {
            return withContext(LlmLog { progress.log(recordingId, it) }) { block() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SummarizeException) {
            throw e
        } catch (e: Throwable) {
            throw SummarizeException(errors.describe(e), e)
        }
    }

    /** Best effort after a saved summary: never throws (except cancellation) and never touches the summary status. */
    private suspend fun autoSubtitle(recordingId: Long) {
        try {
            if (!settings.current().autoSubtitle) return
            withContext(LlmLog { progress.log(recordingId, it) }) { makeSubtitle(recordingId) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            progress.log(recordingId, "Subtitle skipped: ${errors.describe(e)}")
        }
    }

    /**
     * One LLM call from the summary (else the transcript start); stores and returns the subtitle.
     * With tags defined, the same call also picks the recording's LLM tags.
     */
    private suspend fun makeSubtitle(recordingId: Long): String {
        val input = loadInput(recordingId)
        progress.log(recordingId, "Generating subtitle…")
        val available = tagRepository.listTags()
        val generated = if (available.isEmpty()) {
            val call = LlmCaller(recordingId, input.config, input.apiKey, providers.get(input.config.type), SubtitleText.SYSTEM)
            SubtitleText.clean(call.generate(SubtitleText.prompt(input.source, fromSummary = input.fromSummary)))
        } else {
            val call = LlmCaller(recordingId, input.config, input.apiKey, providers.get(input.config.type), RecordingMetaText.SYSTEM)
            val result = RecordingMetaText.parse(
                call.generate(RecordingMetaText.prompt(input.source, fromSummary = input.fromSummary, tags = available)),
                available,
            )
            result.tags?.let { tags ->
                tagRepository.setLlmTags(recordingId, tags.map { it.id }.toSet())
                val names = if (tags.isEmpty()) "none" else tags.joinToString { it.name }
                progress.log(recordingId, "Tags: $names")
            }
            result.subtitle
        }
        val subtitle = generated ?: throw SummarizeException(errors.emptySubtitle())
        recordings.setSubtitle(recordingId, subtitle)
        progress.log(recordingId, "Subtitle: $subtitle")
        return subtitle
    }

    /** Tags-only call: the model picks which existing tags apply. Does nothing when no tags exist. */
    private suspend fun makeTags(recordingId: Long) {
        val input = loadInput(recordingId)
        val available = tagRepository.listTags()
        if (available.isEmpty()) return
        progress.log(recordingId, "Choosing tags…")
        val call = LlmCaller(recordingId, input.config, input.apiKey, providers.get(input.config.type), RecordingMetaText.TAGS_SYSTEM)
        val tags = RecordingMetaText.parseTags(
            call.generate(RecordingMetaText.tagsPrompt(input.source, fromSummary = input.fromSummary, tags = available)),
            available,
        ) ?: throw SummarizeException(errors.noTags())
        tagRepository.setLlmTags(recordingId, tags.map { it.id }.toSet())
        val names = if (tags.isEmpty()) "none" else tags.joinToString { it.name }
        progress.log(recordingId, "Tags: $names")
    }

    /** Asks for up to 6 new tag names for the recording; stores nothing. */
    private suspend fun makeSuggestions(recordingId: Long): List<String> {
        val input = loadInput(recordingId)
        progress.log(recordingId, "Suggesting tags…")
        val existing = tagRepository.listTags()
        val call = LlmCaller(recordingId, input.config, input.apiKey, providers.get(input.config.type), RecordingMetaText.SUGGEST_SYSTEM)
        return RecordingMetaText.parseSuggestions(
            call.generate(RecordingMetaText.suggestPrompt(input.source, fromSummary = input.fromSummary, existing = existing)),
            existing,
        )
    }

    /** Checks the recording, provider setup and source text (summary, else transcript) shared by the LLM calls on a recording. */
    private suspend fun loadInput(recordingId: Long): LlmInput {
        recordings.get(recordingId) ?: throw SummarizeException(errors.recordingMissing())
        val current = settings.current()
        val config = current.provider
        val apiKey = secrets.get(config.type).orEmpty()
        if (apiKey.isBlank() && requiresApiKey(config)) throw SummarizeException(errors.noKey(config.type))
        if (config.model.isBlank()) throw SummarizeException(errors.noModel())

        val summary = summaries.get(recordingId)?.markdown?.takeIf { it.isNotBlank() }
        val source = summary ?: transcripts.get(recordingId)?.segments.orEmpty()
            .filter { it.text.isNotBlank() }
            .joinToString("\n") { it.text.trim() }
            .takeIf { it.isNotBlank() }
            ?: throw SummarizeException(errors.emptyTranscript())
        return LlmInput(config, apiKey, source, fromSummary = summary != null)
    }

    private class LlmInput(val config: ProviderConfig, val apiKey: String, val source: String, val fromSummary: Boolean)

    /** Returns the id of the preset that was actually used. */
    private suspend fun run(recordingId: Long, presetId: String?): String {
        val recording = recordings.get(recordingId) ?: throw SummarizeException(errors.recordingMissing())
        val segments = transcripts.get(recordingId)?.segments.orEmpty().filter { it.text.isNotBlank() }
        if (segments.isEmpty()) throw SummarizeException(errors.emptyTranscript())

        val current = settings.current()
        val config = current.provider
        val apiKey = secrets.get(config.type).orEmpty()
        if (apiKey.isBlank() && requiresApiKey(config)) throw SummarizeException(errors.noKey(config.type))
        if (config.model.isBlank()) throw SummarizeException(errors.noModel())

        val wanted = presetId ?: recording.presetId ?: current.defaultPresetId
        val preset = promptBuilder.resolvePreset(wanted) ?: throw SummarizeException(errors.presetMissing(wanted))

        val provider = providers.get(config.type)
        val isGroup = recording.source == RecordingSource.GROUP
        val labelled = current.diarization.labelsInSummary && PromptBuilder.hasSpeakers(segments)
        val base = if (isGroup) "$SYSTEM_PROMPT ${PromptBuilder.GROUP_HINT}" else SYSTEM_PROMPT
        val call = LlmCaller(recordingId, config, apiKey, provider, PromptBuilder.systemPrompt(base, labelled))
        val names = if (labelled) transcripts.getSpeakerNames(recordingId) else null
        val lines = if (isGroup) {
            PromptBuilder.formatGroupParts(groups.parts(recordingId), segments, names)
        } else {
            PromptBuilder.formatTranscript(segments, names)
        }
        val notes = noteRepository.list(recordingId).map { it.text }
        val promptContext = PromptContext(
            recording.title, recording.createdAt, recording.durationMs, current.language, recording.sourceName, notes,
        )

        val transcriptText = lines.joinToString("\n")
        progress.log(
            recordingId,
            "Preparing: ${segments.size} segments, ~${TranscriptChunker.estimateTokens(transcriptText)} tokens, " +
                "preset '${preset.name}', model ${config.model}",
        )
        val body = if (TranscriptChunker.estimateTokens(transcriptText) <= TranscriptChunker.SINGLE_CALL_MAX_TOKENS) {
            transcriptText
        } else {
            LONG_NOTES_HEADER + mapSteps(call, lines)
        }
        val answer = call.generate(promptBuilder.build(preset, promptContext, body))

        summaries.save(
            Summary(
                recordingId = recordingId,
                markdown = answer.trim(),
                provider = config.type,
                model = config.model,
                presetId = preset.id,
                createdAt = System.currentTimeMillis(),
            ),
            notesCount = notes.size,
        )
        return preset.id
    }

    /** Map step: chunk notes, repeated if the notes themselves are still too long for one call. */
    private suspend fun mapSteps(call: LlmCaller, lines: List<String>): String {
        var source = lines
        var joined: String
        var round = 0
        do {
            val chunks = TranscriptChunker.split(source)
            currentCoroutineContext()[LlmLog]?.log("Long transcript: summarizing ${chunks.size} parts first")
            val notes = chunks.mapIndexed { i, chunk ->
                currentCoroutineContext()[LlmLog]?.log("Part ${i + 1} of ${chunks.size}")
                val part = "${MAP_PROMPT}\n\nPart ${i + 1} of ${chunks.size}:\n\n$chunk"
                "### Part ${i + 1}\n${call.generate(part).trim()}"
            }
            joined = notes.joinToString("\n\n")
            source = joined.lines()
            round++
        } while (TranscriptChunker.estimateTokens(joined) > TranscriptChunker.SINGLE_CALL_MAX_TOKENS && round < MAX_MAP_ROUNDS)
        return joined
    }

    /** One provider call; records usage immediately so failed later steps still show the spend. */
    private inner class LlmCaller(
        private val recordingId: Long,
        private val config: ProviderConfig,
        private val apiKey: String,
        private val provider: LlmProvider,
        private val system: String,
    ) {
        suspend fun generate(user: String): String {
            val result = provider.generate(system, user, config, apiKey)
            currentCoroutineContext()[LlmLog]?.log("Got answer: ${result.inputTokens} in / ${result.outputTokens} out tokens")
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
            return result.text
        }
    }

    companion object {
        const val SYSTEM_PROMPT =
            "You are a careful assistant that writes accurate summaries of transcribed conversations. Never invent facts."

        const val MAP_PROMPT =
            "Summarize this part of a longer conversation faithfully in the same language, keep names, numbers, " +
                "decisions, tasks and who said what. Output concise Markdown notes."

        const val LONG_NOTES_HEADER =
            "(Note: the recording was too long to send whole. What follows are consecutive Markdown notes of " +
                "its parts, in order, instead of the verbatim transcript.)\n\n"

        private const val MAX_MAP_ROUNDS = 3
    }
}
