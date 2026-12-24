package com.ishay.summery.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

enum class NameSuggestionSource { SAVED_VOICE, IN_THIS_TALK }

class NameSuggestion(val name: String, val source: NameSuggestionSource, val similarity: Float? = null)

private const val MAX_SHOWN = 6

/** Text field for a person's name with suggestion chips below it (filtered by what is typed). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NameSuggestionField(
    value: String,
    onValueChange: (String) -> Unit,
    suggestions: List<NameSuggestion>,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    isError: Boolean = false,
    supportingText: (@Composable () -> Unit)? = null,
    onSuggestionPicked: (NameSuggestion) -> Unit = {},
) {
    val shown = remember(value, suggestions) {
        val query = value.trim()
        suggestions.filter { query.isEmpty() || it.name.contains(query, ignoreCase = true) }.take(MAX_SHOWN)
    }
    Column(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            isError = isError,
            label = { Text(label) },
            supportingText = supportingText,
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
            modifier = Modifier.fillMaxWidth(),
        )
        if (shown.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                shown.forEach { suggestion ->
                    val sourceLabel = stringResource(
                        when (suggestion.source) {
                            NameSuggestionSource.SAVED_VOICE -> R.string.ns_source_saved_voice
                            NameSuggestionSource.IN_THIS_TALK -> R.string.ns_source_in_this_talk
                        },
                    )
                    val secondary = suggestion.similarity?.let { similarityPercent(it) } ?: sourceLabel
                    FilterChip(
                        selected = suggestion.name == value,
                        onClick = {
                            onValueChange(suggestion.name)
                            onSuggestionPicked(suggestion)
                        },
                        label = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    suggestion.name,
                                    modifier = Modifier.alignByBaseline(),
                                    style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
                                )
                                Text(
                                    secondary,
                                    modifier = Modifier.alignByBaseline().offset(y = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Locale-formatted whole percentage of a 0..1 similarity, e.g. "85%". */
private fun similarityPercent(similarity: Float): String {
    val percent = (similarity * 100).roundToInt().coerceIn(0, 100)
    return NumberFormat.getPercentInstance(Locale.getDefault()).apply { maximumFractionDigits = 0 }.format(percent / 100.0)
}
