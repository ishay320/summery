package com.ishay.summery.ui.detail

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.ishay.summery.domain.Segment
import java.util.Locale

/** mm:ss, or h:mm:ss when [withHours]. */
fun formatTimestamp(ms: Long, withHours: Boolean = false): String {
    val totalSeconds = (ms.coerceAtLeast(0) / 1000)
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (withHours || hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

fun formatUsd(costUsd: Double): String = String.format(Locale.US, "$%.3f", costUsd)

fun formatCount(value: Long): String = String.format(Locale.US, "%,d", value)

/** Index of the segment containing [positionMs] (last segment starting at or before it), or -1. */
fun activeSegmentIndex(segments: List<Segment>, positionMs: Long): Int {
    var lo = 0
    var hi = segments.lastIndex
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (segments[mid].startMs <= positionMs) {
            found = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return found
}

fun highlightMatches(text: String, query: String, background: Color): AnnotatedString {
    if (query.isBlank()) return AnnotatedString(text)
    return buildAnnotatedString {
        var from = 0
        while (true) {
            val hit = text.indexOf(query, from, ignoreCase = true)
            if (hit < 0) break
            append(text.substring(from, hit))
            withStyle(SpanStyle(background = background)) { append(text.substring(hit, hit + query.length)) }
            from = hit + query.length
        }
        append(text.substring(from))
    }
}
