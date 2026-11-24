package com.ishay.summery.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LiveLogicTest {
    @Test
    fun timelineStartsAtZeroAndTracksFedAudio() {
        val t = LiveTimeline()
        t.fed(16_000)
        t.fed(8_000)
        assertEquals(1_500L, t.fedMs)
        assertEquals(0L, t.streamStartMs)
    }

    @Test
    fun streamRestartMovesStreamStartToFedPosition() {
        val t = LiveTimeline()
        t.fed(48_000)
        t.streamRestarted()
        assertEquals(3_000L, t.streamStartMs)
        t.fed(16_000)
        assertEquals(4_000L, t.fedMs)
        assertEquals(3_000L, t.streamStartMs)
    }

    @Test
    fun pauseDoesNotAdvanceTimeline() {
        // pause = restart stream, no audio fed while paused
        val t = LiveTimeline()
        t.fed(16_000)
        t.streamRestarted()
        t.fed(16_000)
        assertEquals(2_000L, t.fedMs)
        assertEquals(1_000L, t.streamStartMs)
    }

    @Test
    fun gapAdvancesTimelineAndRestartsStream() {
        val t = LiveTimeline()
        t.fed(16_000)
        t.gap(32_000)
        assertEquals(3_000L, t.fedMs)
        assertEquals(3_000L, t.streamStartMs)
    }

    @Test
    fun queueKeepsOrderAndCopiesSamples() {
        val q = LiveQueue(100_000)
        val buf = floatArrayOf(1f, 2f, 3f, 9f)
        q.offerData(buf, 3)
        buf[0] = 42f
        q.offerControl(LiveKind.PAUSE)
        val a = q.take()
        assertEquals(LiveKind.DATA, a.kind)
        assertEquals(3, a.data!!.size)
        assertEquals(1f, a.data!![0], 0f)
        assertEquals(LiveKind.PAUSE, q.take().kind)
        assertEquals(0, q.pendingSamples())
    }

    @Test
    fun overflowTurnsOldestAudioIntoGapsAndKeepsTimelineLength() {
        val q = LiveQueue(250)
        val chunk = FloatArray(100)
        assertEquals(0, q.offerData(chunk, 100))
        assertEquals(0, q.offerData(chunk, 100))
        q.offerControl(LiveKind.PAUSE)
        val dropped = q.offerData(chunk, 100) // 300 pending > 250 -> oldest chunk becomes a gap
        assertEquals(100, dropped)
        assertEquals(200, q.pendingSamples())

        val first = q.take()
        assertEquals(LiveKind.GAP, first.kind)
        assertNull(first.data)
        assertEquals(100, first.length)
        assertEquals(LiveKind.DATA, q.take().kind)
        assertEquals(LiveKind.PAUSE, q.take().kind)
        val last = q.take()
        assertEquals(LiveKind.DATA, last.kind)
        assertNotNull(last.data)
    }

    @Test
    fun newestChunkIsNeverDropped() {
        val q = LiveQueue(10)
        val dropped = q.offerData(FloatArray(100), 100)
        assertEquals(0, dropped)
        assertEquals(LiveKind.DATA, q.take().kind)
    }

    @Test
    fun abortDiscardsPendingWork() {
        val q = LiveQueue(1000)
        q.offerData(FloatArray(10), 10)
        q.offerControl(LiveKind.FINISH)
        q.abort()
        assertEquals(LiveKind.ABORT, q.take().kind)
        assertEquals(0, q.pendingSamples())
    }
}
