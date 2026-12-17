package com.ishay.summery.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportRulesTest {
    @Test
    fun minDurationBoundaryIsInclusive() {
        val rules = ImportRules(minDurationSec = 10)
        assertEquals(AutoProcess.NONE, rules.decide("a.m4a", 9_999))
        assertEquals(AutoProcess.FULL, rules.decide("a.m4a", 10_000))
    }

    @Test
    fun ignoreBeatsOnly() {
        val rules = ImportRules(onlyCallers = listOf("Mom"), ignoreCallers = listOf("mom"))
        assertEquals(AutoProcess.NONE, rules.decide("Call with MOM.m4a", 60_000))
    }

    @Test
    fun emptyOnlyCallersMeansAll() {
        val rules = ImportRules(onlyCallers = listOf(" ", ""))
        assertEquals(AutoProcess.FULL, rules.decide("anything.m4a", 60_000))
    }

    @Test
    fun nullFileNameDoesNotMatchOnlyCallers() {
        val rules = ImportRules(onlyCallers = listOf("dad"))
        assertEquals(AutoProcess.NONE, rules.decide(null, 60_000))
        assertEquals(AutoProcess.TRANSCRIPT_ONLY, ImportRules(onlyCallers = listOf("dad"), processing = AutoProcess.TRANSCRIPT_ONLY).decide("Dad.m4a", 60_000))
    }

    @Test
    fun nullFileNameStillPassesWithoutOnlyCallers() {
        assertEquals(AutoProcess.FULL, ImportRules().decide(null, 60_000))
    }

    @Test
    fun matchingIsCaseInsensitive() {
        val rules = ImportRules(onlyCallers = listOf("JOHN"))
        assertEquals(AutoProcess.FULL, rules.decide("call_john_2026.mp3", 60_000))
    }

    @Test
    fun internationalNumberMatchesUnsavedCallerFile() {
        val rules = ImportRules(onlyCallers = listOf("+972 50-123-4567"))
        assertEquals(AutoProcess.FULL, rules.decide("Call recording 0501234567_261217_112911.m4a", 60_000))
    }

    @Test
    fun differentNumberDoesNotMatch() {
        val rules = ImportRules(ignoreCallers = listOf("+972 50-123-4568"))
        assertEquals(AutoProcess.FULL, rules.decide("Call recording 0501234567_261217_112911.m4a", 60_000))
        val only = ImportRules(onlyCallers = listOf("+972 50-123-4568"))
        assertEquals(AutoProcess.NONE, only.decide("Call recording 0501234567_261217_112911.m4a", 60_000))
    }

    @Test
    fun nameLineStillMatchesCaseInsensitively() {
        val rules = ImportRules(onlyCallers = listOf("Alice"))
        assertEquals(AutoProcess.FULL, rules.decide("Call recording alice_261217_112911.m4a", 60_000))
    }

    @Test
    fun shortNumericLineIsTreatedAsName() {
        val rules = ImportRules(onlyCallers = listOf("2024"))
        assertEquals(AutoProcess.FULL, rules.decide("Meeting 2024 notes.m4a", 60_000))
        assertEquals(AutoProcess.NONE, rules.decide("Call recording 0501234567_261217_112911.m4a", 60_000))
    }
}
