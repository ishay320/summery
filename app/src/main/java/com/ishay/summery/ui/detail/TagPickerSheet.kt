package com.ishay.summery.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.Tag
import com.ishay.summery.ui.common.TAG_PALETTE
import com.ishay.summery.ui.common.TagChip

/**
 * Toggles tags on the recording and creates new ones. [onToggle] receives the NEW state of the tag (true = add).
 * [onCreate] receives a trimmed, non-blank name and the chosen palette color.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TagPickerSheet(
    allTags: List<Tag>,
    selected: List<Tag>,
    onToggle: (Tag, Boolean) -> Unit,
    onCreate: (name: String, color: Int) -> Unit,
    onDismiss: () -> Unit,
    ai: TagAiState,
    canUseAi: Boolean,
    onAutoTag: () -> Unit,
    onSuggest: () -> Unit,
    onAddSuggestions: (List<String>) -> Unit,
) {
    val selectedIds = selected.mapTo(HashSet()) { it.id }
    var name by rememberSaveable { mutableStateOf("") }
    var color by rememberSaveable { mutableStateOf(TAG_PALETTE.first()) }
    var chosen by remember(ai.suggestions) { mutableStateOf(setOf<String>()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.tagdet_picker_title), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onAutoTag,
                    enabled = !ai.busy && canUseAi && allTags.isNotEmpty(),
                ) { Text(stringResource(R.string.tagai_auto)) }
                OutlinedButton(
                    onClick = onSuggest,
                    enabled = !ai.busy && canUseAi,
                ) { Text(stringResource(R.string.tagai_suggest)) }
            }
            if (ai.busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (canUseAi) {
                ai.error?.let { error ->
                    Text(
                        text = error,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.tagai_need_summary),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (ai.suggestions.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.tagai_suggestions_title),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ai.suggestions.forEach { suggestion ->
                        val isChosen = suggestion in chosen
                        FilterChip(
                            selected = isChosen,
                            onClick = { chosen = if (isChosen) chosen - suggestion else chosen + suggestion },
                            label = { Text(suggestion) },
                        )
                    }
                }
                Button(
                    onClick = {
                        onAddSuggestions(chosen.toList())
                        chosen = emptySet()
                    },
                    enabled = chosen.isNotEmpty(),
                ) { Text(stringResource(R.string.tagai_add_selected)) }
            }
            if (allTags.isEmpty()) {
                Text(
                    text = stringResource(R.string.tagdet_no_tags_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    allTags.forEach { tag ->
                        val isSelected = tag.id in selectedIds
                        TagChip(tag, selected = isSelected, onClick = { onToggle(tag, !isSelected) })
                    }
                }
            }

            HorizontalDivider()

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.tagdet_new_tag)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TAG_PALETTE.forEach { argb ->
                        ColorSwatch(argb = argb, selected = argb == color, onClick = { color = argb })
                    }
                }
                TextButton(
                    onClick = {
                        onCreate(name.trim(), color)
                        name = ""
                    },
                    enabled = name.isNotBlank(),
                ) { Text(stringResource(R.string.tagdet_create)) }
            }
        }
    }
}

@Composable
private fun ColorSwatch(argb: Int, selected: Boolean, onClick: () -> Unit) {
    Spacer(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .border(2.dp, if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
            .padding(4.dp)
            .background(Color(argb), CircleShape),
    )
}
