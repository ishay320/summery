package com.ishay.summery.diarize

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * LiveSpeakerTracker on the device's own window embeddings. Each transcript segment is fed with the cached windows that
 * start inside it on the live hop grid ([LIVE_HOP_MS]), the way the live path embeds them; then the final offline pass.
 * Every recording is run and written out before the counts are asserted.
 */
@RunWith(AndroidJUnit4::class)
class LiveTrackerDeviceTest {
    @Test
    fun liveSpeakerCountsPerRecording() {
        val rows = ArrayList<JsonObject>()
        val problems = ArrayList<String>()
        for (rec in DeviceTestData.recordings) {
            val cached = DeviceTestData.ensureCache(rec)
            val (starts, ends) = DeviceTestData.segments(rec.name)
            val speech = SpeakerClustering.speechFraction(cached.startsMs, SpeakerClustering.WINDOW_MS, starts, ends)
            val tracker = LiveSpeakerTracker(emptyList())
            var updates = 0
            var fedWindows = 0
            var maxOpen = 0
            val t0 = System.nanoTime()
            for (i in starts.indices) {
                val hits = cached.startsMs.indices.filter { j ->
                    cached.startsMs[j] in starts[i] until ends[i] && cached.startsMs[j] % LIVE_HOP_MS == 0L
                }
                updates += tracker.addSegment(
                    starts[i],
                    ends[i],
                    LongArray(hits.size) { cached.startsMs[hits[it]] },
                    Array(hits.size) { cached.vectors[hits[it]] },
                    FloatArray(hits.size) { speech[hits[it]] },
                ).size
                fedWindows += hits.size
                maxOpen = maxOf(maxOpen, tracker.speakerCount)
            }
            val liveMs = (System.nanoTime() - t0) / 1e6
            val liveK = tracker.speakerCount
            val fin = tracker.finish()

            DeviceTestData.report(
                "live ${rec.name}: segments=${starts.size} windows=$fedWindows updates=$updates maxOpen=$maxOpen " +
                    "liveK=$liveK finalK=${fin.centroids.size} expected=${rec.numSpeakers} feedMs=${"%.0f".format(liveMs)}",
            )
            rows.add(
                buildJsonObject {
                    put("recording", rec.name)
                    put("segments", starts.size)
                    put("windows", fedWindows)
                    put("updates", updates)
                    put("max_open", maxOpen)
                    put("live_k", liveK)
                    put("final_k", fin.centroids.size)
                    put("expected_k", rec.numSpeakers)
                    put("feed_ms", liveMs)
                },
            )
            if (maxOpen > 6) problems += "${rec.name}: live open clusters $maxOpen above the cap of 6"
            if (fin.centroids.size != rec.numSpeakers) problems += "${rec.name}: final pass ${fin.centroids.size} != ${rec.numSpeakers}"
            if (liveK != rec.numSpeakers) problems += "${rec.name}: live open clusters $liveK != ${rec.numSpeakers}"
        }
        DeviceTestData.writeResult("live_device.json", buildJsonObject { put("recordings", buildJsonArray { rows.forEach { add(it) } }) })
        assertTrue(problems.joinToString("; ").ifEmpty { "ok" }, problems.isEmpty())
    }
}
