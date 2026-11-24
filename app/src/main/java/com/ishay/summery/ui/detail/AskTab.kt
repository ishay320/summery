package com.ishay.summery.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.ChatMessage

@Composable
fun AskTab(
    chat: ChatState,
    hasTranscript: Boolean,
    onAsk: (String) -> Unit,
    onRetry: () -> Unit,
    onClear: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val decisions = stringResource(R.string.detail_ask_suggest_decisions)
    val actions = stringResource(R.string.detail_ask_suggest_actions)
    val whoPrefix = stringResource(R.string.detail_ask_suggest_who_prefix)
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val statusItems = (if (chat.waiting) 1 else 0) + (if (chat.failed) 1 else 0)

    LaunchedEffect(chat.messages.size, chat.waiting, chat.failed) {
        val total = chat.messages.size + statusItems + 1
        if (chat.messages.isNotEmpty()) listState.animateScrollToItem(total - 1)
    }

    fun send(text: String) {
        if (text.isBlank() || chat.waiting || !hasTranscript) return
        input = ""
        onAsk(text)
    }

    Column(modifier.imePadding()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.detail_ask_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (chat.messages.isNotEmpty()) {
                        TextButton(onClick = onClear) { Text(stringResource(R.string.detail_ask_clear)) }
                    }
                }
            }
            if (chat.messages.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuggestionChip(
                            onClick = { send(decisions) },
                            enabled = hasTranscript,
                            label = { Text(decisions) },
                        )
                        SuggestionChip(
                            onClick = { send(actions) },
                            enabled = hasTranscript,
                            label = { Text(actions) },
                        )
                        SuggestionChip(
                            onClick = { input = whoPrefix },
                            enabled = hasTranscript,
                            label = { Text(stringResource(R.string.detail_ask_suggest_who)) },
                        )
                    }
                }
            }
            itemsIndexed(chat.messages) { _, message -> MessageBubble(message, onSeek) }
            if (chat.waiting) {
                item {
                    Bubble(fromUser = false) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.detail_ask_thinking), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            if (chat.failed) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = chat.error?.takeIf { it.isNotBlank() } ?: stringResource(R.string.detail_unknown_error),
                                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                            )
                            TextButton(onClick = onRetry) { Text(stringResource(R.string.detail_retry)) }
                        }
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                enabled = hasTranscript,
                maxLines = 4,
                placeholder = {
                    Text(stringResource(if (hasTranscript) R.string.detail_ask_hint else R.string.detail_ask_not_ready))
                },
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { send(input) },
                enabled = hasTranscript && !chat.waiting && input.isNotBlank(),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.detail_ask_send))
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, onSeek: (Long) -> Unit) {
    Bubble(fromUser = message.fromUser) {
        if (message.fromUser) {
            SelectionContainer {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                )
            }
        } else {
            MarkdownView(message.text, onTimestampClick = onSeek)
        }
    }
}

@Composable
private fun Bubble(fromUser: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            color = if (fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 340.dp),
        ) {
            Box(Modifier.padding(12.dp)) { content() }
        }
    }
}
