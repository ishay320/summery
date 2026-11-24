package com.ishay.summery.ui.detail

/** Inline run with uniform styling. Pure data so the parser is testable on the JVM. */
data class MdRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
)

sealed interface MdBlock {
    data class Heading(val level: Int, val runs: List<MdRun>) : MdBlock

    data class Paragraph(val runs: List<MdRun>) : MdBlock

    /** [number] is the source marker for ordered items ("1."), null for bullets. [checked] non-null for task items. */
    data class ListItem(
        val indent: Int,
        val number: String?,
        val checked: Boolean?,
        val runs: List<MdRun>,
    ) : MdBlock

    data class Quote(val runs: List<MdRun>) : MdBlock

    data class CodeBlock(val text: String) : MdBlock

    data object Rule : MdBlock
}

private val HEADING = Regex("""^(#{1,6})\s+(.*?)(?:\s+#+)?\s*$""")
private val RULE = Regex("""^([-*_])(?:\s*\1){2,}$""")
private val LIST = Regex("""^(\s*)(?:[-*+]|(\d+[.)]))\s+(.*)$""")
private val CHECKBOX = Regex("""^\[( |x|X)]\s+(.*)$""")
private val TABLE_SEPARATOR = Regex("""^\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?$""")
private const val ESCAPABLE = "\\`*_[]()#+-.!>|"

private enum class Buffer { PARAGRAPH, QUOTE }

fun renderMarkdown(text: String): List<MdBlock> {
    val blocks = ArrayList<MdBlock>()
    val buffer = StringBuilder()
    var bufferKind: Buffer? = null
    val listStack = ArrayList<Int>()
    val code = ArrayList<String>()
    var inCode = false

    fun flush() {
        val kind = bufferKind ?: return
        val runs = parseInline(buffer.toString())
        blocks += if (kind == Buffer.QUOTE) MdBlock.Quote(runs) else MdBlock.Paragraph(runs)
        buffer.setLength(0)
        bufferKind = null
    }

    fun append(kind: Buffer, content: String) {
        if (bufferKind != kind) flush()
        bufferKind = kind
        if (buffer.isNotEmpty()) buffer.append(' ')
        buffer.append(content.trim())
    }

    for (raw in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
        val line = raw.trimEnd()
        val trimmed = line.trim()

        if (inCode) {
            if (trimmed.startsWith("```")) {
                blocks += MdBlock.CodeBlock(code.joinToString("\n"))
                code.clear()
                inCode = false
            } else {
                code += line
            }
            continue
        }

        if (trimmed.startsWith("```")) {
            flush()
            listStack.clear()
            inCode = true
            continue
        }
        if (trimmed.isEmpty()) {
            flush()
            continue
        }

        val heading = HEADING.matchEntire(trimmed)
        if (heading != null) {
            flush()
            listStack.clear()
            blocks += MdBlock.Heading(heading.groupValues[1].length, parseInline(heading.groupValues[2]))
            continue
        }
        if (RULE.matches(trimmed)) {
            flush()
            listStack.clear()
            blocks += MdBlock.Rule
            continue
        }
        if (trimmed.startsWith(">")) {
            val content = trimmed.removePrefix(">").trim()
            if (content.isEmpty()) flush() else append(Buffer.QUOTE, content)
            continue
        }

        val list = LIST.matchEntire(line)
        if (list != null) {
            flush()
            val width = indentWidth(list.groupValues[1])
            while (listStack.isNotEmpty() && listStack.last() > width) listStack.removeAt(listStack.lastIndex)
            if (listStack.isEmpty() || listStack.last() < width) listStack += width
            var content = list.groupValues[3]
            var checked: Boolean? = null
            val box = CHECKBOX.matchEntire(content)
            if (box != null) {
                checked = box.groupValues[1] != " "
                content = box.groupValues[2]
            }
            val number = list.groupValues[2].ifEmpty { null }
            blocks += MdBlock.ListItem(listStack.size - 1, number, checked, parseInline(content))
            continue
        }

        if (trimmed.startsWith("|")) {
            flush()
            listStack.clear()
            if (!TABLE_SEPARATOR.matches(trimmed)) {
                val cells = trimmed.trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }
                if (cells.isNotEmpty()) blocks += MdBlock.Paragraph(parseInline(cells.joinToString("  |  ")))
            }
            continue
        }

        val last = blocks.lastOrNull()
        if (bufferKind == null && last is MdBlock.ListItem && raw.first().isWhitespace()) {
            blocks[blocks.lastIndex] = last.copy(runs = last.runs + parseInline(" " + trimmed))
            continue
        }
        listStack.clear()
        append(Buffer.PARAGRAPH, trimmed)
    }

    if (inCode) blocks += MdBlock.CodeBlock(code.joinToString("\n"))
    flush()
    return blocks
}

private fun indentWidth(whitespace: String): Int = whitespace.fold(0) { acc, ch -> acc + if (ch == '\t') 4 else 1 }

/** Parses **bold**, *italic*, __bold__, _italic_, `code` and [label](url) into styled runs. */
fun parseInline(src: String): List<MdRun> {
    val out = ArrayList<MdRun>()
    val sb = StringBuilder()
    var bold = false
    var italic = false

    fun flush() {
        if (sb.isNotEmpty()) {
            out += MdRun(sb.toString(), bold, italic)
            sb.setLength(0)
        }
    }

    var i = 0
    while (i < src.length) {
        val c = src[i]
        if (c == '\\' && i + 1 < src.length && src[i + 1] in ESCAPABLE) {
            sb.append(src[i + 1])
            i += 2
            continue
        }
        if (c == '`') {
            val end = src.indexOf('`', i + 1)
            if (end > i + 1) {
                flush()
                out += MdRun(src.substring(i + 1, end), bold, italic, code = true)
                i = end + 1
            } else {
                sb.append(c)
                i++
            }
            continue
        }
        if (c == '[') {
            val mid = src.indexOf("](", i + 1)
            val end = if (mid > i) src.indexOf(')', mid + 2) else -1
            if (mid > i && end > mid && src.indexOf('[', i + 1).let { it < 0 || it > mid }) {
                val label = src.substring(i + 1, mid)
                val url = src.substring(mid + 2, end)
                sb.append(if (label == url || url.isBlank()) label else "$label ($url)")
                i = end + 1
            } else {
                sb.append(c)
                i++
            }
            continue
        }
        if (c == '*' || c == '_') {
            val double = i + 1 < src.length && src[i + 1] == c
            val len = if (double) 2 else 1
            val marker = c.toString().repeat(len)
            val active = if (double) bold else italic
            val prev = if (i > 0) src[i - 1] else ' '
            val next = if (i + len < src.length) src[i + len] else ' '
            val intraword = c == '_'
            val canClose = active && !prev.isWhitespace() && (!intraword || !next.isLetterOrDigit())
            val canOpen = !active && !next.isWhitespace() &&
                (!intraword || !prev.isLetterOrDigit()) &&
                src.indexOf(marker, i + len) >= 0
            if (canClose || canOpen) {
                flush()
                if (double) bold = !bold else italic = !italic
            } else {
                sb.append(marker)
            }
            i += len
            continue
        }
        sb.append(c)
        i++
    }
    flush()
    return out
}
