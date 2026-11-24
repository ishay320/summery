package com.ishay.summery.data.settings

import com.ishay.summery.domain.DiarizationSettings
import com.ishay.summery.domain.ModelPrice
import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ProviderConfigDto(
    val type: String = ProviderType.GEMINI.name,
    val baseUrl: String = "",
    val model: String = "",
)

@Serializable
data class ModelPriceDto(
    val provider: String,
    val model: String,
    val inputUsdPerMillion: Double,
    val outputUsdPerMillion: Double,
)

fun ProviderConfig.toDto() = ProviderConfigDto(type.name, baseUrl, model)

fun ProviderConfigDto.toDomain() = ProviderConfig(
    type = ProviderType.entries.firstOrNull { it.name == type } ?: ProviderType.GEMINI,
    baseUrl = baseUrl,
    model = model,
)

fun ModelPrice.toDto() = ModelPriceDto(provider.name, model, inputUsdPerMillion, outputUsdPerMillion)

/** Null when the stored provider name is no longer known. */
fun ModelPriceDto.toDomain(): ModelPrice? {
    val p = ProviderType.entries.firstOrNull { it.name == provider } ?: return null
    return ModelPrice(p, model, inputUsdPerMillion, outputUsdPerMillion)
}

@Serializable
data class DiarizationDto(
    val enabled: Boolean = false,
    val autoRun: Boolean = true,
    val segmentationModelId: String? = DiarizationSettings().segmentationModelId,
    val embeddingModelId: String? = DiarizationSettings().embeddingModelId,
    val numSpeakers: Int = 0,
    val clusterThreshold: Float = DiarizationSettings().clusterThreshold,
    val minDurationOnSec: Float = DiarizationSettings().minDurationOnSec,
    val minDurationOffSec: Float = DiarizationSettings().minDurationOffSec,
    val threads: Int = 0,
    val labelsInSummary: Boolean = true,
)

fun DiarizationSettings.toDto() = DiarizationDto(
    enabled, autoRun, segmentationModelId, embeddingModelId, numSpeakers,
    clusterThreshold, minDurationOnSec, minDurationOffSec, threads, labelsInSummary,
)

/** Models that were removed from the catalog (only the ivrit.ai pipeline remains) fall back to the defaults. */
private fun String?.orDefaultSegmentation() = if (this == "dia-seg-pyannote3") this else DiarizationSettings().segmentationModelId
private fun String?.orDefaultEmbedding() = if (this == "dia-emb-wespeaker-resnet34-lm") this else DiarizationSettings().embeddingModelId

/** Earlier defaults (0.5 and 0.7) merged every voice into one speaker on real recordings; values above 0.45 are replaced. */
private fun Float.orDefaultThreshold() = if (this > 0.45f) DiarizationSettings().clusterThreshold else this

fun DiarizationDto.toDomain() = DiarizationSettings(
    enabled, autoRun, segmentationModelId.orDefaultSegmentation(), embeddingModelId.orDefaultEmbedding(), numSpeakers,
    clusterThreshold.orDefaultThreshold(), minDurationOnSec, minDurationOffSec, threads, labelsInSummary,
)

internal val settingsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal fun encodeDiarization(value: DiarizationSettings): String =
    settingsJson.encodeToString(DiarizationDto.serializer(), value.toDto())

/** Missing or corrupt JSON yields defaults. */
internal fun decodeDiarization(raw: String?): DiarizationSettings =
    raw?.let { runCatching { settingsJson.decodeFromString(DiarizationDto.serializer(), it).toDomain() }.getOrNull() }
        ?: DiarizationSettings()
