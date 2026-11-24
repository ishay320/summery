package com.ishay.summery.summarize

import com.ishay.summery.domain.ProviderType
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProviderRegistry @Inject constructor(
    gemini: GeminiProvider,
    openAi: OpenAiCompatibleProvider,
    anthropic: AnthropicProvider,
) {
    private val byType: Map<ProviderType, LlmProvider> =
        listOf<LlmProvider>(gemini, openAi, anthropic).associateBy { it.type }

    fun get(type: ProviderType): LlmProvider = byType.getValue(type)
}
