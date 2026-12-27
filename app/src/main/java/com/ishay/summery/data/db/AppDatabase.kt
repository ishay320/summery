package com.ishay.summery.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        RecordingEntity::class,
        TranscriptEntity::class,
        SegmentEntity::class,
        SpeakerNameEntity::class,
        SpeakerPersonEntity::class,
        SpeakerLinkEntity::class,
        SpeakerVoiceEntity::class,
        SummaryEntity::class,
        SummaryNoteEntity::class,
        SummaryVersionEntity::class,
        UsageEntity::class,
        TaskEntity::class,
        SubtaskEntity::class,
        RecordingFtsEntity::class,
        TagEntity::class,
        RecordingTagEntity::class,
        GroupPartEntity::class,
        DigestEntity::class,
    ],
    version = 19,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun recordingDao(): RecordingDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun speakerDao(): SpeakerDao
    abstract fun summaryDao(): SummaryDao
    abstract fun summaryNoteDao(): SummaryNoteDao
    abstract fun summaryVersionDao(): SummaryVersionDao
    abstract fun usageDao(): UsageDao
    abstract fun taskDao(): TaskDao
    abstract fun tagDao(): TagDao
    abstract fun groupDao(): GroupDao
    abstract fun digestDao(): DigestDao
}
