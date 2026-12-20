package com.ishay.summery.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMapTest {
    private fun unit(vararg x: Float): FloatArray {
        val n = x.sumOf { (it * it).toDouble() }.let { kotlin.math.sqrt(it) }.toFloat()
        return FloatArray(x.size) { x[it] / n }
    }

    @Test
    fun identicalVectorsHaveSimilarityOne() {
        val a = listOf(unit(1f, 0f, 0f))
        assertEquals(1f, VoiceMap.similarity(a, a), 1e-5f)
    }

    @Test
    fun orthogonalVectorsHaveSimilarityZero() {
        assertEquals(0f, VoiceMap.similarity(listOf(unit(1f, 0f)), listOf(unit(0f, 1f))), 1e-5f)
    }

    @Test
    fun similarityIsMaxOverExemplarPairs() {
        val person = listOf(unit(0f, 1f), unit(1f, 0f))
        val other = listOf(unit(1f, 0f))
        assertEquals(1f, VoiceMap.similarity(person, other), 1e-5f)
    }

    @Test
    fun similarityIsSymmetric() {
        val a = listOf(unit(1f, 2f, 0f), unit(0f, 1f, 1f))
        val b = listOf(unit(2f, 1f, 1f))
        assertEquals(VoiceMap.similarity(a, b), VoiceMap.similarity(b, a), 0f)
    }

    @Test
    fun matrixIsSymmetricWithUnitDiagonal() {
        val people = listOf(
            listOf(unit(1f, 0f, 0f)),
            listOf(unit(1f, 1f, 0f)),
            listOf(unit(0f, 0f, 1f), unit(1f, 0f, 0f)),
        )
        val m = VoiceMap.matrix(people)
        for (i in people.indices) {
            assertEquals(1f, m[i][i], 0f)
            for (j in people.indices) assertEquals(m[i][j], m[j][i], 0f)
        }
        assertEquals(VoiceMap.similarity(people[0], people[1]), m[0][1], 1e-6f)
    }

    @Test
    fun consistencyIsMinimumPairwiseCosine() {
        val voices = listOf(unit(1f, 0f), unit(1f, 0f), unit(0f, 1f))
        assertEquals(0f, VoiceMap.consistency(voices)!!, 1e-5f)
        assertEquals(1f, VoiceMap.consistency(listOf(unit(1f, 0f), unit(1f, 0f)))!!, 1e-5f)
    }

    @Test
    fun consistencyNeedsTwoVoices() {
        assertNull(VoiceMap.consistency(emptyList()))
        assertNull(VoiceMap.consistency(listOf(unit(1f, 0f))))
    }

    @Test
    fun pcaSeparatesTwoClusters() {
        val vectors = listOf(
            unit(1f, 0f, 0f), unit(0.9f, 0.1f, 0f), unit(1f, 0.05f, 0.05f),
            unit(0f, 1f, 0f), unit(0.1f, 0.9f, 0f), unit(0f, 1f, 0.05f),
        )
        val xy = VoiceMap.pca2d(vectors)
        assertEquals(vectors.size, xy.size)
        val a = xy.take(3).map { it.first }
        val b = xy.drop(3).map { it.first }
        assertTrue(a.min() > b.max() || a.max() < b.min())
        assertTrue(xy.all { it.first in -1f..1f && it.second in -1f..1f })
    }

    @Test
    fun pcaIsDeterministic() {
        val vectors = listOf(unit(1f, 2f, 3f), unit(3f, 1f, 0f), unit(0f, 1f, 4f), unit(2f, 2f, 1f))
        assertEquals(VoiceMap.pca2d(vectors), VoiceMap.pca2d(vectors))
    }

    @Test
    fun pcaDegenerateInputGivesZeros() {
        assertEquals(listOf(0f to 0f), VoiceMap.pca2d(listOf(unit(1f, 0f))))
        assertEquals(listOf(0f to 0f, 0f to 0f), VoiceMap.pca2d(listOf(unit(1f, 0f), unit(1f, 0f))))
        assertEquals(emptyList<Pair<Float, Float>>(), VoiceMap.pca2d(emptyList()))
    }

    @Test
    fun riskBands() {
        assertEquals(SimilarityRisk.HIGH, VoiceMap.risk(0.60f))
        assertEquals(SimilarityRisk.MEDIUM, VoiceMap.risk(0.59f))
        assertEquals(SimilarityRisk.MEDIUM, VoiceMap.risk(0.40f))
        assertEquals(SimilarityRisk.LOW, VoiceMap.risk(0.39f))
    }
}
