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
