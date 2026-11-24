package com.ishay.summery.data

import com.ishay.summery.data.settings.decodeDiarization
import com.ishay.summery.data.settings.encodeDiarization
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.ishay.summery.data.settings.SettingsRepositoryImpl
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.DiarizationSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsJsonTest {
    @Test
    fun roundTrip() {
        val value = DiarizationSettings(
            enabled = true,
            autoRun = false,
            segmentationModelId = "seg",
            embeddingModelId = "emb",
            numSpeakers = 3,
            clusterThreshold = 0.7f,
            minDurationOnSec = 0.3f,
            minDurationOffSec = 0.9f,
            threads = 4,
            labelsInSummary = false,
        )
        assertEquals(value, decodeDiarization(encodeDiarization(value)))
    }

    @Test
    fun missingOrCorruptYieldsDefaults() {
        assertEquals(DiarizationSettings(), decodeDiarization(null))
        assertEquals(DiarizationSettings(), decodeDiarization("{not json"))
    }

    @Test
    fun partialJsonKeepsDefaultsForMissingKeys() {
        assertEquals(DiarizationSettings(enabled = true), decodeDiarization("""{"enabled":true,"future":1}"""))
    }

    @Test
    fun whisperUseGpuDefaultsToTrueAndRoundTrips() = with(SettingsRepositoryImpl) {
        assertEquals(true, mutablePreferencesOf().toSettings().whisperUseGpu)
        val prefs = mutablePreferencesOf()
        prefs.write(AppSettings(whisperUseGpu = false))
        assertEquals(false, prefs.toSettings().whisperUseGpu)
    }
}
