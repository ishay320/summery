package com.ishay.summery.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class DigestChangesTest {

    private fun source(id: Long, startMs: Long, summaryAt: Long = 1L, included: Boolean = true) =
        DigestSource(id, "t$id", startMs, summaryAt, included)

    private fun request(sinceMs: Long, vararg sources: DigestSource) =
        DigestRequest(DigestKind.PERSON, "k", "t", DigestRange.WEEK, sinceMs, sources.toList(), null)

    @Test
    fun newRecordingInWindowIsAdded() {
        val req = request(100L, source(1, 200L))
        val current = listOf(source(1, 200L), source(2, 300L, summaryAt = 5L))
        assertEquals(DigestChanges(added = 1, changed = 0, removed = 0), digestChanges(req, current))
    }

    @Test
    fun newRecordingBeforeWindowIsIgnored() {
        val req = request(100L, source(1, 200L))
        val current = listOf(source(1, 200L), source(2, 50L))
        assertEquals(DigestChanges(0, 0, 0), digestChanges(req, current))
    }

    @Test
    fun uncheckedSourceIsNotNewWhenItReturns() {
        val req = request(0L, source(1, 200L), source(2, 300L, included = false))
        val current = listOf(source(1, 200L), source(2, 300L))
        assertEquals(DigestChanges(0, 0, 0), digestChanges(req, current))
    }

    @Test
    fun changedSummaryOfCitedRecordingIsCounted() {
        val req = request(0L, source(1, 200L, summaryAt = 10L))
        val current = listOf(source(1, 200L, summaryAt = 20L))
        assertEquals(DigestChanges(0, 1, 0), digestChanges(req, current))
    }

    @Test
    fun missingCitedRecordingIsRemoved() {
        val req = request(0L, source(1, 200L), source(2, 300L))
        val current = listOf(source(1, 200L))
        assertEquals(DigestChanges(0, 0, 1), digestChanges(req, current))
    }

    @Test
    fun missingUncheckedRecordingIsNotRemoved() {
        val req = request(0L, source(1, 200L), source(2, 300L, included = false))
        val current = listOf(source(1, 200L))
        assertEquals(DigestChanges(0, 0, 0), digestChanges(req, current))
    }
}
