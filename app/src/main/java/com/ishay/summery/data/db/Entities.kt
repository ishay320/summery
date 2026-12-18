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

data class UsageTotalsRow(
    val calls: Int,
    val inputTokens: Long,
    val outputTokens: Long,
    val costUsd: Double,
    val unpricedCalls: Int,
)
