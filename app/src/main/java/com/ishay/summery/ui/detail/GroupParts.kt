package com.ishay.summery.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.domain.Recording
import com.ishay.summery.domain.Segment

/**
 * Where each part's transcript starts: pairs of (index of its first segment, part position in [parts]).
 * A part whose own segments are empty shares its start with the next part, so both headers show together.
 */
fun partHeaderStarts(segments: List<Segment>, parts: List<Recording>): List<Pair<Int, Int>> {
    var offsetMs = 0L
    val starts = ArrayList<Pair<Int, Int>>(parts.size)
    parts.forEachIndexed { number, part ->
        val first = segments.indexOfFirst { it.startMs >= offsetMs }
        if (first >= 0) starts += first to number
        offsetMs += part.durationMs
    }
    return starts
}

/** Collapsible list of a group's parts above the tabs. Tapping a part opens it; X removes it from the group. */
@Composable
fun GroupParts(
    parts: List<Recording>,
    onOpen: (Long) -> Unit,
    onRemove: (Recording) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.mergedet_parts_title, parts.size),
                style = MaterialTheme.typography.labelSmall,
                color = muted,
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) R.string.mergedet_parts_collapse else R.string.mergedet_parts_expand,
                ),
                tint = muted,
                modifier = Modifier.padding(start = 4.dp).size(16.dp),
            )
        }
        if (expanded) {
            parts.forEach { part ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(part.id) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = part.title,
                            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formatTimestamp(part.durationMs, part.durationMs >= 3_600_000),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onRemove(part) }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.mergedet_part_remove))
                    }
                }
            }
        }
    }
}

/** Header row above a part's transcript inside a group. */
@Composable
fun PartHeader(number: Int, title: String, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.mergedet_part_header, number, title),
        style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}
