package com.ishay.summery.summarize

import com.ishay.summery.domain.ModelPrice
import com.ishay.summery.domain.PricingFetcher
import com.ishay.summery.domain.ProviderType
import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Parses https://ai.google.dev/gemini-api/docs/pricing. Each model section starts with `## <title> {% id="<model-id>" %}`;
 * the first (Standard) table lists "Input price" / "Output price" rows with the paid-tier USD price per 1M tokens in the
 * third column. The first `$` amount in that cell is the current price (later amounts are scheduled changes).
 */
@Singleton
class GeminiPricingFetcher @Inject constructor(
    @Named("llm") private val client: OkHttpClient,
) : PricingFetcher {

    override suspend fun fetchGeminiPrices(): Result<List<ModelPrice>> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(URL).header("Accept", "text/html").build()
            val body = client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                r.body?.string().orEmpty()
            }
            val prices = parse(body)
            if (prices.isEmpty()) throw IOException("No prices found on the page (layout changed?)")
            prices
        }
    }

    companion object {
        const val URL = "https://ai.google.dev/gemini-api/docs/pricing"
        private val SECTION = Regex("""(?m)^##\s+.*?\{%\s*id="([^"]+)"\s*%\}""")
        private val AMOUNT = Regex("""\$\s*([0-9]+(?:\.[0-9]+)?)""")

        fun parse(page: String): List<ModelPrice> {
            val matches = SECTION.findAll(page).toList()
            val out = ArrayList<ModelPrice>()
            for ((i, m) in matches.withIndex()) {
                val end = if (i + 1 < matches.size) matches[i + 1].range.first else page.length
                val section = page.substring(m.range.last, end)
                val standard = section.substringBefore("{% /tab %}")
                val input = priceAfter(standard, "Input price")
                val output = priceAfter(standard, "Output price")
                if (input != null && output != null) {
                    out += ModelPrice(ProviderType.GEMINI, m.groupValues[1], input, output)
                }
            }
            return out
        }

        /** Row layout: `* <label>`, `* <free tier>`, `* <paid price...>` until the next `---`. */
        private fun priceAfter(table: String, label: String): Double? {
            val start = table.indexOf("* $label")
            if (start < 0) return null
            val row = table.substring(start).substringBefore("---")
            val cells = row.split(Regex("(?m)^\\s*\\* ")).drop(1)
            val paid = cells.getOrNull(2) ?: return null
            return AMOUNT.find(paid)?.groupValues?.get(1)?.toDoubleOrNull()
        }
    }
}
