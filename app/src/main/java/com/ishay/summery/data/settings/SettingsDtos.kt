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
    val segmentationModelId: String? = null,
    val embeddingModelId: String? = null,
    val numSpeakers: Int = 0,
    val clusterThreshold: Float = 0.5f,
    val minDurationOnSec: Float = 0.2f,
    val minDurationOffSec: Float = 0.5f,
    val threads: Int = 0,
    val labelsInSummary: Boolean = true,
)

fun DiarizationSettings.toDto() = DiarizationDto(
    enabled, autoRun, segmentationModelId, embeddingModelId, numSpeakers,
    clusterThreshold, minDurationOnSec, minDurationOffSec, threads, labelsInSummary,
)

fun DiarizationDto.toDomain() = DiarizationSettings(
    enabled, autoRun, segmentationModelId, embeddingModelId, numSpeakers,
    clusterThreshold, minDurationOnSec, minDurationOffSec, threads, labelsInSummary,
)

internal val settingsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal fun encodeDiarization(value: DiarizationSettings): String =
    settingsJson.encodeToString(DiarizationDto.serializer(), value.toDto())

/** Missing or corrupt JSON yields defaults. */
internal fun decodeDiarization(raw: String?): DiarizationSettings =
    raw?.let { runCatching { settingsJson.decodeFromString(DiarizationDto.serializer(), it).toDomain() }.getOrNull() }
        ?: DiarizationSettings()
