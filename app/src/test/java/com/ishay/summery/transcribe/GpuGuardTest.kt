package com.ishay.summery.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuGuardTest {
    private class FakeStore : GuardStore {
        val map = HashMap<String, Any>()
        override fun getBoolean(key: String) = map[key] as? Boolean ?: false
        override fun getString(key: String) = map[key] as? String
        override fun getLong(key: String) = map[key] as? Long ?: 0L
        override fun commit(values: Map<String, Any?>) {
            for ((k, v) in values) if (v == null) map.remove(k) else map[k] = v
        }
    }

    private fun guard(store: FakeStore, now: Long = 1000L) = GpuGuard(store, { now }, "crashed")

    @Test
    fun freshGuardIsEnabled() {
        val g = guard(FakeStore())
        assertFalse(g.isDisabled)
        assertNull(g.disabledReason)
    }

    @Test
    fun cleanProbeLeavesGpuEnabled() {
        val store = FakeStore()
        val g = guard(store)
        g.beginProbe()
        assertTrue(store.getBoolean("gpu_probe_pending"))
        g.endProbe()
        assertFalse(store.getBoolean("gpu_probe_pending"))
        assertFalse(guard(store).isDisabled)
    }

    @Test
    fun pendingMarkerAtStartupMeansCrash() {
        val store = FakeStore()
        guard(store).beginProbe()
        val after = guard(store, now = 5000L)
        assertEquals("crashed", after.disabledReason)
        assertEquals(5000L, after.disabledAtMs)
        assertFalse(store.getBoolean("gpu_probe_pending"))
        assertEquals("crashed", guard(store).disabledReason)
    }

    @Test
    fun failureIsPersistedAndClearsMarker() {
        val store = FakeStore()
        val g = guard(store)
        g.beginProbe()
        g.recordFailure("selftest failed")
        assertFalse(store.getBoolean("gpu_probe_pending"))
        assertEquals("selftest failed", guard(store).disabledReason)
        assertEquals(1000L, guard(store).disabledAtMs)
    }

    @Test
    fun resetClearsEverything() {
        val store = FakeStore()
        val g = guard(store)
        g.beginProbe()
        g.recordFailure("x")
        g.reset()
        assertFalse(g.isDisabled)
        assertTrue(store.map.isEmpty())
        assertFalse(guard(store).isDisabled)
    }
}
