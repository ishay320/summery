package com.ishay.summery.ui.settings

import kotlin.math.abs
import kotlin.math.sqrt

/** How much a similarity should worry the user: HIGH = may be confused (or the same person). */
enum class SimilarityRisk { HIGH, MEDIUM, LOW }

/**
 * Pure similarity and layout maths over unit voice exemplars (gallery vectors of saved people).
 * Deterministic: the same input always gives the same output.
 */
object VoiceMap {
    /** Similarity at or above which two people may be confused (same as the app's match threshold). */
    const val HIGH_FROM = 0.60f

    /** Similarity at or above which two people are somewhat alike. */
    const val MEDIUM_FROM = 0.40f

    private const val POWER_ITERATIONS = 100

    /** Person similarity: max cosine over all exemplar pairs; 0f when either side has no exemplars. */
    fun similarity(a: List<FloatArray>, b: List<FloatArray>): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        var best = -Float.MAX_VALUE
        for (x in a) for (y in b) {
            val c = dot(x, y)
            if (c > best) best = c
        }
        return best
    }

    /** Symmetric N x N similarity matrix with a diagonal of 1f. */
    fun matrix(people: List<List<FloatArray>>): Array<FloatArray> {
        val n = people.size
        val out = Array(n) { FloatArray(n) }
        for (i in 0 until n) {
            out[i][i] = 1f
            for (j in i + 1 until n) {
                val s = similarity(people[i], people[j])
                out[i][j] = s
                out[j][i] = s
            }
        }
        return out
    }

    /** Minimum pairwise cosine between one person's own exemplars: low = the voice differs a lot. Null with fewer than two. */
    fun consistency(voices: List<FloatArray>): Float? {
        if (voices.size < 2) return null
        var worst = Float.MAX_VALUE
        for (i in voices.indices) for (j in i + 1 until voices.size) {
            val c = dot(voices[i], voices[j])
            if (c < worst) worst = c
        }
        return worst
    }

    /**
     * Projects [vectors] to 2-D: mean-centred, top two principal axes (power iteration with a fixed start vector and
     * deflation), coordinates divided by the largest absolute value so they lie in [-1, 1]. Degenerate input gives zeros.
     */
    fun pca2d(vectors: List<FloatArray>): List<Pair<Float, Float>> {
        val zeros = List(vectors.size) { 0f to 0f }
        if (vectors.size < 2) return zeros
        val dim = vectors[0].size
        if (dim == 0 || vectors.any { it.size != dim }) return zeros

        val mean = DoubleArray(dim)
        for (v in vectors) for (j in 0 until dim) mean[j] += v[j].toDouble()
        for (j in 0 until dim) mean[j] /= vectors.size
        val centred = Array(vectors.size) { i -> DoubleArray(dim) { j -> vectors[i][j] - mean[j] } }

        val axis1 = topAxis(centred, dim) ?: return zeros
        val residual = Array(centred.size) { i ->
            val p = centred[i].dot(axis1)
            DoubleArray(dim) { j -> centred[i][j] - p * axis1[j] }
        }
        // A cloud with no second direction (all points on one line) gets a zero second coordinate.
        val axis2 = topAxis(residual, dim)
        val coords = Array(vectors.size) { i ->
            centred[i].dot(axis1) to (axis2?.let { centred[i].dot(it) } ?: 0.0)
        }
        val scale = coords.maxOf { maxOf(abs(it.first), abs(it.second)) }
        if (scale < 1e-12) return zeros
        return coords.map { (x, y) -> (x / scale).toFloat() to (y / scale).toFloat() }
    }

    /** Coarse risk band of a similarity. */
    fun risk(sim: Float): SimilarityRisk = when {
        sim >= HIGH_FROM -> SimilarityRisk.HIGH
        sim >= MEDIUM_FROM -> SimilarityRisk.MEDIUM
        else -> SimilarityRisk.LOW
    }

    /**
     * Dominant eigenvector of the scatter matrix of [rows] (power iteration on X^T X v from a fixed start vector), sign fixed so
     * the largest component is positive. Null when there is no variance.
     */
    private fun topAxis(rows: Array<DoubleArray>, dim: Int): DoubleArray? {
        var v = normalise(DoubleArray(dim) { j -> ((j * 7919) % 101 + 1).toDouble() }) ?: return null
        repeat(POWER_ITERATIONS) {
            val w = DoubleArray(dim)
            for (row in rows) {
                val p = row.dot(v)
                for (j in 0 until dim) w[j] += p * row[j]
            }
            v = normalise(w) ?: return null
        }
        val largest = v.indices.maxBy { abs(v[it]) }
        if (v[largest] < 0) for (j in v.indices) v[j] = -v[j]
        return v
    }

    /** Scales [v] to unit length and returns it; null for a zero vector. */
    private fun normalise(v: DoubleArray): DoubleArray? {
        val norm = sqrt(v.sumOf { it * it })
        if (norm < 1e-12) return null
        return DoubleArray(v.size) { v[it] / norm }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0.0
        for (j in a.indices) s += a[j].toDouble() * b[j]
        return s.toFloat()
    }

    private fun DoubleArray.dot(other: DoubleArray): Double {
        var s = 0.0
        for (j in indices) s += this[j] * other[j]
        return s
    }
}
