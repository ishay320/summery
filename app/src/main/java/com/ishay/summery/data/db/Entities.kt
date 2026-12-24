package com.ishay.summery.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import com.ishay.summery.domain.ProviderType
import com.ishay.summery.domain.RecordingSource
import com.ishay.summery.domain.StageStatus

@Entity(tableName = "recordings", indices = [Index("createdAt")])
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val title: String,
    val subtitle: String?,
    val audioPath: String,
    val source: RecordingSource,
    val durationMs: Long,
    val createdAt: Long,
    val transcriptStatus: StageStatus,
    val transcriptProgress: Float,
    val summaryStatus: StageStatus,
    @ColumnInfo(defaultValue = "'NONE'") val speakersStatus: StageStatus,
    @ColumnInfo(defaultValue = "0") val numSpeakers: Int,
    val presetId: String?,
    val error: String?,
    val sourceName: String?,
)

@Entity(
    tableName = "transcripts",
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TranscriptEntity(
    @PrimaryKey val recordingId: Long,
    val modelId: String,
    val language: String,
)

@Entity(
    tableName = "segments",
    primaryKeys = ["recordingId", "startMs"],
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SegmentEntity(
    val recordingId: Long,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: Int?,
    /** Comma-joined word start offsets (ms) relative to [startMs]; null when unknown or the text was edited. */
    val wordStarts: String? = null,
)

@Entity(
    tableName = "speaker_names",
    primaryKeys = ["recordingId", "speaker"],
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SpeakerNameEntity(
    val recordingId: Long,
    val speaker: Int,
    val name: String,
)

/** A saved person. Only voices the user saves become people; their voices live in [SpeakerVoiceEntity]. */
@Entity(tableName = "speaker_people")
data class SpeakerPersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val name: String,
)

/** One exemplar of a saved person's voice gallery. [centroid] is a unit vector stored as little-endian float32; [seconds] is the speech it summarises. */
@Entity(
    tableName = "speaker_voices",
    foreignKeys = [
        ForeignKey(
            entity = SpeakerPersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["personId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("personId")],
)
data class SpeakerVoiceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val personId: Long,
    val centroid: ByteArray,
    val seconds: Double,
    /** Stretch of audio the voice was saved from, to play it back; no FK, null when read aloud, unknown or merged. */
    val sourceRecordingId: Long? = null,
    val sourceStartMs: Long? = null,
    val sourceEndMs: Long? = null,
)

/** The recording a saved voice sample came from. */
data class VoiceRecordingRow(
    val id: Long,
    val title: String,
    val createdAt: Long,
    val audioPath: String,
    val durationMs: Long,
)

/** A speaker voice of one recording. [personId] is null while the voice is not matched to a saved person. [centroid] is a unit vector stored as little-endian float32. */
@Entity(
    tableName = "speaker_links",
    primaryKeys = ["recordingId", "speaker"],
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = SpeakerPersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["personId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("recordingId"), Index("personId")],
)
data class SpeakerLinkEntity(
    val recordingId: Long,
    val speaker: Int,
    val personId: Long?,
    val centroid: ByteArray,
    val seconds: Double,
)

@Entity(
    tableName = "summaries",
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SummaryEntity(
    @PrimaryKey val recordingId: Long,
    val markdown: String,
    val provider: ProviderType,
    val model: String,
    val presetId: String,
    val createdAt: Long,
)

@Entity(
    tableName = "summary_notes",
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("recordingId")],
)
data class SummaryNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val recordingId: Long,
    val text: String,
    val createdAt: Long,
    val viaVoice: Boolean,
)

@Entity(
    tableName = "summary_versions",
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("recordingId")],
)
data class SummaryVersionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val recordingId: Long,
    val markdown: String,
    val provider: ProviderType,
    val model: String,
    val presetId: String,
    val createdAt: Long,
    val notesCount: Int,
)

/** No FK: spend history survives deleting the recording. */
@Entity(tableName = "usage", indices = [Index("recordingId")])
data class UsageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val recordingId: Long?,
    val provider: ProviderType,
    val model: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val costUsd: Double?,
    val createdAt: Long,
)

/** Standalone FTS table; rowid = recordings.id. Rewritten per recording by [SearchIndexer]. */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "recordings_fts")
data class RecordingFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    val title: String,
    val transcript: String,
    val summary: String,
)

data class SegmentSpeakerRow(
    val startMs: Long,
    val speaker: Int?,
)

data class SpeakerPersonRow(
    val id: Long,
    val name: String,
    val seconds: Double,
    val recordings: Int,
    val voices: Int,
)

/** One recording a saved person is linked to: [seconds] = that person's summed speech in it. */
data class SpeakerAppearanceRow(
    val personId: Long,
    val recordingId: Long,
    val title: String,
    val createdAt: Long,
    val seconds: Double,
)

data class UsageTotalsRow(
    val calls: Int,
    val inputTokens: Long,
    val outputTokens: Long,
    val costUsd: Double,
    val unpricedCalls: Int,
)

@Entity(tableName = "tags")
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val name: String,
    val color: Int,
    @ColumnInfo(defaultValue = "''") val description: String,
)

/** [source] is a [com.ishay.summery.domain.TagSource] name. [suppressed] = the user removed an automatic tag: hidden, never re-added. */
@Entity(
    tableName = "recording_tags",
    primaryKeys = ["recordingId", "tagId"],
    foreignKeys = [
        ForeignKey(entity = RecordingEntity::class, parentColumns = ["id"], childColumns = ["recordingId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tagId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tagId")],
)
data class RecordingTagEntity(
    val recordingId: Long,
    val tagId: Long,
    val source: String,
    @ColumnInfo(defaultValue = "0") val suppressed: Boolean,
)

/** A recording that is a part of a group (see [com.ishay.summery.domain.GroupRepository]). A recording is part of at most one group. */
@Entity(
    tableName = "group_parts",
    primaryKeys = ["groupId", "recordingId"],
    foreignKeys = [
        ForeignKey(entity = RecordingEntity::class, parentColumns = ["id"], childColumns = ["groupId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = RecordingEntity::class, parentColumns = ["id"], childColumns = ["recordingId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["recordingId"], unique = true)],
)
data class GroupPartEntity(
    val groupId: Long,
    val recordingId: Long,
    val position: Int,
)
