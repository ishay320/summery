package com.ishay.summery.diarize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataOutputStream
import java.io.File

class EmbeddingClustererTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val speakerA = floatArrayOf(1f, 0f, 0f, 0f)
    private val speakerB = floatArrayOf(0f, 1f, 0f, 0f)

    // Close to speakerA (cosine distance about 0.04), so a 0.3 threshold merges the two.
    private val speakerC = floatArrayOf(0.95f, 0.3f, 0f, 0f)

    /** Concatenates blocks of (speaker prototype, window count) into one cache, with small deterministic jitter. */
    private fun timeline(vararg blocks: Pair<FloatArray, Int>): CachedEmbeddings {
        val vectors = ArrayList<FloatArray>()
        for ((proto, count) in blocks) {
            repeat(count) {
                val i = vectors.size
                vectors.add(FloatArray(DIM) { k -> proto[k] + 0.02f * ((i + k) % 3 - 1) })
            }
        }
        return CachedEmbeddings(
            model = MODEL,
            dim = DIM,
            windowMs = 2000,
            hopMs = 500,
            startsMs = LongArray(vectors.size) { it * 500L },
            vectors = vectors.toTypedArray(),
        )
    }

    private fun cacheFile(vectors: List<FloatArray>, model: String = MODEL, magic: Int = MAGIC): File {
        val file = tmp.newFile()
        DataOutputStream(file.outputStream().buffered()).use { o ->
            o.writeInt(magic)
            o.writeInt(1)
            o.writeInt(DIM)
            o.writeInt(2000)
            o.writeInt(500)
            o.writeInt(vectors.size)
            o.writeUTF(model)
            vectors.forEachIndexed { i, v ->
                o.writeLong(i * 500L)
                v.forEach { o.writeFloat(it) }
            }
        }
        return file
    }

    private fun speakers(turns: List<SpeakerTurn>) = turns.map { it.speaker }

    @Test
    fun twoSeparatedClustersGiveTwoSpeakersAtTheSwitch() {
        val c = timeline(speakerA to 10, speakerB to 10)
        val turns = EmbeddingClusterer.turns(c, numClusters = -1, threshold = 0.3f, minDurOnMs = 0, minDurOffMs = 0)
        assertEquals(listOf(SpeakerTurn(0, 5000, 0), SpeakerTurn(5000, 11500, 1)), turns)
    }

    @Test
    fun numClustersTwoGivesTheSameSplit() {
        val c = timeline(speakerA to 10, speakerB to 10)
        val turns = EmbeddingClusterer.turns(c, numClusters = 2, threshold = 0.3f, minDurOnMs = 0, minDurOffMs = 0)
        assertEquals(listOf(SpeakerTurn(0, 5000, 0), SpeakerTurn(5000, 11500, 1)), turns)
    }

    @Test
    fun numClustersForcesTheSpeakerCountEvenWhenThresholdWouldMerge() {
        val c = timeline(speakerA to 10, speakerB to 10, speakerC to 10)
        assertEquals(listOf(0, 1, 2), speakers(EmbeddingClusterer.turns(c, 3, 0.3f, 0, 0)))
        assertEquals(listOf(0, 1, 0), speakers(EmbeddingClusterer.turns(c, 2, 0.3f, 0, 0)))
    }

    @Test
    fun thresholdModeMergesClosePairAndKeepsDistantSpeaker() {
        val c = timeline(speakerA to 10, speakerB to 10, speakerC to 10)
        val turns = EmbeddingClusterer.turns(c, numClusters = -1, threshold = 0.3f, minDurOnMs = 0, minDurOffMs = 0)
        assertEquals(
            listOf(SpeakerTurn(0, 5000, 0), SpeakerTurn(5000, 10000, 1), SpeakerTurn(10000, 16500, 0)),
            turns,
        )
    }

    @Test
    fun shortBlipIsAbsorbedByMinDurOn() {
        val c = timeline(speakerA to 5, speakerB to 1, speakerA to 15)
        assertEquals(
            listOf(SpeakerTurn(0, 12000, 0)),
            EmbeddingClusterer.turns(c, numClusters = 2, threshold = 0.3f, minDurOnMs = 1000, minDurOffMs = 0),
        )
        assertEquals(
            listOf(SpeakerTurn(0, 2500, 0), SpeakerTurn(2500, 3000, 1), SpeakerTurn(3000, 12000, 0)),
            EmbeddingClusterer.turns(c, numClusters = 2, threshold = 0.3f, minDurOnMs = 0, minDurOffMs = 0),
        )
    }

    @Test
    fun shortInterruptionIsFilledByMinDurOff() {
        val c = timeline(speakerA to 10, speakerB to 2, speakerA to 10)
        assertEquals(
            listOf(SpeakerTurn(0, 12500, 0)),
            EmbeddingClusterer.turns(c, numClusters = 2, threshold = 0.3f, minDurOnMs = 0, minDurOffMs = 1500),
        )
        assertEquals(
            listOf(SpeakerTurn(0, 5000, 0), SpeakerTurn(5000, 6000, 1), SpeakerTurn(6000, 12500, 0)),
            EmbeddingClusterer.turns(c, numClusters = 2, threshold = 0.3f, minDurOnMs = 0, minDurOffMs = 500),
        )
    }

    @Test
    fun readRoundTripsAWrittenCache() {
        val c = requireNotNull(EmbeddingCache.read(cacheFile(listOf(speakerA, speakerB))))
        assertEquals(listOf(0L, 500L), c.startsMs.toList())
        assertEquals(speakerB.toList(), c.vectors[1].toList())
        assertTrue(EmbeddingCache.isValidFor(c, MODEL))
    }

    @Test
    fun readRejectsTruncatedFile() {
        val file = cacheFile(listOf(speakerA, speakerB))
        val bytes = file.readBytes()
        file.writeBytes(bytes.copyOf(bytes.size - 3))
        assertNull(EmbeddingCache.read(file))
        file.writeBytes(bytes.copyOf(12))
        assertNull(EmbeddingCache.read(file))
    }

    @Test
    fun readRejectsWrongMagic() {
        assertNull(EmbeddingCache.read(cacheFile(listOf(speakerA), magic = 0x12345678)))
    }

    @Test
    fun readReturnsNullForMissingFile() {
        assertNull(EmbeddingCache.read(File(tmp.root, "missing.emb")))
    }

    @Test
    fun isValidForRejectsOtherModelName() {
        val c = requireNotNull(EmbeddingCache.read(cacheFile(listOf(speakerA), model = "model-a")))
        assertTrue(EmbeddingCache.isValidFor(c, "model-a"))
        assertFalse(EmbeddingCache.isValidFor(c, "model-b"))
    }

    private companion object {
        const val DIM = 4
        const val MODEL = "test-model"
        const val MAGIC = 0x53504B45
    }
}
