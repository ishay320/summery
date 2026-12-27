package com.ishay.summery.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ishay.summery.diarize.Gallery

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

/** v10 -> v11: people across recordings and the link of each recording's speaker to its person. */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `speaker_people` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `speaker_links` (" +
                "`recordingId` INTEGER NOT NULL, `speaker` INTEGER NOT NULL, `personId` INTEGER NOT NULL, " +
                "`centroid` BLOB NOT NULL, `seconds` REAL NOT NULL, " +
                "PRIMARY KEY(`recordingId`, `speaker`), " +
                "FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                "FOREIGN KEY(`personId`) REFERENCES `speaker_people`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_links_recordingId` ON `speaker_links` (`recordingId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_links_personId` ON `speaker_links` (`personId`)")
    }
}

/** v11 -> v12: enrolled voice sample of a person (centroid and total seconds registered by the user). */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `speaker_people` ADD COLUMN `enrolledCentroid` BLOB")
        db.execSQL("ALTER TABLE `speaker_people` ADD COLUMN `enrolledSeconds` REAL NOT NULL DEFAULT 0")
    }
}

/**
 * v12 -> v13: only voices the user saved are people. Each named person gets a voice gallery (enrolled sample, then every
 * linked voice, folded to [com.ishay.summery.domain.SpeakerRegistry.MAX_VOICES]). Unnamed people are dropped; their voices
 * stay as unmatched links. Child tables are rebuilt before their parent so no cascade can wipe copied rows.
 */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val galleries = galleriesOf(db)
        db.execSQL("ALTER TABLE `speaker_links` RENAME TO `speaker_links_old`")
        db.execSQL("ALTER TABLE `speaker_people` RENAME TO `speaker_people_old`")
        db.execSQL("CREATE TABLE `speaker_people` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)")
        db.execSQL("INSERT INTO `speaker_people` (`id`, `name`) SELECT `id`, `name` FROM `speaker_people_old` WHERE `name` IS NOT NULL")
        db.execSQL(
            "CREATE TABLE `speaker_links` (`recordingId` INTEGER NOT NULL, `speaker` INTEGER NOT NULL, `personId` INTEGER, " +
                "`centroid` BLOB NOT NULL, `seconds` REAL NOT NULL, " +
                "PRIMARY KEY(`recordingId`, `speaker`), " +
                "FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                "FOREIGN KEY(`personId`) REFERENCES `speaker_people`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL)",
        )
        db.execSQL(
            "INSERT INTO `speaker_links` (`recordingId`, `speaker`, `personId`, `centroid`, `seconds`) " +
                "SELECT l.`recordingId`, l.`speaker`, p.`id`, l.`centroid`, l.`seconds` " +
                "FROM `speaker_links_old` l LEFT JOIN `speaker_people` p ON p.`id` = l.`personId`",
        )
        db.execSQL("DROP TABLE `speaker_links_old`")
        db.execSQL("DROP TABLE `speaker_people_old`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_links_recordingId` ON `speaker_links` (`recordingId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_links_personId` ON `speaker_links` (`personId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `speaker_voices` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`personId` INTEGER NOT NULL, `centroid` BLOB NOT NULL, `seconds` REAL NOT NULL, " +
                "FOREIGN KEY(`personId`) REFERENCES `speaker_people`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_speaker_voices_personId` ON `speaker_voices` (`personId`)")
        for ((personId, voices) in galleries) {
            for (voice in voices) {
                db.execSQL(
                    "INSERT INTO `speaker_voices` (`personId`, `centroid`, `seconds`) VALUES (?, ?, ?)",
                    arrayOf(personId, voice.centroid.toBlob(), voice.seconds),
                )
            }
        }
    }
}

/** v13 -> v14: word start offsets of Zipformer segments, so a segment can be cut at a speaker change. */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `segments` ADD COLUMN `wordStarts` TEXT")
    }
}

/** v14 -> v15: user tags and their assignments to recordings. */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tags` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` INTEGER NOT NULL, `description` TEXT NOT NULL DEFAULT '')",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recording_tags` (`recordingId` INTEGER NOT NULL, `tagId` INTEGER NOT NULL, `source` TEXT NOT NULL, `suppressed` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`recordingId`, `tagId`), FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`tagId`) REFERENCES `tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recording_tags_tagId` ON `recording_tags` (`tagId`)")
        listOf(
            Triple(if (isHebrew()) "שיחה" else "Call", 0xFF1E88E5.toInt(), if (isHebrew()) "שיחת טלפון" else "Phone call"),
            Triple(if (isHebrew()) "פגישה" else "Meeting", 0xFF8E24AA.toInt(), if (isHebrew()) "פגישה בין כמה אנשים" else "Meeting between several people"),
            Triple(if (isHebrew()) "הזמנה" else "Order", 0xFFF4511E.toInt(), if (isHebrew()) "הזמנת לקוח, רכישה או משלוח" else "Customer order, purchase or delivery"),
        ).forEach { (name, color, description) ->
            db.execSQL("INSERT INTO `tags` (`name`, `color`, `description`) VALUES (?, ?, ?)", arrayOf<Any>(name, color, description))
        }
    }
}

private fun isHebrew(): Boolean = java.util.Locale.getDefault().language.let { it == "he" || it == "iw" }

/**
 * v15 -> v16: the seeded default tags were English only; rename them (and their search index text) on a Hebrew device.
 */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        if (!isHebrew()) return
        listOf(
            Triple("Call", "שיחה", "שיחת טלפון"),
            Triple("Meeting", "פגישה", "פגישה בין כמה אנשים"),
            Triple("Order", "הזמנה", "הזמנת לקוח, רכישה או משלוח"),
        ).forEach { (oldName, newName, newDescription) ->
            val id = db.query("SELECT `id` FROM `tags` WHERE `name` = ?", arrayOf<Any>(oldName)).use { c ->
                if (c.moveToFirst()) c.getLong(0) else null
            } ?: return@forEach
            val taken = db.query("SELECT COUNT(*) FROM `tags` WHERE LOWER(`name`) = LOWER(?)", arrayOf<Any>(newName)).use { c ->
                c.moveToFirst() && c.getLong(0) > 0
            }
            if (taken) return@forEach
            db.execSQL("UPDATE `tags` SET `name` = ?, `description` = ? WHERE `id` = ?", arrayOf<Any>(newName, newDescription, id))
            db.execSQL(
                "UPDATE `recordings_fts` SET `title` = REPLACE(`title`, ?, ?) WHERE `rowid` IN (SELECT `recordingId` FROM `recording_tags` WHERE `tagId` = ? AND `suppressed` = 0)",
                arrayOf<Any>(oldName, newName, id),
            )
        }
    }
}

/** v16 -> v17: a group is several recordings merged into one item; each recording is part of at most one group. */
val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `group_parts` (`groupId` INTEGER NOT NULL, `recordingId` INTEGER NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`groupId`, `recordingId`), FOREIGN KEY(`groupId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_group_parts_recordingId` ON `group_parts` (`recordingId`)")
    }
}

/** Gallery per named person (v12 data): enrolled sample first, then each linked voice, folded by [Gallery.add]. */
private fun galleriesOf(db: SupportSQLiteDatabase): Map<Long, List<Gallery.Voice>> {
    val galleries = LinkedHashMap<Long, List<Gallery.Voice>>()
    db.query("SELECT `id`, `enrolledCentroid`, `enrolledSeconds` FROM `speaker_people` WHERE `name` IS NOT NULL ORDER BY `id`").use { c ->
        while (c.moveToNext()) {
            val seconds = c.getDouble(2)
            val enrolled = !c.isNull(1) && seconds > 0.0
            galleries[c.getLong(0)] = if (enrolled) Gallery.add(emptyList(), c.getBlob(1).toFloatArray(), seconds) else emptyList()
        }
    }
    db.query("SELECT `personId`, `centroid`, `seconds` FROM `speaker_links` WHERE `personId` IS NOT NULL ORDER BY `recordingId`, `speaker`").use { c ->
        while (c.moveToNext()) {
            val personId = c.getLong(0)
            val gallery = galleries[personId] ?: continue
            galleries[personId] = Gallery.add(gallery, c.getBlob(1).toFloatArray(), c.getDouble(2))
        }
    }
    return galleries
}

/**
 * v17 -> v18: a saved voice sample remembers the audio it came from. Samples still identical to a recording's stored speaker
 * voice get that recording and the speaker's longest segment; merged or read-aloud samples stay without a source.
 */
val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `speaker_voices` ADD COLUMN `sourceRecordingId` INTEGER")
        db.execSQL("ALTER TABLE `speaker_voices` ADD COLUMN `sourceStartMs` INTEGER")
        db.execSQL("ALTER TABLE `speaker_voices` ADD COLUMN `sourceEndMs` INTEGER")
        val longest = "FROM `speaker_links` l INNER JOIN `segments` s ON s.`recordingId` = l.`recordingId` AND s.`speaker` = l.`speaker` " +
            "WHERE l.`centroid` = `speaker_voices`.`centroid` ORDER BY l.`recordingId`, s.`endMs` - s.`startMs` DESC, s.`startMs` LIMIT 1"
        db.execSQL(
            "UPDATE `speaker_voices` SET `sourceRecordingId` = (SELECT l.`recordingId` $longest), " +
                "`sourceStartMs` = (SELECT s.`startMs` $longest), `sourceEndMs` = (SELECT s.`endMs` $longest)",
        )
    }
}

/** v18 -> v19: day and person digests (combined LLM summaries of several recordings), one row per kind and key. */
val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `digests` (" +
                "`kind` TEXT NOT NULL, `groupKey` TEXT NOT NULL, `resultJson` TEXT, `pendingJson` TEXT, `error` TEXT, " +
                "`callsDone` INTEGER NOT NULL, `callsTotal` INTEGER NOT NULL, " +
                "PRIMARY KEY(`kind`, `groupKey`))",
        )
    }
}
