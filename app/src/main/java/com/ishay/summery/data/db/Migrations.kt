package com.ishay.summery.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v1 -> v2: speaker identification (diarization). */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `segments` ADD COLUMN `speaker` INTEGER")
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `speakersStatus` TEXT NOT NULL DEFAULT 'NONE'")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `speaker_names` (" +
                "`recordingId` INTEGER NOT NULL, `speaker` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                "PRIMARY KEY(`recordingId`, `speaker`), " +
                "FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
    }
}

/** v2 -> v3: LLM-generated subtitle. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `subtitle` TEXT")
    }
}

/** v3 -> v4: per-recording speaker count (moved out of the global diarization settings). */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `numSpeakers` INTEGER NOT NULL DEFAULT 0")
    }
}

/** v4 -> v5: tasks created by voice or quick text. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tasks` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `notes` TEXT, " +
                "`status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "`completedAt` INTEGER, `dueAt` INTEGER, `externalId` TEXT)",
        )
    }
}

/** v5 -> v6: subtasks (checklist) and the recording a task was created from. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `sourceRecordingId` INTEGER")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `subtasks` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `taskId` INTEGER NOT NULL, " +
                "`title` TEXT NOT NULL, `done` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
                "FOREIGN KEY(`taskId`) REFERENCES `tasks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_subtasks_taskId` ON `subtasks` (`taskId`)")
    }
}
