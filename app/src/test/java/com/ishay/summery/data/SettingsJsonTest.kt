package com.ishay.summery.data

import com.ishay.summery.data.settings.decodeDiarization
import com.ishay.summery.data.settings.encodeDiarization
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ishay.summery.data.settings.SettingsRepositoryImpl
import com.ishay.summery.domain.AppSettings
import com.ishay.summery.domain.DiarizationSettings
import com.ishay.summery.domain.TranscriptionEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsJsonTest {
    @Test
    fun roundTrip() {
        val value = DiarizationSettings(
            enabled = true,
            autoRun = false,
            segmentationModelId = "dia-seg-pyannote3",
            embeddingModelId = "dia-emb-wespeaker-resnet34-lm",
            numSpeakers = 3,
            clusterThreshold = 0.35f,
            minDurationOnSec = 0.3f,
            minDurationOffSec = 0.9f,
            threads = 4,
            labelsInSummary = false,
        )
        assertEquals(value, decodeDiarization(encodeDiarization(value)))
    }

    @Test
    fun removedModelIdsFallBackToThePyannotePipelineDefaults() {
        val old = decodeDiarization("""{"segmentationModelId":"dia-seg-pyannote3-int8","embeddingModelId":"dia-emb-campplus-zhen"}""")
        assertEquals("dia-seg-pyannote3", old.segmentationModelId)
        assertEquals("dia-emb-wespeaker-resnet34-lm", old.embeddingModelId)
    }

    @Test
    fun oldHighClusterThresholdsAreReplacedByTheNewDefault() {
        assertEquals(0.3f, decodeDiarization("""{"clusterThreshold":0.7}""").clusterThreshold, 0f)
        assertEquals(0.3f, decodeDiarization("""{"clusterThreshold":0.5}""").clusterThreshold, 0f)
        assertEquals(0.4f, decodeDiarization("""{"clusterThreshold":0.4}""").clusterThreshold, 0f)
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
    fun whisperUseGpuDefaultsToFalseAndRoundTrips() = with(SettingsRepositoryImpl) {
        assertEquals(false, mutablePreferencesOf().toSettings().whisperUseGpu)
        val prefs = mutablePreferencesOf()
        prefs.write(AppSettings(whisperUseGpu = true))
        assertEquals(true, prefs.toSettings().whisperUseGpu)
    }

    @Test
    fun engineAndZipformerRoundTripAndFallback() = with(SettingsRepositoryImpl) {
        val defaults = mutablePreferencesOf().toSettings()
        assertEquals(TranscriptionEngine.WHISPER, defaults.transcriptionEngine)
        assertEquals(null, defaults.zipformerModelId)
        val prefs = mutablePreferencesOf()
        prefs.write(AppSettings(transcriptionEngine = TranscriptionEngine.entries.last(), zipformerModelId = "z1"))
        val back = prefs.toSettings()
        assertEquals(TranscriptionEngine.entries.last(), back.transcriptionEngine)
        assertEquals("z1", back.zipformerModelId)
        prefs.write(back.copy(zipformerModelId = null))
        assertEquals(null, prefs.toSettings().zipformerModelId)
        prefs[stringPreferencesKey("transcriptionEngine")] = "BOGUS"
        assertEquals(TranscriptionEngine.WHISPER, prefs.toSettings().transcriptionEngine)
    }

    @Test
    fun liveTranscribeDefaultsToFalseAndRoundTrips() = with(SettingsRepositoryImpl) {
        assertEquals(false, mutablePreferencesOf().toSettings().liveTranscribe)
        val prefs = mutablePreferencesOf()
        prefs.write(AppSettings(liveTranscribe = true))
        assertEquals(true, prefs.toSettings().liveTranscribe)
    }

    @Test
    fun autoSubtitleDefaultsToTrueAndRoundTrips() = with(SettingsRepositoryImpl) {
        assertEquals(true, mutablePreferencesOf().toSettings().autoSubtitle)
        val prefs = mutablePreferencesOf()
        prefs.write(AppSettings(autoSubtitle = false))
        assertEquals(false, prefs.toSettings().autoSubtitle)
    }
}
