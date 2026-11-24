package com.ishay.summery.data.settings

import com.ishay.summery.domain.ModelPrice
import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderType
import kotlinx.serialization.Serializable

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
