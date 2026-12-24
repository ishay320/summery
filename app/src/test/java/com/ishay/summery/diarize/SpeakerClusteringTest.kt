package com.ishay.summery.diarize

import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.domain.SpeakerRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.util.Random

class SpeakerClusteringTest {

    private class Fixture(val hopMs: Int, val startsMs: LongArray, val speechFrac: FloatArray, val emb: Array<FloatArray>)

    private class FileResult(val k: Int, val labels: IntArray, val centroids: List<FloatArray>, val seconds: List<Double>)

    private val files = listOf("2-another", "2-people", "3-people")

    private val expected = Json.parseToJsonElement(readResource("diarize/expected.json").bufferedReader().use { it.readText() }).jsonObject

    private fun readResource(name: String) = javaClass.classLoader!!.getResourceAsStream(name) ?: error("missing test resource $name")

    private fun loadFixture(name: String): Fixture =
        DataInputStream(BufferedInputStream(readResource("diarize/$name.bin"))).use { input ->
            val hop = input.readInt()
            val n = input.readInt()
            val dim = input.readInt()
            val starts = LongArray(n) { input.readLong() }
            val frac = FloatArray(n) { input.readFloat() }
            val emb = Array(n) { FloatArray(dim) { input.readFloat() } }
            Fixture(hop, starts, frac, emb)
        }

    private fun expectedK(name: String): Int =
        expected["files"]!!.jsonObject[name]!!.jsonObject["k"]!!.jsonPrimitive.int

    private fun analyse(fx: Fixture): FileResult {
        val r = SpeakerClustering.diarizeWindows(fx.emb, fx.speechFrac)
        return FileResult(
            r.k,
            r.labels,
            SpeakerClustering.centroids(fx.startsMs, fx.emb, fx.speechFrac, r.labels, r.k, SpeakerClustering.labelsToTurns(fx.startsMs, r.labels, fx.hopMs)),
            SpeakerClustering.speakerSeconds(fx.speechFrac, r.labels, r.k, fx.hopMs),
        )
    }

    private fun canonical(ids: List<Int>): List<Int> {
        val seen = HashMap<Int, Int>()
        return ids.map { seen.getOrPut(it) { seen.size } }
    }

    @Test
    fun storedVoiceLeavesOutStraddlingAndOddWindows() {
        val voice = floatArrayOf(1f, 0f, 0f)
        val odd = floatArrayOf(0f, 1f, 0f)
        val other = floatArrayOf(0f, 0f, 1f)
        // Speaker 0 talks until 7 s: windows 0..10 lie inside, window 11 (5.5-7.5 s) straddles the end.
        val starts = LongArray(12) { it * 500L }
        val emb = Array(12) { if (it == 4) odd else if (it == 11) other else voice }
        val centroids = SpeakerClustering.centroids(
            starts, emb, FloatArray(12) { 1f }, IntArray(12), 2, listOf(SpeakerTurn(0L, 7000L, 0)),
        )
        assertArrayEquals(voice, centroids[0], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), centroids[1], 0f)
    }

    @Test
    fun storedVoiceFallsBackToPartialWindowsWhenNoneLiesInside() {
        val emb = arrayOf(floatArrayOf(0f, 2f))
        val centroids = SpeakerClustering.centroids(
            longArrayOf(0L), emb, floatArrayOf(0.5f), intArrayOf(0), 1, listOf(SpeakerTurn(0L, 1000L, 0)),
        )
        assertArrayEquals(floatArrayOf(0f, 1f), centroids[0], 1e-6f)
    }

    @Test
    fun speakerCountMatchesFixtures() {
        for (name in files) {
            val r = SpeakerClustering.diarizeWindows(loadFixture(name).emb, loadFixture(name).speechFrac)
            assertEquals(name, expectedK(name), r.k)
        }
    }

    @Test
    fun smallestSpeakerHasAtLeastFifteenPercentShare() {
        for (name in files) {
            val seconds = analyse(loadFixture(name)).seconds
            val share = seconds.minOrNull()!! / seconds.sum()
            assertTrue("$name min share $share", share >= 0.15)
        }
    }

    @Test
    fun singleSpeakerSubsetIsOneSpeaker() {
        val fx = loadFixture("2-people")
        val single = expected["single_2-people"]!!.jsonObject
        val idx = single["indices"]!!.jsonArray.map { it.jsonPrimitive.int }
        assertEquals(single["n"]!!.jsonPrimitive.int, idx.size)
        val emb = Array(idx.size) { fx.emb[idx[it]] }
        val frac = FloatArray(idx.size) { fx.speechFrac[idx[it]] }
        val r = SpeakerClustering.diarizeWindows(emb, frac)
        assertEquals(1, r.k)
        assertTrue(r.labels.all { it == 0 })
    }

    @Test
    fun fixedSpeakerCountIsRespected() {
        val twoPeople = loadFixture("2-people")
        assertEquals(2, SpeakerClustering.diarizeWindows(twoPeople.emb, twoPeople.speechFrac, nSpeakers = 2).k)
        val threePeople = loadFixture("3-people")
        assertEquals(3, SpeakerClustering.diarizeWindows(threePeople.emb, threePeople.speechFrac, nSpeakers = 3).k)
    }

    @Test
    fun sameSeedGivesSameLabels() {
        val fx = loadFixture("2-people")
        val a = SpeakerClustering.diarizeWindows(fx.emb, fx.speechFrac, seed = 7L)
        val b = SpeakerClustering.diarizeWindows(fx.emb, fx.speechFrac, seed = 7L)
        assertArrayEquals(a.labels, b.labels)
    }

    @Test
    fun registryLinksOnePersonAcrossRecordingsInEveryOrder() {
        val results = files.associateWith { analyse(loadFixture(it)) }
        val orders = listOf(
            listOf("2-another", "2-people", "3-people"),
            listOf("2-another", "3-people", "2-people"),
            listOf("2-people", "2-another", "3-people"),
            listOf("2-people", "3-people", "2-another"),
            listOf("3-people", "2-another", "2-people"),
            listOf("3-people", "2-people", "2-another"),
        )
        var reference: List<Int>? = null
        for (order in orders) {
            val people = ArrayList<MutableList<Pair<FloatArray, Double>>>()
            val ids = HashMap<String, IntArray>()
            for (name in order) {
                val f = results.getValue(name)
                val known = people.mapIndexed { i, p ->
                    SpeakerProfile(i.toLong(), "p$i", listOf(SpeakerMatcher.combine(p.map { it.first }, p.map { it.second })))
                }
                val matched = SpeakerMatcher.matchGallery(known, f.centroids, SpeakerRegistry.MATCH_THRESHOLD)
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
                assertEquals("$name distinct people", assigned.toSet().size, assigned.size)
            }
            val spanning = people.indices.filter { p -> files.all { ids.getValue(it).contains(p) } }
            assertEquals("people in all files for $order", 1, spanning.size)
            val partition = canonical(files.flatMap { ids.getValue(it).toList() })
            if (reference == null) reference = partition else assertEquals("partition for $order", reference, partition)
        }
    }

    @Test
    fun syntheticClustersAndSpeechGate() {
        val dim = 8
        val rnd = Random(3)
        fun point(center: Int): FloatArray {
            val v = DoubleArray(dim) { 0.05 * rnd.nextGaussian() }
            v[center] += 1.0
            val norm = Math.sqrt(v.sumOf { it * it })
            return FloatArray(dim) { (v[it] / norm).toFloat() }
        }
        val rows = ArrayList<FloatArray>()
        val frac = ArrayList<Float>()
        repeat(40) { rows.add(point(0)); frac.add(1f) }
        repeat(40) { rows.add(point(1)); frac.add(1f) }
        repeat(5) { rows.add(point(4)); frac.add(0.2f) }
        val r = SpeakerClustering.diarizeWindows(rows.toTypedArray(), frac.toFloatArray())
        assertEquals(2, r.k)
        val a = r.labels.copyOfRange(0, 40)
        val b = r.labels.copyOfRange(40, 80)
        assertTrue(a.all { it == a[0] })
        assertTrue(b.all { it == b[0] })
        assertTrue(a[0] != b[0])
        assertTrue(r.labels.copyOfRange(80, 85).all { it == -1 })
    }

    @Test
    fun labelsToTurnsContiguousWindowsMerge() {
        val turns = SpeakerClustering.labelsToTurns(longArrayOf(0, 500, 1000, 1500), intArrayOf(0, 0, 1, 1))
        assertEquals(listOf(SpeakerTurn(0, 1000, 0), SpeakerTurn(1000, 3500, 1)), turns)
    }

    @Test
    fun labelsToTurnsSilenceBreaksTurn() {
        val turns = SpeakerClustering.labelsToTurns(longArrayOf(0, 500, 1000, 1500), intArrayOf(0, -1, 0, 0))
        assertEquals(listOf(SpeakerTurn(0, 500, 0), SpeakerTurn(1000, 3500, 0)), turns)
    }

    @Test
    fun labelsToTurnsSparseWindowsMergeWithinHop() {
        val turns = SpeakerClustering.labelsToTurns(longArrayOf(0, 1000, 4000), intArrayOf(0, 0, 0))
        assertEquals(listOf(SpeakerTurn(0, 1500, 0), SpeakerTurn(4000, 6000, 0)), turns)
    }

    @Test
    fun labelsToTurnsWithTwoSecondHop() {
        val turns = SpeakerClustering.labelsToTurns(longArrayOf(0, 2000, 4000), intArrayOf(0, 1, 1), hopMs = 2000)
        assertEquals(listOf(SpeakerTurn(0, 2000, 0), SpeakerTurn(2000, 6000, 1)), turns)
    }

    @Test
    fun speechFractionOfWindowCoveredBySegments() {
        val frac = SpeakerClustering.speechFraction(
            longArrayOf(0, 1000, 5000),
            SpeakerClustering.WINDOW_MS,
            longArrayOf(500, 2500),
            longArrayOf(1500, 2800),
        )
        assertArrayEquals(floatArrayOf(0.5f, 0.4f, 0f), frac, 1e-6f)
    }

    @Test
    fun speechFractionUnionsUnsortedOverlappingSegments() {
        val frac = SpeakerClustering.speechFraction(
            longArrayOf(0, 1000),
            SpeakerClustering.WINDOW_MS,
            longArrayOf(500, 0),
            longArrayOf(1500, 1000),
        )
        assertArrayEquals(floatArrayOf(0.75f, 0.25f), frac, 1e-6f)
    }
}
