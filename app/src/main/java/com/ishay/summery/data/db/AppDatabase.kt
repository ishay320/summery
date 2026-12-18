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
        SummaryEntity::class,
        SummaryNoteEntity::class,
        SummaryVersionEntity::class,
        UsageEntity::class,
        TaskEntity::class,
        SubtaskEntity::class,
        RecordingFtsEntity::class,
    ],
    version = 10,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun recordingDao(): RecordingDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun summaryDao(): SummaryDao
    abstract fun summaryNoteDao(): SummaryNoteDao
    abstract fun summaryVersionDao(): SummaryVersionDao
    abstract fun usageDao(): UsageDao
    abstract fun taskDao(): TaskDao
}
