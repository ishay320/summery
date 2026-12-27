package com.ishay.summery.ui.library.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ishay.summery.R
import com.ishay.summery.ui.library.PersonGroup
import com.ishay.summery.domain.Digest
import com.ishay.summery.domain.DigestKind
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class LibraryView { DATE, PERSON }

enum class DigestButtonState { SUMMARIZE, VIEW, RUNNING }

fun digestButtonStateOf(digest: Digest?): DigestButtonState = when {
    digest?.running == true -> DigestButtonState.RUNNING
    digest?.result != null || digest?.pending != null -> DigestButtonState.VIEW
    else -> DigestButtonState.SUMMARIZE
}

@Composable
fun DigestButton(state: DigestButtonState, onClick: () -> Unit) {
    // Outlined in every state: a tonal fill is the person card's own color, so the button would disappear on it.
    OutlinedButton(onClick = onClick) {
        Text(
            stringResource(
                when (state) {
                    DigestButtonState.SUMMARIZE -> R.string.digest_button_summarize
                    DigestButtonState.VIEW -> R.string.digest_button_view
                    DigestButtonState.RUNNING -> R.string.digest_button_running
                },
            ),
        )
    }
}

/** Calendar day in the device zone as year * 1000 + day-of-year; equal for recordings started the same day. */
fun dayKeyOf(epochMs: Long): Long {
    val c = Calendar.getInstance().apply { timeInMillis = epochMs }
    return c.get(Calendar.YEAR) * 1000L + c.get(Calendar.DAY_OF_YEAR)
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 8.dp),
    )
}

@Composable
fun DayHeader(startMs: Long, modifier: Modifier = Modifier, trailing: @Composable () -> Unit) {
    val now = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    val key = dayKeyOf(startMs)
    val label = when (key) {
        dayKeyOf(now.timeInMillis) -> stringResource(R.string.order_today)
        dayKeyOf(yesterday.timeInMillis) -> stringResource(R.string.order_yesterday)
        else -> {
            val sameYear = key / 1000 == now.get(Calendar.YEAR).toLong()
            SimpleDateFormat(if (sameYear) "EEE dd/MM" else "EEE dd/MM/yyyy", Locale.getDefault()).format(Date(startMs))
        }
    }
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionHeader(label, Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun PersonHeader(
    person: PersonGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val newest = person.entries.first()
    val total = person.entries.sumOf { it.recording.durationMs }
    val count = context.resources.getQuantityString(
        R.plurals.order_recording_count,
        person.entries.size,
        person.entries.size,
    )
    Card(
        modifier = modifier.fillMaxWidth().clickable(onClick = onToggle),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = person.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                )
            }
            person.voiceAlias?.let {
                Text(
                    text = stringResource(R.string.order_voice_alias, it),
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = listOf(
                    count,
                    stringResource(R.string.order_last_date, formatDate(context, newest.startMs)),
                    formatDuration(total),
                ).joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            action()
        }
    }
}
