package com.ishay.summery.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.ModelPrice
import com.ishay.summery.domain.PricingFetcher
import com.ishay.summery.domain.ProviderType
import com.ishay.summery.domain.SettingsRepository
import com.ishay.summery.domain.UsageRecord
import com.ishay.summery.domain.UsageRepository
import com.ishay.summery.domain.UsageTotals
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** UI-side price row. Persisted only once the model and both prices are valid (an empty price is not 0). */
data class PriceDraft(
    val id: Long,
    val provider: ProviderType,
    val model: String,
    val inText: String,
    val outText: String,
) {
    fun toPrice(): ModelPrice? {
        val input = parsePrice(inText)
        val output = parsePrice(outText)
        if (model.isBlank() || input == null || output == null) return null
        return ModelPrice(provider, model.trim(), input, output)
    }
}

private fun parsePrice(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

private fun formatPrice(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

sealed interface PriceFetchState {
    data object Idle : PriceFetchState
    data object Loading : PriceFetchState
    data class Done(val count: Int) : PriceFetchState
    data class Failed(val message: String) : PriceFetchState
}

@HiltViewModel
class UsageViewModel @Inject constructor(
    private val usage: UsageRepository,
    private val settingsRepository: SettingsRepository,
    private val pricingFetcher: PricingFetcher,
) : ViewModel() {
    val totals: StateFlow<UsageTotals?> =
        usage.observeTotals().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val recent: StateFlow<List<UsageRecord>> =
        usage.observeRecent(RECENT_LIMIT).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val drafts = mutableStateListOf<PriceDraft>()
    var ready by mutableStateOf(false)
        private set

    private var nextId = 0L
    private var persistJob: Job? = null

    init {
        viewModelScope.launch {
            val s = settingsRepository.current()
            s.prices.forEach {
                drafts += PriceDraft(nextId++, it.provider, it.model, formatPrice(it.inputUsdPerMillion), formatPrice(it.outputUsdPerMillion))
            }
            val p = s.provider
            if (p.model.isNotBlank() && drafts.none { it.provider == p.type && it.model == p.model }) {
                drafts += PriceDraft(nextId++, p.type, p.model, "", "")
            }
            ready = true
        }
    }

    private val _fetch = MutableStateFlow<PriceFetchState>(PriceFetchState.Idle)
    val fetch: StateFlow<PriceFetchState> = _fetch

    fun fetchGeminiPrices() {
        if (_fetch.value == PriceFetchState.Loading) return
        viewModelScope.launch {
            _fetch.value = PriceFetchState.Loading
            val result = try {
                pricingFetcher.fetchGeminiPrices()
            } catch (e: Exception) {
                Result.failure(e)
            }
            _fetch.value = result.fold(
                onSuccess = { fetched ->
                    merge(fetched)
                    PriceFetchState.Done(fetched.size)
                },
                onFailure = { PriceFetchState.Failed(it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    /** Replaces rows with the same provider+model (case-insensitive), keeps every other row. */
    private fun merge(fetched: List<ModelPrice>) {
        fetched.forEach { price ->
            val row = PriceDraft(0, price.provider, price.model, formatPrice(price.inputUsdPerMillion), formatPrice(price.outputUsdPerMillion))
            val index = drafts.indexOfFirst { it.provider == price.provider && it.model.trim().equals(price.model, ignoreCase = true) }
            if (index >= 0) drafts[index] = row.copy(id = drafts[index].id) else drafts += row.copy(id = nextId++)
        }
        persist()
    }

    fun clearHistory() {
        viewModelScope.launch { usage.clear() }
    }

    fun addRow() {
        viewModelScope.launch {
            val type = settingsRepository.current().provider.type
            drafts += PriceDraft(nextId++, type, "", "", "")
        }
    }

    fun edit(id: Long, change: (PriceDraft) -> PriceDraft) {
        val index = drafts.indexOfFirst { it.id == id }
        if (index < 0) return
        drafts[index] = change(drafts[index])
        persist()
    }

    fun remove(id: Long) {
        drafts.removeAll { it.id == id }
        persist()
    }

    private fun persist() {
        val prices = drafts.mapNotNull { it.toPrice() }.distinctBy { it.provider to it.model }
        persistJob?.cancel()
        persistJob = settingsWriteScope.launch {
            delay(DEBOUNCE_MS)
            settingsRepository.update { it.copy(prices = prices) }
        }
    }

    private companion object {
        const val RECENT_LIMIT = 50
    }
}

@Composable
fun UsageSettingsScreen(onBack: () -> Unit) {
    val vm: UsageViewModel = hiltViewModel()
    val totals by vm.totals.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val fetch by vm.fetch.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    SettingsScaffold(title = stringResource(R.string.set_usage_title), onBack = onBack) {
        if (!vm.ready) {
            LoadingBox()
            return@SettingsScaffold
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            item {
                Column {
                    SectionHeader(stringResource(R.string.set_usage_totals))
                    TotalsCard(totals)
                }
            }
            item {
                Column {
                    SectionHeader(stringResource(R.string.set_usage_prices))
                    HelperText(stringResource(R.string.set_usage_prices_hint))
                    HelperText(stringResource(R.string.set_usage_prices_saved_hint))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        OutlinedButton(
                            enabled = fetch != PriceFetchState.Loading,
                            onClick = vm::fetchGeminiPrices,
                        ) { Text(stringResource(R.string.set_usage_fetch_gemini)) }
                        if (fetch == PriceFetchState.Loading) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                    when (val state = fetch) {
                        is PriceFetchState.Done -> HelperText(stringResource(R.string.set_usage_fetch_done, state.count))
                        is PriceFetchState.Failed -> Text(
                            stringResource(R.string.set_usage_fetch_failed, state.message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        else -> Unit
                    }
                    HelperText(stringResource(R.string.set_usage_fetch_note))
                }
            }
            items(vm.drafts.toList(), key = { it.id }) { draft ->
                PriceRow(
                    draft = draft,
                    onChange = { change -> vm.edit(draft.id, change) },
                    onDelete = { vm.remove(draft.id) },
                )
            }
            item {
                OutlinedButton(
                    onClick = vm::addRow,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) { Text(stringResource(R.string.set_usage_add_price)) }
            }
            item { SectionHeader(stringResource(R.string.set_usage_recent)) }
            if (recent.isEmpty()) {
                item { HelperText(stringResource(R.string.set_usage_recent_empty)) }
            } else {
                items(recent, key = { it.id }) { record ->
                    Column {
                        UsageRow(record)
                        HorizontalDivider()
                    }
                }
                item {
                    OutlinedButton(
                        onClick = { confirmClear = true },
                        modifier = Modifier.padding(16.dp),
                    ) { Text(stringResource(R.string.set_usage_clear)) }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.set_usage_clear_title)) },
            text = { Text(stringResource(R.string.set_usage_clear_body)) },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; vm.clearHistory() }) {
                    Text(stringResource(R.string.set_usage_clear))
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.set_cancel)) } },
        )
    }
}

@Composable
private fun TotalsCard(totals: UsageTotals?) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (totals == null) {
                Text(stringResource(R.string.set_usage_recent_empty))
                return@Column
            }
            Text(
                (if (totals.hasUnpricedCalls) "≥ " else "") + formatUsd(totals.costUsd),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(stringResource(R.string.set_usage_calls, totals.calls))
            Text(stringResource(R.string.set_usage_tokens, totals.inputTokens, totals.outputTokens))
            if (totals.hasUnpricedCalls) {
                Text(
                    stringResource(R.string.set_usage_lower_bound),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun UsageRow(record: UsageRecord) {
    val date = remember(record.createdAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(record.createdAt))
    }
    ListItem(
        overlineContent = { Text(date) },
        headlineContent = {
            Text(
                record.model,
                style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            )
        },
        supportingContent = {
            Text(
                stringResource(R.string.set_usage_tokens, record.inputTokens, record.outputTokens) +
                    " · " + providerLabel(record.provider),
            )
        },
        trailingContent = {
            Text(
                record.costUsd?.let { formatUsd(it) } ?: stringResource(R.string.set_usage_unpriced),
                color = if (record.costUsd == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        },
    )
}

@Composable
private fun PriceRow(draft: PriceDraft, onChange: ((PriceDraft) -> PriceDraft) -> Unit, onDelete: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { menuOpen = true }) { Text(providerLabel(draft.provider)) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        ProviderType.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(providerLabel(option)) },
                                onClick = {
                                    menuOpen = false
                                    onChange { it.copy(provider = option) }
                                },
                            )
                        }
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.set_delete))
                }
            }
            OutlinedTextField(
                value = draft.model,
                onValueChange = { value -> onChange { it.copy(model = value) } },
                label = { Text(stringResource(R.string.set_provider_model)) },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.inText,
                    onValueChange = { value -> onChange { it.copy(inText = value) } },
                    label = { Text(stringResource(R.string.set_usage_price_in)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = draft.inText.isNotBlank() && parsePrice(draft.inText) == null,
                    textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = draft.outText,
                    onValueChange = { value -> onChange { it.copy(outText = value) } },
                    label = { Text(stringResource(R.string.set_usage_price_out)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = draft.outText.isNotBlank() && parsePrice(draft.outText) == null,
                    textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
