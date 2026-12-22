package com.ishay.summery.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ishay.summery.R
import com.ishay.summery.domain.Tag
import com.ishay.summery.domain.TagRepository
import com.ishay.summery.ui.common.TAG_PALETTE
import com.ishay.summery.ui.common.TagChip
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class TagsViewModel @Inject constructor(
    private val repository: TagRepository,
) : ViewModel() {
    val tags: StateFlow<List<Tag>> =
        repository.observeTags().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** Creates a new tag when [Tag.id] is 0, otherwise updates it. [onDone] runs only when the save succeeded. */
    fun save(tag: Tag, onDone: () -> Unit) {
        viewModelScope.launch {
            try {
                if (tag.id == 0L) {
                    repository.create(tag.name, tag.color, tag.description)
                } else {
                    repository.update(tag)
                }
            } catch (e: IllegalArgumentException) {
                _error.value = e.message.orEmpty()
                return@launch
            }
            _error.value = null
            onDone()
        }
    }

    fun delete(tagId: Long) {
        viewModelScope.launch { repository.delete(tagId) }
    }

    fun clearError() {
        _error.value = null
    }
}

@Composable
fun TagsSettingsScreen(onBack: () -> Unit) {
    val vm: TagsViewModel = hiltViewModel()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var editor by remember { mutableStateOf<Tag?>(null) }
    var pendingDelete by remember { mutableStateOf<Tag?>(null) }

    fun openEditor(tag: Tag) {
        vm.clearError()
        editor = tag
    }

    SettingsScaffold(title = stringResource(R.string.tagset_title), onBack = onBack) {
        LazyColumn(Modifier.fillMaxWidth()) {
            if (tags.isEmpty()) {
                item { HelperText(stringResource(R.string.tagset_empty)) }
            }
            items(tags, key = { it.id }) { tag ->
                ListItem(
                    headlineContent = { TagChip(tag) },
                    supportingContent = tag.description.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { openEditor(tag) }) {
                                Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.tagset_edit))
                            }
                            IconButton(onClick = { pendingDelete = tag }) {
                                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.tagset_delete))
                            }
                        }
                    },
                )
                HorizontalDivider()
            }
            item {
                OutlinedButton(
                    onClick = { openEditor(Tag(name = "", color = TAG_PALETTE.first())) },
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) { Text(stringResource(R.string.tagset_add)) }
            }
        }

        editor?.let { initial ->
            TagEditorDialog(
                initial = initial,
                error = error,
                onClearError = vm::clearError,
                onSave = { tag -> vm.save(tag) { editor = null } },
                onDismiss = {
                    vm.clearError()
                    editor = null
                },
            )
        }

        pendingDelete?.let { tag ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text(stringResource(R.string.tagset_delete)) },
                text = { Text(stringResource(R.string.tagset_delete_confirm, tag.name)) },
                confirmButton = {
                    TextButton(onClick = {
                        vm.delete(tag.id)
                        pendingDelete = null
                    }) { Text(stringResource(R.string.tagset_delete)) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.tagset_cancel)) }
                },
            )
        }
    }
}

@Composable
private fun TagEditorDialog(
    initial: Tag,
    error: String?,
    onClearError: () -> Unit,
    onSave: (Tag) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    var description by rememberSaveable(initial.id) { mutableStateOf(initial.description) }
    var color by rememberSaveable(initial.id) { mutableStateOf(initial.color) }
    val descriptionHint = stringResource(R.string.tagset_description_hint)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial.id == 0L) R.string.tagset_add else R.string.tagset_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        onClearError()
                    },
                    label = { Text(stringResource(R.string.tagset_name_label)) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.tagset_description_label)) },
                    supportingText = { Text(descriptionHint) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.tagset_color_label),
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TAG_PALETTE.forEach { argb ->
                        val selected = argb == color
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .then(
                                    if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier,
                                )
                                .selectable(selected = selected, role = Role.RadioButton, onClick = { color = argb }),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(Tag(id = initial.id, name = name, color = color, description = description))
            }) { Text(stringResource(R.string.tagset_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.tagset_cancel)) }
        },
    )
}
