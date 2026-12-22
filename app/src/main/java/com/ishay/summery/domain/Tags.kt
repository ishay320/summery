package com.ishay.summery.domain

import kotlinx.coroutines.flow.Flow

/**
 * User-editable label for recordings (call, meeting, order...). CONTRACT FILE: owned by the manager.
 * [color] is an ARGB int (e.g. 0xFF1E88E5.toInt()). [description] is sent to the LLM to help it decide when the tag applies.
 */
data class Tag(
    val id: Long = 0,
    val name: String,
    val color: Int,
    val description: String = "",
)

/** Who put a tag on a recording. Decides what automation may overwrite. */
enum class TagSource {
    /** Chosen by the user. Never changed by automation. */
    USER,
    /** Added at import because the file came from a watched folder mapped to the tag. */
    FOLDER,
    /** Chosen by the LLM after summarizing. Replaced on every [TagRepository.setLlmTags]. */
    LLM,
}

/**
 * Impl: data slice. Tables `tags` and `recording_tags`.
 *
 * Rules (the impl MUST follow them):
 * - Tag names are unique ignoring case; names are trimmed; blank names are rejected (IllegalArgumentException).
 * - Deleting a tag removes its assignments. Deleting a recording removes its assignments (FK cascade).
 * - A recording has at most one assignment row per tag. Priority when several sources want the same tag: USER > FOLDER > LLM
 *   (an existing higher-priority row is never downgraded or replaced by a lower one).
 * - [removeTag] on a USER row deletes it. On a FOLDER or LLM row it keeps the row as "suppressed" (hidden from every query and
 *   never re-added by [addFolderTag]/[setLlmTags]); [addUserTag] on a suppressed row turns it into a USER row.
 * - Every change of assignments or of a tag's name reindexes search for the affected recordings: the tag names of a recording are
 *   appended to the FTS `title` column in [SearchIndexer] (like the subtitle), so typing a tag name finds its recordings.
 */
interface TagRepository {
    /** All tags, ordered by name ignoring case. */
    fun observeTags(): Flow<List<Tag>>
    suspend fun listTags(): List<Tag>

    /** Returns the id of the new tag, or the id of the existing tag with the same name (ignoring case, nothing changed). */
    suspend fun create(name: String, color: Int, description: String = ""): Long
    /** Changes name, color and description of [Tag.id]. A name that clashes with another tag throws IllegalArgumentException. */
    suspend fun update(tag: Tag)
    suspend fun delete(tagId: Long)

    /** Visible tags per recording id (suppressed excluded), each list ordered by tag name. Recordings without tags are absent. */
    fun observeAssignments(): Flow<Map<Long, List<Tag>>>
    fun observeForRecording(recordingId: Long): Flow<List<Tag>>
    suspend fun tagsOf(recordingId: Long): List<Tag>

    suspend fun addUserTag(recordingId: Long, tagId: Long)
    suspend fun addUserTagToMany(recordingIds: List<Long>, tagId: Long)
    suspend fun removeTag(recordingId: Long, tagId: Long)
    suspend fun addFolderTag(recordingId: Long, tagId: Long)
    /** Makes [tagIds] the LLM tags of the recording: old LLM rows go, new ones are added unless a row of any source/suppression exists. */
    suspend fun setLlmTags(recordingId: Long, tagIds: Set<Long>)
}
