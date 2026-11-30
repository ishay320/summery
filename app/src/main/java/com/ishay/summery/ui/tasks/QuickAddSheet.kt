package com.ishay.summery.ui.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.ishay.summery.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    onAdd: (String) -> Unit,
    onMoreDetails: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val submit = {
        val title = text.trim()
        if (title.isNotEmpty()) {
            onAdd(title)
            onDismiss()
        }
    }
    val moreDetails = {
        onMoreDetails(text.trim())
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        // Inside the sheet: the focusRequester modifier is only attached once the sheet's content is composed.
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        Column(
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.taskui_quick_add_title),
                style = MaterialTheme.typography.titleLarge,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                label = { Text(stringResource(R.string.taskui_quick_add_label)) },
                placeholder = { Text(stringResource(R.string.taskui_quick_add_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = moreDetails) { Text(stringResource(R.string.taskui_more_details)) }
                Row {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.taskui_cancel)) }
                    TextButton(onClick = submit, enabled = text.isNotBlank()) {
                        Text(stringResource(R.string.taskui_add))
                    }
                }
            }
        }
    }
}
