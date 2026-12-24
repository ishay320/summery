package com.ishay.summery.diarize

import com.ishay.summery.domain.SpeakerProfile
import com.ishay.summery.domain.SpeakerRegistry
import com.ishay.summery.domain.VoiceSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sqrt

class SpeakerMatcherTest {

    private fun unit(vararg v: Float): FloatArray {
        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(v.size) { v[it] / norm }
    }

    private fun profile(id: Long, vararg voices: FloatArray) = SpeakerProfile(id, "p$id", voices.toList())

    @Test
    fun galleryKeepsEveryExemplarUpToTheCap() {
        val one = Gallery.add(emptyList(), unit(1f, 0f, 0f), 1.0, maxN = 2)
        val two = Gallery.add(one, unit(0f, 1f, 0f), 2.0, maxN = 2)
        assertEquals(2, two.size)
        assertEquals(1.0, two[0].seconds, 0.0)
        assertEquals(2.0, two[1].seconds, 0.0)
    }

    @Test
    fun galleryOverCapMergesTheClosestPairBySeconds() {
        val a = Gallery.Voice(unit(1f, 0f, 0f), 1.0)
        val b = Gallery.Voice(unit(0f, 1f, 0f), 1.0)
        val merged = Gallery.add(listOf(a, b), unit(0.6f, 0.8f, 0f), 3.0, maxN = 2)
        assertEquals(2, merged.size)
        // B and C are closest (cosine 0.8): their seconds-weighted unit mean is (0.6*3, 1*1 + 0.8*3) = (1.8, 3.4).
        assertEquals(1.0, merged[0].seconds, 0.0)
        assertEquals(4.0, merged[1].seconds, 1e-9)
        val norm = sqrt(14.8f)
        assertArrayEquals(floatArrayOf(1.8f / norm, 3.4f / norm, 0f), merged[1].centroid, 1e-5f)
    }

    @Test
    fun anExemplarKeepsItsSourceUntilItIsMergedWithAnother() {
        val source = VoiceSource(recordingId = 7L, startMs = 100L, endMs = 900L)
        val kept = Gallery.save(emptyList(), unit(1f, 0f, 0f), 1.0, maxN = 1, source = source)
        assertEquals(source, kept.single().source)
        val later = VoiceSource(recordingId = 8L, startMs = 0L, endMs = 500L)
        val merged = Gallery.save(kept, unit(0.9f, 0.1f, 0f), 1.0, maxN = 1, source = later)
        assertEquals(later, merged.single().source)
    }

    @Test
    fun savingDropsAStoredExemplarUnlikeTheRest() {
        val stored = listOf(Gallery.Voice(unit(1f, 0f, 0f), 1.0), Gallery.Voice(unit(0f, 0f, 1f), 2.0))
        val saved = Gallery.save(stored, unit(0.9f, 0.1f, 0f), 3.0)
        assertEquals(listOf(1.0, 3.0), saved.map { it.seconds })
    }

    @Test
    fun savingNeverDropsTheNewVoice() {
        val stored = listOf(Gallery.Voice(unit(1f, 0f, 0f), 1.0), Gallery.Voice(unit(0.9f, 0.1f, 0f), 2.0))
        val saved = Gallery.save(stored, unit(0f, 0f, 1f), 3.0)
        assertEquals(listOf(1.0, 2.0, 3.0), saved.map { it.seconds })
    }

    @Test
    fun scoreIsTheHighestCosineOverExemplars() {
        val score = Gallery.score(listOf(unit(1f, 0f, 0f), unit(0f, 1f, 0f)), unit(0f, 1f, 0f))
        assertEquals(1f, score!!, 1e-6f)
    }

    @Test
    fun scoreOfAnEmptyGalleryIsNull() {
        assertNull(Gallery.score(emptyList(), unit(1f, 0f, 0f)))
    }

    @Test
    fun twoExemplarPersonMatchesEitherExemplar() {
        val profiles = listOf(profile(1L, unit(1f, 0f, 0f), unit(0f, 1f, 0f)), profile(2L, unit(0f, 0f, 1f)))
        for (voice in listOf(unit(1f, 0f, 0f), unit(0f, 1f, 0f))) {
            assertArrayEquals(intArrayOf(0), SpeakerMatcher.matchGallery(profiles, listOf(voice), SpeakerRegistry.MATCH_THRESHOLD))
        }
    }

    @Test
    fun unlikeSpeakersOfOneRecordingDoNotShareAPersonEvenWhenBothScoreHigh() {
        // Each cluster equals one exemplar (score 1.0), but the two clusters are orthogonal: two different voices.
        val profiles = listOf(profile(1L, unit(1f, 0f, 0f), unit(0f, 1f, 0f)))
        val matched = SpeakerMatcher.matchGallery(profiles, listOf(unit(1f, 0f, 0f), unit(0f, 1f, 0f)), SpeakerRegistry.MATCH_THRESHOLD)
        assertArrayEquals(intArrayOf(0, -1), matched)
    }

    @Test
    fun otherPersonIsNotMatched() {
        val profiles = listOf(profile(1L, unit(1f, 0f, 0f)), profile(2L, unit(0f, 1f, 0f)))
        assertArrayEquals(intArrayOf(1), SpeakerMatcher.matchGallery(profiles, listOf(unit(0f, 1f, 0f)), SpeakerRegistry.MATCH_THRESHOLD))
    }

    @Test
    fun manyClustersMayMatchTheSamePerson() {
        val profiles = listOf(profile(1L, unit(1f, 0f, 0f)), profile(2L, unit(0f, 0f, 1f)))
        val matched = SpeakerMatcher.matchGallery(
            profiles,
            listOf(unit(1f, 0f, 0f), unit(0.99f, 0.1f, 0f)),
            SpeakerRegistry.MATCH_THRESHOLD,
        )
        assertArrayEquals(intArrayOf(0, 0), matched)
    }

    @Test
    fun otherSpeakerOfTheSameRecordingDoesNotShareAPersonUnlessVeryClose() {
        // Same room: one cluster scores ~0.78 to the saved person, the other speaker ~0.65 (above the threshold, below SHARE_THRESHOLD).
        val profiles = listOf(profile(1L, unit(1f, 0f, 0f)))
        val strong = unit(0.78f, 0.626f, 0f)
        val weak = unit(0.65f, 0.76f, 0f)
        assertArrayEquals(intArrayOf(0, -1), SpeakerMatcher.matchGallery(profiles, listOf(strong, weak), SpeakerRegistry.MATCH_THRESHOLD))
        assertArrayEquals(intArrayOf(-1, 0), SpeakerMatcher.matchGallery(profiles, listOf(weak, strong), SpeakerRegistry.MATCH_THRESHOLD))
        // Two voice states of one person, both at >= 0.75: both keep the name.
        assertArrayEquals(
            intArrayOf(0, 0),
            SpeakerMatcher.matchGallery(profiles, listOf(unit(0.9f, 0.436f, 0f), unit(0.8f, 0.6f, 0f)), SpeakerRegistry.MATCH_THRESHOLD),
        )
    }

    @Test
    fun marginBelowRunnerUpLeavesTheSpeakerUnmatched() {
        // Cosine 1.0 to person 1 and about 0.98 to person 2: the 0.02 gap is under MARGIN.
        val profiles = listOf(profile(1L, unit(1f, 0f, 0f)), profile(2L, unit(0.98f, 0.2f, 0f)))
        assertArrayEquals(intArrayOf(-1), SpeakerMatcher.matchGallery(profiles, listOf(unit(1f, 0f, 0f)), SpeakerRegistry.MATCH_THRESHOLD))
    }

    @Test
    fun thresholdRespectedForASingleProfile() {
        val profiles = listOf(profile(1L, unit(1f, 0f, 0f)))
        assertArrayEquals(intArrayOf(0), SpeakerMatcher.matchGallery(profiles, listOf(unit(0.7f, 0.714f, 0f)), SpeakerRegistry.MATCH_THRESHOLD))
        assertArrayEquals(intArrayOf(-1), SpeakerMatcher.matchGallery(profiles, listOf(unit(0.5f, 0.866f, 0f)), SpeakerRegistry.MATCH_THRESHOLD))
    }

    @Test
    fun profileWithoutExemplarsIsIgnored() {
        val profiles = listOf(SpeakerProfile(1L, "empty", emptyList()), profile(2L, unit(1f, 0f, 0f)))
        assertArrayEquals(intArrayOf(1), SpeakerMatcher.matchGallery(profiles, listOf(unit(1f, 0f, 0f)), SpeakerRegistry.MATCH_THRESHOLD))
    }

    @Test
    fun noKnownPeopleMatchesNothing() {
        assertArrayEquals(intArrayOf(-1), SpeakerMatcher.matchGallery(emptyList(), listOf(unit(1f, 0f, 0f)), SpeakerRegistry.MATCH_THRESHOLD))
    }

    @Test
    fun combineWeightsUnitCentroidsBySeconds() {
        val equal = SpeakerMatcher.combine(listOf(unit(1f, 0f, 0f), unit(0f, 1f, 0f)), listOf(1.0, 1.0))
        assertArrayEquals(floatArrayOf(1f / sqrt(2f), 1f / sqrt(2f), 0f), equal, 1e-6f)

        val weighted = SpeakerMatcher.combine(listOf(unit(1f, 0f, 0f), unit(0f, 1f, 0f)), listOf(3.0, 1.0))
        assertArrayEquals(floatArrayOf(3f / sqrt(10f), 1f / sqrt(10f), 0f), weighted, 1e-6f)
    }

    @Test
    fun combineNormalizesInputCentroids() {
        val combined = SpeakerMatcher.combine(listOf(floatArrayOf(2f, 0f), floatArrayOf(0f, 5f)), listOf(1.0, 1.0))
        assertEquals(1f / sqrt(2f), combined[0], 1e-6f)
        assertEquals(1f / sqrt(2f), combined[1], 1e-6f)
    }
}
