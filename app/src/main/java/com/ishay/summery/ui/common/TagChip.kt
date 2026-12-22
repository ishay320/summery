package com.ishay.summery.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ishay.summery.domain.Tag

/** Colors offered when creating a tag. ARGB ints. Not red/green: those already mean failed/done in the status chips. */
val TAG_PALETTE: List<Int> = listOf(
    0xFF1E88E5.toInt(), // blue
    0xFF8E24AA.toInt(), // purple
    0xFFF4511E.toInt(), // orange
    0xFF00897B.toInt(), // teal
    0xFFC0A000.toInt(), // amber
    0xFF6D4C41.toInt(), // brown
    0xFFD81B60.toInt(), // pink
    0xFF546E7A.toInt(), // blue grey
)

/**
 * Small colored badge for a [Tag]. [selected] = filled with the tag color (an active filter); otherwise tinted with a colored border.
 * [onClick] null = not clickable. Works in dark and light themes (text is the theme's onSurface on a low-alpha tint, or white on a fill).
 */
@Composable
fun TagChip(
    tag: Tag,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val base = Color(tag.color)
    val shape = CircleShape
    val clickable = if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier
    Surface(
        modifier = modifier.then(clickable),
        shape = shape,
        color = if (selected) base else base.copy(alpha = 0.16f),
        contentColor = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, base.copy(alpha = if (selected) 1f else 0.6f)),
    ) {
        Row(
            modifier = Modifier.padding(PaddingValues(horizontal = 8.dp, vertical = 2.dp)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!selected) Box(Modifier.size(8.dp).clip(CircleShape).background(base))
            Text(
                text = tag.name,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
