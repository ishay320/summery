package com.ishay.summery.ui.library.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.LiveTranscriptState

private const val MAX_FINISHED_LINES = 6

private data class LiveParagraph(val text: String, val partial: Boolean)

/**
 * Live transcript under the timer. [finishing] is true once recording has stopped but the live
 * transcriber is still active (it is flushing the last window).
 */
@Composable
fun LiveTranscriptPanel(live: LiveTranscriptState, finishing: Boolean, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val paragraphs = remember(live.lines, live.partial, live.speakerNames) {
        buildList {
            live.lines.takeLast(MAX_FINISHED_LINES).forEach { line ->
                val speaker = line.speaker?.let { id ->
                    live.speakerNames[id] ?: context.getString(R.string.detail_speaker_default, id + 1)
                }
                val prefix = if (speaker == null) "" else "$speaker: "
                add(LiveParagraph("[${formatDuration(line.startMs)}] $prefix${line.text.trim()}", false))
            }
            if (live.partial.isNotBlank()) add(LiveParagraph(live.partial.trim(), true))
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        onClickLabel = stringResource(
                            if (expanded) R.string.lib_live_collapse else R.string.lib_live_expand,
                        ),
                        role = Role.Button,
                    ) { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(
                            if (finishing) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error,
                            CircleShape,
                        ),
                )
                Text(
                    text = stringResource(R.string.lib_live_badge),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (finishing) {
                    Text(
                        text = stringResource(R.string.lib_live_finishing),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Box(modifier = Modifier.weight(1f))
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (paragraphs.isEmpty()) {
                Text(
                    text = stringResource(R.string.lib_live_listening),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                )
            } else if (expanded) {
                val listState = rememberLazyListState()
                LaunchedEffect(paragraphs) { listState.animateScrollToItem(paragraphs.lastIndex) }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.heightIn(max = 180.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    itemsIndexed(paragraphs) { _, p -> ParagraphText(p, maxLines = Int.MAX_VALUE) }
                }
            } else {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    paragraphs.takeLast(2).forEach { ParagraphText(it, maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun ParagraphText(paragraph: LiveParagraph, maxLines: Int) {
    Text(
        text = paragraph.text,
        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
        color = if (paragraph.partial) {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
}
