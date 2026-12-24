package com.ishay.summery.diarize

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ishay.summery.domain.Segment
import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.transcribe.AudioDecoder
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.min

/**
 * The real [LiveSpeakerSession] on the phone, fed at the speed of the recording: 100 ms blocks are paced on the wall
 * clock, and each transcript segment is announced as soon as the audio up to its end has been fed. The recognizer's own
 * lag is not simulated, so the delays are the speaker pipeline's lag only.
 */
@RunWith(AndroidJUnit4::class)
class LiveSessionDeviceTest {
    @Test
    fun twoPeopleWithoutProfiles() = run(Scenario("A", "2-people", Long.MAX_VALUE, expectedK = 2, withProfile = false))

    @Test
    fun twoPeopleWithEnrolledProfile() = run(Scenario("B", "2-people", Long.MAX_VALUE, expectedK = 2, withProfile = true))

    /** Only the first 10 minutes: the full 3-people file would take 37 min of real-time feeding. */
    @Test
    fun threePeopleFirstTenMinutes() = run(Scenario("C", "3-people", 600_000L, expectedK = 2, withProfile = false))

    /** Offline reference for C on the same prefix: embeds the first 10 minutes as the diarizer does and clusters them. */
    @Test
    fun threePeopleFirstTenMinutesOffline() {
        val rec = DeviceTestData.recordings.single { it.name == "3-people" }
        val pcm = DeviceTestData.decodeAll(rec.audio, 600_000L)
        val (starts, ends) = DeviceTestData.segments(rec.name)
        val grid = EmbeddingCache.gridStartsMs(pcm.size)
        val speechGrid = SpeakerClustering.speechFraction(grid, SpeakerClustering.WINDOW_MS, starts, ends)
        val voiced = grid.filterIndexed { i, _ -> speechGrid[i] >= 0.5f }.toLongArray()
        val out = File(DeviceTestData.cacheFile(rec).parentFile, "3-people-600s.emb").apply { delete() }
        val extractor = SpeakerEmbeddingExtractor(
            null,
            SpeakerEmbeddingExtractorConfig(
                model = DeviceTestData.embeddingModel,
                numThreads = DeviceTestData.threads,
                debug = false,
                provider = "cpu",
            ),
        )
        try {
            EmbeddingCache.extract(
                pcm,
                DeviceTestData.embeddingModel,
                EmbeddingCache.fingerprint(starts, ends),
                voiced,
                extractor,
                out,
                { false },
                {},
            )
        } finally {
            extractor.release()
        }
        val cached = checkNotNull(EmbeddingCache.read(out)) { "prefix cache unreadable" }
        val speech = SpeakerClustering.speechFraction(cached.startsMs, SpeakerClustering.WINDOW_MS, starts, ends)
        val r = SpeakerClustering.diarizeWindows(cached.vectors, speech)
        val seconds = SpeakerClustering.speakerSeconds(speech, r.labels, r.k).map { "%.1f".format(it) }
        DeviceTestData.report("offline 3-people first 600s: windows=${cached.startsMs.size} k=${r.k} speakerSeconds=$seconds")
        DeviceTestData.writeResult(
            "live_session_C_offline.json",
            buildJsonObject {
                put("windows", cached.startsMs.size)
                put("k", r.k)
                put("speaker_seconds", seconds.joinToString(","))
            },
        )
    }

    private class Scenario(
        val label: String,
        val recording: String,
        val maxMs: Long,
        val expectedK: Int,
        val withProfile: Boolean,
    )

    private fun run(s: Scenario) {
        val rec = DeviceTestData.recordings.single { it.name == s.recording }
        val profiles = if (s.withProfile) listOf(meProfile) else emptyList()
        val pcm = DeviceTestData.decodeAll(rec.audio, s.maxMs)
        val audioMs = pcm.size * 1000L / AudioDecoder.TARGET_RATE
        val (starts, ends) = DeviceTestData.segments(rec.name)
        // Only segments that end inside the fed audio are announced, in end order.
        val order = starts.indices.filter { ends[it] <= audioMs }.sortedBy { ends[it] }

        val firstLabelMs = ConcurrentHashMap<Long, Double>()
        val latest = ConcurrentHashMap<Long, Int>()
        val labelChanges = AtomicInteger()
        val updateCalls = AtomicInteger()
        val splitEvents = AtomicInteger()
        // Written only on the session's worker thread; read after finish(), which waits for that thread.
        var lastNames: Map<Int, String> = emptyMap()
        val t0 = System.nanoTime()
        fun elapsedMs(): Double = (System.nanoTime() - t0) / 1e6

        val session = LiveSpeakerSession(DeviceTestData.embeddingModel, profiles = profiles) { events ->
            val now = elapsedMs()
            updateCalls.incrementAndGet()
            for (e in events) {
                when (e) {
                    is LiveSpeakerEvent.Labels -> {
                        for (u in e.updates) {
                            firstLabelMs.putIfAbsent(u.segmentStartMs, now)
                            val prev = latest.put(u.segmentStartMs, u.speaker)
                            if (prev != null && prev != u.speaker) labelChanges.incrementAndGet()
                        }
                        lastNames = e.names
                    }
                    is LiveSpeakerEvent.Split -> splitEvents.incrementAndGet()
                }
            }
        }

        val cpu0 = Process.getElapsedCpuTime()
        val block = FloatArray(BLOCK_SAMPLES)
        var fed = 0
        var next = 0
        var maxLatenessMs = 0.0
        while (fed < pcm.size) {
            val len = min(BLOCK_SAMPLES, pcm.size - fed)
            val targetNs = t0 + (fed + len) * 1_000_000_000L / AudioDecoder.TARGET_RATE
            val sleepNs = targetNs - System.nanoTime()
            if (sleepNs > 0) Thread.sleep(sleepNs / 1_000_000, (sleepNs % 1_000_000).toInt())
            maxLatenessMs = maxOf(maxLatenessMs, (System.nanoTime() - targetNs) / 1e6)
            System.arraycopy(pcm, fed, block, 0, len)
            session.feed(block, len)
            fed += len
            val fedMs = fed * 1000L / AudioDecoder.TARGET_RATE
            while (next < order.size && ends[order[next]] <= fedMs) {
                val i = order[next++]
                session.onSegment(Segment(starts[i], ends[i], "seg"))
            }
        }
        val streamMs = elapsedMs()
        val fin = session.finish()
        val wallMs = elapsedMs()
        val cpuMs = Process.getElapsedCpuTime() - cpu0

        val labelled = order.filter { firstLabelMs.containsKey(starts[it]) }
        check(labelled.isNotEmpty()) { "${s.label}: no segment was labelled; failure=${session.failure}" }
        val delays = labelled.map { firstLabelMs.getValue(starts[it]) - ends[it] }.sorted()
        val mean = delays.average()
        val p95 = delays[ceil(0.95 * delays.size).toInt() - 1]
        val max = delays.last()

        // Live cluster ids and final offline ids are separate spaces: map them by duration-weighted co-occurrence.
        val finalBy = fin?.speakerBySegmentStart ?: emptyMap()
        val co = HashMap<Pair<Int, Int>, Double>()
        var both = 0
        for (i in order) {
            val live = latest[starts[i]] ?: continue
            val off = finalBy[starts[i]] ?: continue
            both++
            co.merge(live to off, (ends[i] - starts[i]).toDouble()) { a, b -> a + b }
        }
        val liveToFinal = HashMap<Int, Int>()
        val usedFinal = HashSet<Int>()
        for ((pair, _) in co.entries.sortedByDescending { it.value }) {
            if (pair.first in liveToFinal || pair.second in usedFinal) continue
            liveToFinal[pair.first] = pair.second
            usedFinal.add(pair.second)
        }
        var agree = 0
        for (i in order) {
            val live = latest[starts[i]] ?: continue
            val off = finalBy[starts[i]] ?: continue
            if (liveToFinal[live] == off) agree++
        }
        val names = lastNames
        val finalK = fin?.centroids?.size ?: 0
        val namedCos = names.keys.associateWith { live ->
            val off = liveToFinal[live]
            val profile = profiles.firstOrNull()
            if (off == null || fin == null || profile == null) Double.NaN
            else SpeakerClustering.dot(profile.voices.first(), fin.centroids[off])
        }

        val cpuCores = cpuMs / wallMs
        val cores = Runtime.getRuntime().availableProcessors()
        val agreement = if (both > 0) agree.toDouble() / both else -1.0
        DeviceTestData.report(
            "live ${s.label} ${rec.name}: audio=${"%.1f".format(audioMs / 1000.0)}s fed=${"%.1f".format(fed / 16000.0)}s " +
                "segments=${order.size} labelled=${labelled.size} unlabelled=${order.size - labelled.size} " +
                "delay mean=${"%.0f".format(mean)}ms p95=${"%.0f".format(p95)}ms max=${"%.0f".format(max)}ms " +
                "updates=${updateCalls.get()} splits=${splitEvents.get()} labelChanges=${labelChanges.get()} " +
                "liveK=${latest.values.toSet().size} finalK=$finalK expectedK=${s.expectedK} " +
                "agreement=${if (both > 0) "%.3f".format(agreement) else "n/a"} " +
                "names=$names namedCos=$namedCos " +
                "cpu=${"%.2f".format(cpuCores)} cores (${"%.1f".format(cpuCores / cores * 100)}% of $cores) " +
                "maxLateness=${"%.0f".format(maxLatenessMs)}ms streamMs=${"%.0f".format(streamMs)} wallMs=${"%.0f".format(wallMs)}",
        )
        DeviceTestData.writeResult(
            "live_session_${s.label}.json",
            buildJsonObject {
                put("recording", rec.name)
                put("audio_ms", audioMs)
                put("segments", order.size)
                put("labelled", labelled.size)
                put("unlabelled", order.size - labelled.size)
                put("delay_mean_ms", mean)
                put("delay_p95_ms", p95)
                put("delay_max_ms", max)
                put("updates", updateCalls.get())
                put("label_changes", labelChanges.get())
                put("live_k", latest.values.toSet().size)
                put("final_k", finalK)
                put("expected_k", s.expectedK)
                put("agreement", agreement)
                put("names", buildJsonObject { names.forEach { (k, v) -> put(k.toString(), v) } })
                put("cpu_cores", cpuCores)
                put("max_lateness_ms", maxLatenessMs)
                put("cpu_ms", cpuMs)
                put("wall_ms", wallMs)
            },
        )

        assertNotNull("${s.label}: finish() returned no labels; failure=${session.failure}", fin)
        assertEquals("${s.label}: final k", s.expectedK, finalK)
        if (s.withProfile) {
            assertEquals("${s.label}: named live speakers $names", 1, names.size)
            assertEquals("${s.label}: names $names", listOf("Me"), names.values.toList())
        }
        assertTrue("${s.label}: p95 delay ${p95}ms above 15000ms", p95 <= 15_000.0)
    }

    private companion object {
        const val BLOCK_SAMPLES = 1600

        class Analysis(val centroids: List<FloatArray>, val seconds: List<Double>)

        /** Offline clustering of a recording's own embedding cache, as in DeviceDiarizationTest. */
        fun analysis(name: String): Analysis {
            val rec = DeviceTestData.recordings.single { it.name == name }
            val cached = DeviceTestData.ensureCache(rec)
            val (starts, ends) = DeviceTestData.segments(rec.name)
            val speech = SpeakerClustering.speechFraction(cached.startsMs, SpeakerClustering.WINDOW_MS, starts, ends)
            val r = SpeakerClustering.diarizeWindows(cached.vectors, speech)
            return Analysis(
                SpeakerClustering.centroids(cached.startsMs, cached.vectors, speech, r.labels, r.k, SpeakerClustering.labelsToTurns(cached.startsMs, r.labels)),
                SpeakerClustering.speakerSeconds(speech, r.labels, r.k),
            )
        }

        /**
         * "Me" is the 2-another speaker that the offline pipeline matches to a 2-people speaker. The profile uses only the
         * 2-another centroid, so the 2-people run recognises a person enrolled from another recording.
         */
        val meProfile: SpeakerProfile by lazy {
            val known = analysis("2-another")
            val live = analysis("2-people")
            val matched = SpeakerMatcher.matchGallery(
                known.centroids.mapIndexed { i, c -> SpeakerProfile(i.toLong(), "k$i", listOf(c)) },
                live.centroids,
                SpeakerRegistry.MATCH_THRESHOLD,
                0f,
            )
            val c = live.centroids.indices.filter { matched[it] >= 0 }.maxByOrNull { live.seconds[it] }
            checkNotNull(c) { "no 2-people speaker matches a 2-another speaker at ${SpeakerRegistry.MATCH_THRESHOLD}" }
            val centroid = known.centroids[matched[c]]
            DeviceTestData.report(
                "profile Me: 2-another cluster ${matched[c]} cos=${"%.3f".format(SpeakerClustering.dot(centroid, live.centroids[c]))} " +
                    "to 2-people cluster $c (${"%.1f".format(live.seconds[c])}s)",
            )
            SpeakerProfile(0L, "Me", listOf(centroid))
        }
    }
}
