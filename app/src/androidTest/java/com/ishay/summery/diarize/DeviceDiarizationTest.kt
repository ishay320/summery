package com.ishay.summery.diarize

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.domain.SpeakerRegistry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full on-device diarization of the lab recordings through [DiarizeEngine] (decode, windowed embedding, embedding cache,
 * clustering), then the cross-recording registry check of SpeakerClusteringTest on the device's own embeddings.
 */
@RunWith(AndroidJUnit4::class)
class DeviceDiarizationTest {
    @Test
    fun speakerCountOnDeviceMatchesRecordings() {
        for (rec in DeviceTestData.recordings) {
            assertEquals(rec.name, rec.numSpeakers, analyses.getValue(rec.name).k)
        }
    }

    @Test
    fun registryLinksOnePersonAcrossRecordingsInEveryOrder() {
        val files = DeviceTestData.recordings.map { it.name }
        var reference: List<Int>? = null
        val orderResults = ArrayList<JsonObject>()
        for (order in permutations(files)) {
            val people = ArrayList<MutableList<Pair<FloatArray, Double>>>()
            val ids = HashMap<String, IntArray>()
            for (name in order) {
                val f = analyses.getValue(name)
                val known = people.mapIndexed { i, p ->
                    SpeakerProfile(i.toLong(), "p$i", listOf(SpeakerMatcher.combine(p.map { it.first }, p.map { it.second })))
                }
                val matched = SpeakerMatcher.matchGallery(known, f.centroids, SpeakerRegistry.MATCH_THRESHOLD, 0f)
                val assigned = IntArray(f.centroids.size)
                for (c in assigned.indices) {
                    if (matched[c] < 0) {
                        people.add(mutableListOf())
                        assigned[c] = people.lastIndex
                    } else {
                        assigned[c] = matched[c]
                    }
                    people[assigned[c]].add(f.centroids[c] to f.seconds[c])
                }
                ids[name] = assigned
            }
            assertEquals("people for $order", 5, people.size)
            for (name in files) {
                val assigned = ids.getValue(name)
                assertEquals("$name distinct people for $order", assigned.toSet().size, assigned.size)
            }
            val spanning = people.indices.filter { p -> files.all { ids.getValue(it).contains(p) } }
            assertEquals("people in all files for $order", 1, spanning.size)
            val partition = canonical(files.flatMap { ids.getValue(it).toList() })
            if (reference == null) reference = partition else assertEquals("partition for $order", reference, partition)

            DeviceTestData.report("registry order=${order.joinToString(",")} people=${people.size} spanning=${spanning.size}")
            orderResults.add(
                buildJsonObject {
                    put("order", order.joinToString(","))
                    put("people", people.size)
                    put("spanning", spanning.size)
                    put("partition", buildJsonArray { partition.forEach { add(JsonPrimitive(it)) } })
                },
            )
        }
        DeviceTestData.writeResult(
            "registry_device.json",
            buildJsonObject {
                put("match_threshold", SpeakerRegistry.MATCH_THRESHOLD.toDouble())
                put("orders", buildJsonArray { orderResults.forEach { add(it) } })
            },
        )
    }

    private companion object {
        class Analysis(val k: Int, val centroids: List<FloatArray>, val seconds: List<Double>)

        /** One full run per recording, shared by the tests (the 3-people file alone is 37 min of audio). */
        val analyses: Map<String, Analysis> by lazy {
            val out = LinkedHashMap<String, Analysis>()
            val rows = ArrayList<JsonObject>()
            for (rec in DeviceTestData.recordings) {
                val e = DeviceTestData.embed(rec)
                val cached = checkNotNull(DeviceTestData.validCache(rec)) { "${rec.name}: embedding cache invalid" }
                val (starts, ends) = DeviceTestData.segments(rec.name)
                val speech = SpeakerClustering.speechFraction(cached.startsMs, SpeakerClustering.WINDOW_MS, starts, ends)
                val r = SpeakerClustering.diarizeWindows(cached.vectors, speech)
                val turns = SpeakerClustering.labelsToTurns(cached.startsMs, r.labels)
                val centroids = SpeakerClustering.centroids(cached.startsMs, cached.vectors, speech, r.labels, r.k, turns)
                val seconds = SpeakerClustering.speakerSeconds(speech, r.labels, r.k)
                out[rec.name] = Analysis(r.k, centroids, seconds)

                val secStr = seconds.joinToString(" ") { "%.1f".format(it) }
                DeviceTestData.report(
                    "diarize ${rec.name}: audio=${"%.1f".format(e.durationMs / 1000.0)}s " +
                        "decode=${"%.1f".format(e.decodeMs / 1000)}s embed=${"%.1f".format(e.embedMs / 1000)}s " +
                        "rtf=${"%.3f".format(e.rtf)} threads=${e.threads} windows=${cached.startsMs.size} " +
                        "k=${r.k} expected=${rec.numSpeakers} speakerSeconds=[$secStr]",
                )
                rows.add(
                    buildJsonObject {
                        put("recording", rec.name)
                        put("audio_ms", e.durationMs)
                        put("threads", e.threads)
                        put("decode_ms", e.decodeMs)
                        put("embed_ms", e.embedMs)
                        put("wall_ms", e.wallMs)
                        put("rtf", e.rtf)
                        put("windows", cached.startsMs.size)
                        put("k", r.k)
                        put("expected_k", rec.numSpeakers)
                        put("speaker_seconds", buildJsonArray { seconds.forEach { add(JsonPrimitive(it)) } })
                    },
                )
            }
            DeviceTestData.writeResult("diarize_device.json", buildJsonObject { put("recordings", buildJsonArray { rows.forEach { add(it) } }) })
            out
        }

        fun permutations(xs: List<String>): List<List<String>> =
            if (xs.size <= 1) listOf(xs) else xs.flatMap { x -> permutations(xs - x).map { listOf(x) + it } }

        fun canonical(ids: List<Int>): List<Int> {
            val seen = HashMap<Int, Int>()
            return ids.map { seen.getOrPut(it) { seen.size } }
        }
    }
}
