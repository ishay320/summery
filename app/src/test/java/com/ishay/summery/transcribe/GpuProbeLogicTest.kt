package com.ishay.summery.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuProbeLogicTest {
    private class FakeStore : GuardStore {
        val map = HashMap<String, Any>()
        override fun getBoolean(key: String) = map[key] as? Boolean ?: false
        override fun getString(key: String) = map[key] as? String
        override fun getLong(key: String) = map[key] as? Long ?: 0L
        override fun commit(values: Map<String, Any?>) {
            for ((k, v) in values) if (v == null) map.remove(k) else map[k] = v
        }
    }

    private val key = GpuProbeKey.of("/m/a.bin", 100L, 1L, 5L)

    @Test
    fun keyChangesWithEveryComponent() {
        assertNotEquals(key, GpuProbeKey.of("/m/b.bin", 100L, 1L, 5L))
        assertNotEquals(key, GpuProbeKey.of("/m/a.bin", 101L, 1L, 5L))
        assertNotEquals(key, GpuProbeKey.of("/m/a.bin", 100L, 2L, 5L))
        assertNotEquals(key, GpuProbeKey.of("/m/a.bin", 100L, 1L, 6L))
    }

    @Test
    fun emptyCacheMisses() {
        assertNull(GpuProbeCache(FakeStore()).lookup(key))
    }

    @Test
    fun successIsCachedForSameKeyOnly() {
        val cache = GpuProbeCache(FakeStore())
        cache.save(key, ProbeOutcome(ProbeKind.OK, "GPU: Vulkan0"))
        val hit = cache.lookup(key)!!
        assertTrue(hit.ok)
        assertEquals("GPU: Vulkan0", hit.message)
        assertNull(cache.lookup(GpuProbeKey.of("/m/a.bin", 100L, 2L, 5L)))
    }

    @Test
    fun negativeResultsAreCachedWithKindAndMessage() {
        val store = FakeStore()
        GpuProbeCache(store).save(key, ProbeOutcome(ProbeKind.CRASHED))
        val hit = GpuProbeCache(store).lookup(key)!!
        assertEquals(ProbeKind.CRASHED, hit.kind)
        assertNull(hit.message)
        GpuProbeCache(store).save(key, ProbeOutcome(ProbeKind.FAILED, "no device"))
        assertEquals("no device", GpuProbeCache(store).lookup(key)!!.message)
    }

    @Test
    fun clearForgetsEverything() {
        val store = FakeStore()
        val cache = GpuProbeCache(store)
        cache.save(key, ProbeOutcome(ProbeKind.TIMEOUT))
        cache.clear()
        assertNull(cache.lookup(key))
        assertTrue(store.map.isEmpty())
    }
}
