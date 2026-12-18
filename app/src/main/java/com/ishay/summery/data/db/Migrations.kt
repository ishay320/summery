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

/** v6 -> v7: task sources (Google Tasks mirror) with per-row sync state and remote timestamps. */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'local'")
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `syncState` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `remoteUpdatedAt` INTEGER")
        db.execSQL("ALTER TABLE `subtasks` ADD COLUMN `externalId` TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_source` ON `tasks` (`source`)")
    }
}

/**
 * v7 -> v8: a task belongs to one of the remote lists its source mirrors. Rows of a remote source cannot be assigned a list
 * (the old single list id lived only in settings), so they become plain local tasks; reconnecting re-pulls them.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `listId` TEXT")
        db.execSQL("DELETE FROM `subtasks` WHERE `taskId` IN (SELECT `id` FROM `tasks` WHERE `source` <> 'local' AND `syncState` = 2)")
        db.execSQL("DELETE FROM `tasks` WHERE `source` <> 'local' AND `syncState` = 2")
        db.execSQL("UPDATE `subtasks` SET `externalId` = NULL")
        db.execSQL(
            "UPDATE `tasks` SET `source` = 'local', `externalId` = NULL, `remoteUpdatedAt` = NULL, `syncState` = 0 WHERE `source` <> 'local'",
        )
    }
}

/** v8 -> v9: original file name of imported recordings, given to the LLM as context. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `sourceName` TEXT")
    }
}

/** v9 -> v10: summary notes (user remarks that steer the summary) and the summary version history. */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `summary_notes` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `recordingId` INTEGER NOT NULL, " +
                "`text` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `viaVoice` INTEGER NOT NULL, " +
                "FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_summary_notes_recordingId` ON `summary_notes` (`recordingId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `summary_versions` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `recordingId` INTEGER NOT NULL, " +
                "`markdown` TEXT NOT NULL, `provider` TEXT NOT NULL, `model` TEXT NOT NULL, `presetId` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `notesCount` INTEGER NOT NULL, " +
                "FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_summary_versions_recordingId` ON `summary_versions` (`recordingId`)")
    }
}
