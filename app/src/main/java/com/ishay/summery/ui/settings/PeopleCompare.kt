package com.ishay.summery.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ishay.summery.R
import com.ishay.summery.domain.SpeakerPersonDetail

/** Most people the comparison shows (by speech time); the rest are left out. */
internal const val MAX_COMPARED_PEOPLE = 12

private val HeatLow = Color(0xFF66BB6A)
private val HeatMid = Color(0xFFFFCA28)
private val HeatHigh = Color(0xFFEF5350)
private val OnRisk = Color(0xFF1C1B1F)

/** Cell colour of a similarity: green up to the MEDIUM threshold, amber up to HIGH, red above. */
internal fun heatColor(sim: Float): Color {
    val s = sim.coerceIn(0f, 1f)
    return when {
        s < VoiceMap.MEDIUM_FROM -> lerp(HeatLow, HeatMid, s / VoiceMap.MEDIUM_FROM)
        s < VoiceMap.HIGH_FROM ->
            lerp(HeatMid, HeatHigh, (s - VoiceMap.MEDIUM_FROM) / (VoiceMap.HIGH_FROM - VoiceMap.MEDIUM_FROM))
        else -> HeatHigh
    }
}

/** Similarity as a whole percent, truncated so the shown value agrees with [VoiceMap.risk]. */
internal fun percentText(sim: Float): String = "${(sim * 100).toInt()}%"

internal fun riskColor(risk: SimilarityRisk): Color = when (risk) {
    SimilarityRisk.LOW -> HeatLow
    SimilarityRisk.MEDIUM -> HeatMid
    SimilarityRisk.HIGH -> HeatHigh
}

@Composable
internal fun RiskChip(risk: SimilarityRisk) {
    val label = stringResource(
        when (risk) {
            SimilarityRisk.LOW -> R.string.ppl_ui_risk_low
            SimilarityRisk.MEDIUM -> R.string.ppl_ui_risk_medium
            SimilarityRisk.HIGH -> R.string.ppl_ui_risk_high
        },
    )
    Surface(shape = RoundedCornerShape(50), color = riskColor(risk)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = OnRisk,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/** Full-screen comparison of [personIds] (already ordered by speech time, most first). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleCompareDialog(
    personIds: List<Long>,
    loadDetails: suspend (List<Long>) -> List<SpeakerPersonDetail>,
    onDismiss: () -> Unit,
) {
    val shown = personIds.take(MAX_COMPARED_PEOPLE)
    val loaded by produceState<List<SpeakerPersonDetail>?>(null, shown) { value = loadDetails(shown) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(R.string.ppl_ui_compare_title)) },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.ppl_ui_close))
                            }
                        },
                    )
                },
            ) { padding ->
                val list = loaded
                if (list == null) {
                    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    CompareContent(
                        people = list,
                        total = personIds.size,
                        modifier = Modifier.fillMaxSize().padding(padding),
                    )
                }
            }
        }
    }
}

@Composable
private fun CompareContent(people: List<SpeakerPersonDetail>, total: Int, modifier: Modifier) {
    val names = people.map { it.person.name }
    val matrix = remember(people) { VoiceMap.matrix(people.map { it.voices }) }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (total > people.size) {
            Text(
                stringResource(R.string.ppl_ui_capped, people.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionTitle(stringResource(R.string.ppl_ui_heat_title))
        Text(
            stringResource(R.string.ppl_ui_heat_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SimilarityHeatmap(names, matrix)
        RiskLegend()

        SectionTitle(stringResource(R.string.ppl_ui_map_title))
        Text(
            stringResource(R.string.ppl_ui_map_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        VoiceScatter(people)

        SectionTitle(stringResource(R.string.ppl_ui_pairs_title))
        SimilarPairs(names, matrix)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

/** N x N grid of similarity cells with names on both axes; scrolls horizontally when N > 6. Always laid out left to right. */
@Composable
private fun SimilarityHeatmap(names: List<String>, matrix: Array<FloatArray>) {
    val n = names.size
    val labelWidth = 96.dp
    val labelStyle = MaterialTheme.typography.labelMedium
    val textMeasurer = rememberTextMeasurer()
    val scroll = rememberScrollState()
    val diagonal = MaterialTheme.colorScheme.surfaceVariant
    val cellTextStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = ((maxWidth - labelWidth) / n).coerceIn(44.dp, 64.dp)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(if (n > 6) Modifier.horizontalScroll(scroll) else Modifier) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Spacer(Modifier.width(labelWidth))
                    names.forEach { name ->
                        Text(
                            name,
                            modifier = Modifier.width(cell),
                            style = labelStyle,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row {
                    Column {
                        names.forEach { name ->
                            Box(Modifier.width(labelWidth).height(cell), contentAlignment = Alignment.CenterEnd) {
                                Text(
                                    name,
                                    style = labelStyle,
                                    textAlign = TextAlign.End,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Canvas(Modifier.size(cell * n)) {
                        val c = cell.toPx()
                        val gap = 2.dp.toPx()
                        val radius = CornerRadius(6.dp.toPx())
                        for (i in 0 until n) for (j in 0 until n) {
                            val left = j * c
                            val top = i * c
                            val sim = matrix[i][j]
                            val color = if (i == j) diagonal else heatColor(sim)
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(left + gap, top + gap),
                                size = Size(c - 2 * gap, c - 2 * gap),
                                cornerRadius = radius,
                            )
                            val layout = textMeasurer.measure(
                                percentText(sim),
                                style = cellTextStyle.copy(color = if (color.luminance() > 0.5f) OnRisk else Color.White),
                            )
                            drawText(
                                layout,
                                topLeft = Offset(left + (c - layout.size.width) / 2f, top + (c - layout.size.height) / 2f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RiskLegend() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(HeatLow, stringResource(R.string.ppl_ui_legend_low))
        LegendItem(HeatMid, stringResource(R.string.ppl_ui_legend_medium))
        LegendItem(HeatHigh, stringResource(R.string.ppl_ui_legend_high))
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

/** One dot per saved voice of every compared person, placed by [VoiceMap.pca2d]. */
private class MapPoint(val person: Int, val x: Float, val y: Float, val seconds: Double)

@Composable
private fun VoiceScatter(people: List<SpeakerPersonDetail>) {
    val colors = personPalette()
    val points = remember(people) {
        val flat = people.flatMapIndexed { p, d ->
            d.voices.mapIndexed { v, vec -> Triple(p, vec, d.voiceSeconds.getOrElse(v) { 0.0 }) }
        }
        val xy = VoiceMap.pca2d(flat.map { it.second })
        flat.mapIndexed { i, (p, _, sec) -> MapPoint(p, xy[i].first, xy[i].second, sec) }
    }
    val centres = remember(points, people) {
        people.indices.map { p ->
            val group = points.filter { it.person == p }
            if (group.isEmpty()) null
            else group.map { it.x }.average().toFloat() to group.map { it.y }.average().toFloat()
        }
    }
    val maxSeconds = points.maxOfOrNull { it.seconds } ?: 0.0
    val frame = MaterialTheme.colorScheme.outlineVariant
    val labelStyle = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val textMeasurer = rememberTextMeasurer()

    Canvas(Modifier.fillMaxWidth().height(300.dp)) {
        val pad = 24.dp.toPx()
        val w = size.width - 2 * pad
        val h = size.height - 2 * pad
        fun px(x: Float) = pad + (x + 1f) / 2f * w
        fun py(y: Float) = pad + (1f - (y + 1f) / 2f) * h

        drawRect(frame, topLeft = Offset(pad, pad), size = Size(w, h), style = Stroke(width = 1.dp.toPx()))
        points.forEach { p ->
            val share = if (maxSeconds > 0) (p.seconds / maxSeconds).toFloat() else 0f
            drawCircle(
                color = colors[p.person % colors.size].copy(alpha = 0.85f),
                radius = 5.dp.toPx() + 7.dp.toPx() * share,
                center = Offset(px(p.x), py(p.y)),
            )
        }
        centres.forEachIndexed { i, c ->
            if (c != null) {
                val layout = textMeasurer.measure(people[i].person.name, style = labelStyle)
                drawText(
                    layout,
                    topLeft = Offset(px(c.first) + 8.dp.toPx(), py(c.second) - layout.size.height / 2f),
                )
            }
        }
    }
}

@Composable
private fun SimilarPairs(names: List<String>, matrix: Array<FloatArray>) {
    val pairs = remember(matrix) {
        buildList {
            for (i in names.indices) for (j in i + 1 until names.size) add(Triple(i, j, matrix[i][j]))
        }.sortedByDescending { it.third }
    }
    pairs.forEach { (i, j, sim) ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${names[i]} · ${names[j]}",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                percentText(sim),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(8.dp))
            RiskChip(VoiceMap.risk(sim))
        }
        HorizontalDivider()
    }
}

/** Distinct colours per person: theme colours first, then a few fixed hues. */
@Composable
private fun personPalette(): List<Color> {
    val cs = MaterialTheme.colorScheme
    return listOf(
        cs.primary, cs.tertiary, cs.error, cs.secondary,
        Color(0xFF26A69A), Color(0xFFAB47BC), Color(0xFF8D6E63), Color(0xFF42A5F5),
        Color(0xFFFF7043), Color(0xFF9CCC65), Color(0xFF5C6BC0), Color(0xFFEC407A),
    )
}
