package com.ishay.summery.data.db

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Rewrites the FTS row of one recording from its title, transcript segments, speaker names and summary.
 * Call inside the caller's transaction after any change to those three.
 */
@Singleton
class SearchIndexer @Inject constructor(
    private val recordings: RecordingDao,
    private val transcripts: TranscriptDao,
    private val summaries: SummaryDao,
    private val tags: TagDao,
) {
    suspend fun reindex(recordingId: Long) {
        val title = recordings.titleOf(recordingId)
        if (title == null) {
            recordings.deleteFts(recordingId)
            return
        }
        recordings.upsertFts(
            RecordingFtsEntity(
                rowId = recordingId,
                // Subtitle and tag names share the title column so their words are searchable.
                title = (listOfNotNull(title, recordings.subtitleOf(recordingId)) + tags.tagNamesOf(recordingId))
                    .joinToString(" "),
                // Speaker names share the transcript column: a person's name finds the recording.
                transcript = (transcripts.segmentTexts(recordingId) + transcripts.speakerNameTexts(recordingId))
                    .joinToString(" "),
                summary = summaries.markdownOf(recordingId).orEmpty(),
            ),
        )
    }

    companion object {
        /** FTS4 MATCH expression: AND of prefix terms; only letters/digits survive, so nothing can break the syntax. */
        fun buildMatch(query: String): String? {
            val terms = query.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            if (terms.isEmpty()) return null
            return terms.joinToString(" ") { "\"$it*\"" }
        }
    }
}
