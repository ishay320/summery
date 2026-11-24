package com.ishay.summery.summarize

import com.ishay.summery.domain.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Test

class GeminiPricingFetcherTest {
    private val page = """
## Gemini 3.8 Flash  {% id="gemini-3.8-flash" %}

{% two-column-layout %}
  {% left-column class="center-vertically" %}
  *[`gemini-3.8-flash`](/docs/models/gemini-3.8-flash)*

  {% /left-column %}

  {% right-column class="center-vertically right-align" %}
  {% button href="https://aistudio.google.com/prompts/new_chat?model=gemini-3.8-flash" variant="ais" %}
  Try it in Google AI Studio

  {% /button %}

  {% /right-column %}

{% /two-column-layout %}

{% hr /%}

Our most intelligent Flash model, engineered for long-horizon software
engineering, autonomous agents, and complex enterprise workflows.

{% tabs %}
  {% tab title="Standard" %}
  {% table %}
  * Feature
  * Free Tier
  * Paid Tier, per 1M tokens in USD

  ---

  * Input price
  * Free of charge
  * ${"$"}0.75 through December 31, 2026.   
  ${"$"}1.50 starting January 1, 2027.

  ---

  * Output price (including thinking tokens)
  * Free of charge
  * ${"$"}3.75 through December 31, 2026.   
  ${"$"}7.50 starting January 1, 2027.

  ---

  * Context caching price
  * Free of charge
  * ${"$"}0.075 through December 31, 2026.   
  ${"$"}0.15 starting January 1, 2027.   
  ${"$"}0.50 / 1,000,000 tokens per hour (storage price) through December 31, 2026.   
  ${"$"}1.00 / 1,000,000 tokens per hour (storage price) starting January 1, 2027.

  ---

  * Grounding with Google Search
  * Not available
  * 5,000 free search requests per month (shared across all Gemini 3 and newer models),
  then ${"$"}14 per 1,000 requests (subject to a [daily cap](/docs/pricing#pricing-for-tools) of 1,500 requests per day).

  ---

  * Grounding with Google Maps
  * Not available
  * 5,000 requests per month (free, shared across all Gemini 3 and newer models), then ${"$"}14 / 1,000
  search queries.

  ---

  * Used to improve our products
  * [Yes](/docs/terms)
  * [No](/docs/terms)
  {% /table %}

  {% /tab %}

  {% tab title="Batch" %}
  {% table %}
  * Feature
  * Free Tier
  * Paid Tier, per 1M tokens in USD

  ---

  * Input price
  * Not available
  * ${"$"}0.375 through December 31, 2026.   
  ${"$"}0.75 starting January 1, 2027.

  ---

  * Output price (including thinking tokens)
  * Not available
  * ${"$"}1.875 through December 31, 2026.   
  ${"$"}3.75 starting January 1, 2027.

  ---

  * Context caching price
  * Not available
  * ${"$"}0.0375 through December 31, 2026.   
  ${"$"}0.075 starting January 1, 2027.   
  ${"$"}0.50 / 1,000,000 tokens per hour (storage price) through December 31, 2026.   
  ${"$"}1.00 / 1,000,000 tokens per hour (storage price) starting January 1, 2027.

  ---

  * Used to improve our products
  * [Yes](/docs/terms)
  * [No](/docs/terms)
  {% /table %}

  {% /tab %}

  {% tab title="Flex" %}
  {% table %}
  * Feature
  * Free Tier
  * Paid Tier, per 1M tokens in USD

  ---

  * Input price
  * Not available
  * ${"$"}0.375 through December 31, 2026.   
  ${"$"}0.75 starting January 1, 2027.

  ---

  * Output price (including thinking tokens)
  * Not available
  * ${"$"}1.875 through December 31, 2026.   
  ${"$"}3.75 starting January 1, 2027.

  ---

  * Context caching price
  * Not available
  * ${"$"}0.0375 through December 31, 2026.   
  ${"$"}0.075 starting January 1, 2027.   
  ${"$"}0.50 / 1,000,000 tokens per hour (storage price) through December 31, 2026.   
  ${"$"}1.00 / 1,000,000 tokens per hour (storage price) starting January 1, 2027.

  ---

  * Used to improve our products
  * [Yes](/docs/terms)
  * [No](/docs/terms)
  {% /table %}

  {% /tab %}

  {% tab title="Priority" %}
  {% table %}
  * Feature
  * Free Tier
  * Paid Tier, per 1M tokens in USD

  ---

  * Input price
  * Free of charge
  * ${"$"}1.35 through December 31, 2026.   
  ${"$"}2.70 starting January 1, 2027.

  ---

  * Output price (including thinking tokens)
  * Free of charge
  * ${"$"}6.75 through December 31, 2026.   
  ${"$"}13.50 starting January 1, 2027.

  ---

  * Context caching price
  * Free of charge
  * ${"$"}0.135 through December 31, 2026.   
  ${"$"}0.27 starting January 1, 2027.   
  ${"$"}0.50 / 1,000,000 tokens per hour (storage price) through December 31, 2026.   
  ${"$"}1.00 / 1,000,000 tokens per hour (storage price) starting January 1, 2027.

  ---

  * Grounding with Google Search{% sup %}*{% /sup %}
  * Not available{% sup %}**{% /sup %}
  * 5,000 free search requests per month (shared across all Gemini 3 and newer models),
  then ${"$"}14 per 1,000 requests (subject to a [daily cap](/docs/pricing#pricing-for-tools) of 1,500 requests per day).

  ---

  * Grounding with Google Maps
  * Not available{% sup %}**{% /sup %}
  * 5,000 requests per month (free, shared across all Gemini 3 and newer models), then ${"$"}14 / 1,000
  search queries.

  ---

  * Used to improve our products
  * [Yes](/docs/terms)
  * [No](/docs/terms)
  {% /table %}

  {% /tab %}

{% /tabs %}

{% sup %}*{% /sup %} A customer-submitted request to Gemini may result in one or
more queries to Google Search. You will be charged for each individual search
query performed.

{% sup %}**{% /sup %} Can be tested in Google AI Studio.

## Gemini 3.1 Flash-Lite  {% id="gemini-3.1-flash-lite" %}
  {% tabs %}
  {% tab title="Standard" %}
  {% table %}
  * Feature
  * Free Tier
  * Paid Tier, per 1M tokens in USD
  ---
  * Input price
  * Free of charge
  * ${"$"}0.25
  ---
  * Output price (including thinking tokens)
  * Free of charge
  * ${"$"}1.50
  {% /table %}
  {% /tab %}
""".trimIndent()

    @Test
    fun parsesCurrentPricePerModelAndIgnoresScheduledChange() {
        val prices = GeminiPricingFetcher.parse(page).associateBy { it.model }
        assertEquals(0.75, prices.getValue("gemini-3.8-flash").inputUsdPerMillion, 1e-9)
        assertEquals(3.75, prices.getValue("gemini-3.8-flash").outputUsdPerMillion, 1e-9)
        assertEquals(0.25, prices.getValue("gemini-3.1-flash-lite").inputUsdPerMillion, 1e-9)
        assertEquals(1.50, prices.getValue("gemini-3.1-flash-lite").outputUsdPerMillion, 1e-9)
        assertEquals(ProviderType.GEMINI, prices.getValue("gemini-3.8-flash").provider)
    }
}
