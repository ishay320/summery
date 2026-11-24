package com.ishay.summery.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val INDENT_STEP_SP = 18
private const val BULLET_HANG_SP = 16
private const val NUMBER_HANG_SP = 24

@Composable
fun MarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    onTimestampClick: ((Long) -> Unit)? = null,
) {
    val blocks = remember(markdown) { renderMarkdown(markdown) }
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    val linkColor = MaterialTheme.colorScheme.primary
    val body = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content)

    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            for (block in blocks) {
                when (block) {
                    is MdBlock.Heading -> Text(
                        text = toAnnotated(block.runs, codeBackground, linkColor, onTimestampClick),
                        style = headingStyle(block.level).copy(textDirection = TextDirection.Content),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (block.level <= 2) 8.dp else 4.dp),
                    )

                    is MdBlock.Paragraph -> Text(
                        text = toAnnotated(block.runs, codeBackground, linkColor, onTimestampClick),
                        style = body,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    is MdBlock.ListItem -> {
                        val marker = when {
                            block.checked == true -> "\u2611\u00A0"
                            block.checked == false -> "\u2610\u00A0"
                            block.number != null -> block.number + "\u00A0"
                            else -> "\u2022\u00A0"
                        }
                        val hang = if (block.number != null) NUMBER_HANG_SP else BULLET_HANG_SP
                        val first = block.indent * INDENT_STEP_SP
                        val text = buildAnnotatedString {
                            append(marker)
                            append(toAnnotated(block.runs, codeBackground, linkColor, onTimestampClick))
                        }
                        Text(
                            text = text,
                            style = body.copy(
                                textIndent = TextIndent(
                                    firstLine = first.sp,
                                    restLine = (first + hang).sp,
                                ),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is MdBlock.Quote -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)),
                        )
                        Text(
                            text = toAnnotated(block.runs, codeBackground, linkColor, onTimestampClick),
                            style = body.copy(
                                fontStyle = FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    is MdBlock.CodeBlock -> Surface(
                        color = codeBackground,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = block.text,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                textDirection = TextDirection.Ltr,
                            ),
                            modifier = Modifier.padding(PaddingValues(10.dp)),
                        )
                    }

                    MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun headingStyle(level: Int): TextStyle = when (level) {
    1 -> MaterialTheme.typography.headlineSmall
    2 -> MaterialTheme.typography.titleLarge
    3 -> MaterialTheme.typography.titleMedium
    else -> MaterialTheme.typography.titleSmall
}.copy(fontWeight = FontWeight.Bold)

private val TIMESTAMP = Regex("""\[(\d{1,2}(?::\d{2}){1,2})(?:\s*[-\u2013]\s*\d{1,2}(?::\d{2}){1,2})?]""")

private fun timestampToMs(text: String): Long =
    text.split(':').fold(0L) { acc, part -> acc * 60 + part.toLong() } * 1000

private fun toAnnotated(
    runs: List<MdRun>,
    codeBackground: Color,
    linkColor: Color,
    onTimestampClick: ((Long) -> Unit)?,
): AnnotatedString = buildAnnotatedString {
    for (run in runs) {
        val style = SpanStyle(
            fontWeight = if (run.bold) FontWeight.Bold else null,
            fontStyle = if (run.italic) FontStyle.Italic else null,
            fontFamily = if (run.code) FontFamily.Monospace else null,
            background = if (run.code) codeBackground else Color.Unspecified,
        )
        withStyle(style) {
            var from = 0
            if (onTimestampClick != null && !run.code) {
                for (match in TIMESTAMP.findAll(run.text)) {
                    append(run.text.substring(from, match.range.first))
                    val ms = timestampToMs(match.groupValues[1])
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = match.value,
                            styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                            linkInteractionListener = { onTimestampClick(ms) },
                        ),
                    ) { append(match.value) }
                    from = match.range.last + 1
                }
            }
            append(run.text.substring(from))
        }
    }
}
