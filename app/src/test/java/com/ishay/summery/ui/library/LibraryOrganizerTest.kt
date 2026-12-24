package com.ishay.summery.ui.library

import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.RecordingSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class LibraryOrganizerTest {

    private val zone = ZoneId.of("UTC")
    private val created = at(2026, 1, 1, 0, 0)

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    private fun rec(
        id: Long,
        title: String,
        createdAt: Long = created,
        sourceName: String? = null,
        source: RecordingSource = RecordingSource.IMPORT,
        durationMs: Long = 60_000,
    ) = Recording(
        id = id,
        title = title,
        audioPath = "/audio/$id.m4a",
        source = source,
        durationMs = durationMs,
        createdAt = createdAt,
        sourceName = sourceName,
    )

    private fun organize(vararg pairs: Pair<Recording, List<String>>): OrganizedLibrary =
        LibraryOrganizer.organize(pairs.map { it.first }, pairs.associate { it.first.id to it.second }, zone)

    private fun OrganizedLibrary.entry(id: Long): LibraryEntry = entries.first { it.recording.id == id }

    @Test
    fun callTitleGivesCallerAndStartFromItsTimestamp() {
        val lib = organize(rec(1, "הקלטת שיחה Dana_251224_101530") to emptyList())
        val e = lib.entry(1)
        assertTrue(e.isCall)
        assertEquals("Dana", e.name)
        assertEquals(at(2025, 12, 24, 10, 15, 30), e.startMs)
    }

    @Test
    fun datedTitleGivesStartAndInvalidDateFallsBackToCreatedAt() {
        val lib = organize(
            rec(1, "הקלטה 20 בדצמ׳ 2026 1325") to emptyList(),
            rec(2, "הקלטה 31 בפבר׳ 2026 1325") to emptyList(),
        )
        assertEquals(at(2026, 12, 20, 13, 25), lib.entry(1).startMs)
        assertEquals("הקלטה 20 בדצמ׳ 2026 1325", lib.entry(1).name)
        assertEquals(created, lib.entry(2).startMs)
    }

    @Test
    fun renamedTitleIsKeptAsTheName() {
        val lib = organize(rec(1, "Team sync", sourceName = "call.m4a") to emptyList())
        val e = lib.entry(1)
        assertEquals("Team sync", e.name)
        assertFalse(e.isCall)
        assertEquals(listOf(1L), lib.unidentified.map { it.recording.id })
    }

    @Test
    fun aliasLearnedFromVoiceAndOwnerExcluded() {
        val lib = organize(
            rec(1, "Recording 1", createdAt = at(2026, 2, 1, 0, 0)) to listOf("Me"),
            rec(2, "Recording 2", createdAt = at(2026, 2, 2, 0, 0)) to listOf("Me"),
            rec(3, "Recording 3", createdAt = at(2026, 2, 3, 0, 0)) to listOf("Me"),
            rec(4, "Recording 4", createdAt = at(2026, 2, 4, 0, 0)) to listOf("Me", "Yossi"),
            rec(5, "הקלטת שיחה Dana (G2)_251224_101530") to listOf("Me", "Noa"),
            rec(6, "הקלטת שיחה Dana (G2)_251225_101530") to listOf("Me", "Noa"),
            rec(7, "הקלטת שיחה Dana (G2)_251226_101530") to listOf("Me"),
        )
        assertEquals(listOf("Noa"), lib.entry(5).voices)
        assertEquals(listOf("Yossi"), lib.entry(4).voices)
        assertNull(lib.people.find { it.key == "Me" })

        val noa = lib.people.first { it.key == "Noa" }
        assertEquals("Dana (G2)", noa.name)
        assertEquals("Noa", noa.voiceAlias)
        assertEquals(listOf(7L, 6L, 5L), noa.entries.map { it.recording.id })
        assertTrue(noa.entries.all { it.isCall && !it.namedByVoice })
    }

    @Test
    fun nonCallIsFiledUnderItsNonOwnerVoices() {
        val lib = organize(
            rec(1, "Recording 1") to listOf("Me"),
            rec(2, "Recording 2") to listOf("Me"),
            rec(3, "Recording 3") to listOf("Me"),
            rec(4, "Recording 4") to listOf("Me", "Yossi"),
        )
        val yossi = lib.people.first { it.key == "Yossi" }
        assertEquals("Yossi", yossi.name)
        assertNull(yossi.voiceAlias)
        assertEquals(listOf(4L), yossi.entries.map { it.recording.id })
        val e = yossi.entries.single()
        assertTrue(e.namedByVoice)
        assertFalse(e.isCall)
        assertEquals("Recording 4", e.name)
        assertEquals(listOf(1L, 2L, 3L), lib.unidentified.map { it.recording.id }.sorted())
    }

    @Test
    fun customCallPatternGivesCallerAndStartAndInvalidOneFallsBackToDefault() {
        val library = listOf(rec(1, "Call_Dana_20251224101530"), rec(2, "הקלטת שיחה Noa_251224_101530"))
        val custom = LibraryOrganizer.organize(library, emptyMap(), zone, "^Call_(.+?)_(\\d{14})$")
        assertEquals("Dana", custom.entry(1).name)
        assertEquals(at(2025, 12, 24, 10, 15, 30), custom.entry(1).startMs)
        assertFalse(custom.entry(2).isCall)

        val invalid = LibraryOrganizer.organize(library, emptyMap(), zone, "Call_(")
        assertEquals("Noa", invalid.entry(2).name)
    }

    @Test
    fun duplicateIsSameMinuteAndDurationWithinOneSecondButNeverGroup() {
        val minute = at(2026, 3, 1, 10, 0)
        val lib = organize(
            rec(1, "Recording 1", createdAt = minute + 5_000, durationMs = 60_000) to emptyList(),
            rec(2, "Recording 2", createdAt = minute + 40_000, durationMs = 60_800) to emptyList(),
            rec(3, "Recording 3", createdAt = minute + 20_000, durationMs = 60_000, source = RecordingSource.GROUP) to emptyList(),
            rec(4, "Recording 4", createdAt = minute + 50_000, durationMs = 65_000) to emptyList(),
            rec(5, "Recording 5", createdAt = minute + 60_000, durationMs = 60_000) to emptyList(),
        )
        assertTrue(lib.entry(1).duplicate)
        assertTrue(lib.entry(2).duplicate)
        assertFalse(lib.entry(3).duplicate)
        assertFalse(lib.entry(4).duplicate)
        assertFalse(lib.entry(5).duplicate)
    }
}
