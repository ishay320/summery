package com.ishay.summery.pipeline

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Minimal Word (.docx) writer for the exported Markdown: headings, bullets, numbered lines, checkboxes, quotes,
 * rules, bold/italic/code. Paragraphs containing Hebrew/Arabic are written right-to-left (bidi + rtl runs).
 * No dependencies: a .docx is a zip of a few XML files.
 */
object DocxBuilder {

    fun build(markdown: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.put("[Content_Types].xml", CONTENT_TYPES)
            zip.put("_rels/.rels", ROOT_RELS)
            zip.put("word/_rels/document.xml.rels", DOC_RELS)
            zip.put("word/styles.xml", STYLES)
            zip.put("word/document.xml", document(markdown))
        }
        return out.toByteArray()
    }

    internal fun document(markdown: String): String = buildString {
        append(XML_HEADER)
        append("<w:document xmlns:w=\"$W_NS\"><w:body>")
        for (raw in markdown.lines()) append(block(raw))
        append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr>")
        append("</w:body></w:document>")
    }

    private val HEADING = Regex("^(#{1,3})\\s+(.*)$")
    private val CHECK = Regex("^(\\s*)[-*]\\s+\\[( |x|X)]\\s+(.*)$")
    private val BULLET = Regex("^(\\s*)[-*]\\s+(.*)$")
    private val NUMBERED = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")

    private fun block(raw: String): String {
        val line = raw.trimEnd()
        if (line.isBlank()) return ""
        HEADING.matchEntire(line)?.let { return para(it.groupValues[2], style = "Heading${it.groupValues[1].length}") }
        if (RULE.matches(line)) return "<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"1\" w:color=\"999999\"/></w:pBdr></w:pPr></w:p>"
        CHECK.matchEntire(line)?.let {
            val box = if (it.groupValues[2] == " ") "☐ " else "☑ "
            return para(box + it.groupValues[3], indent = 360 + it.groupValues[1].length * 180, hanging = 360)
        }
        BULLET.matchEntire(line)?.let {
            return para("• " + it.groupValues[2], indent = 360 + it.groupValues[1].length * 180, hanging = 360)
        }
        NUMBERED.matchEntire(line)?.let {
            return para(it.groupValues[2] + ". " + it.groupValues[3], indent = 360 + it.groupValues[1].length * 180, hanging = 360)
        }
        if (line.startsWith(">")) return para(line.removePrefix(">").trim(), indent = 360, italicAll = true)
        return para(line)
    }

    private fun para(text: String, style: String? = null, indent: Int = 0, hanging: Int = 0, italicAll: Boolean = false): String {
        val rtl = isRtl(text)
        val ppr = buildString {
            if (style != null) append("<w:pStyle w:val=\"$style\"/>")
            if (rtl) append("<w:bidi/>")
            if (indent > 0) {
                // In RTL paragraphs start/end swap, so w:start/w:end indentation is logical for both directions.
                append("<w:ind w:start=\"$indent\"")
                if (hanging > 0) append(" w:hanging=\"$hanging\"")
                append("/>")
            }
        }
        return "<w:p>" + (if (ppr.isNotEmpty()) "<w:pPr>$ppr</w:pPr>" else "") +
            runs(text, rtl, italicAll) + "</w:p>"
    }

    private data class Span(val text: String, val bold: Boolean, val italic: Boolean, val code: Boolean)

    private fun spans(text: String): List<Span> {
        val out = ArrayList<Span>()
        var bold = false
        var italic = false
        var code = false
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) out += Span(buf.toString(), bold, italic, code)
            buf.setLength(0)
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '`' -> { flush(); code = !code; i++ }
                !code && text.startsWith("**", i) -> { flush(); bold = !bold; i += 2 }
                !code && text.startsWith("__", i) -> { flush(); bold = !bold; i += 2 }
                !code && c == '*' && isEmphasisEdge(text, i) -> { flush(); italic = !italic; i++ }
                else -> { buf.append(c); i++ }
            }
        }
        flush()
        return out
    }

    /** A lone `*` toggles italics only when glued to a word on one side (not "2 * 3"). */
    private fun isEmphasisEdge(text: String, i: Int): Boolean {
        val before = text.getOrNull(i - 1)
        val after = text.getOrNull(i + 1)
        val opening = (before == null || before.isWhitespace()) && after != null && !after.isWhitespace()
        val closing = before != null && !before.isWhitespace() && (after == null || after.isWhitespace() || !after.isLetterOrDigit())
        return opening || closing
    }

    private fun runs(text: String, rtl: Boolean, italicAll: Boolean): String = buildString {
        for (s in spans(text)) {
            val rpr = buildString {
                if (s.code) append("<w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/>")
                if (s.bold) append("<w:b/><w:bCs/>")
                if (s.italic || italicAll) append("<w:i/><w:iCs/>")
                if (rtl) append("<w:rtl/>")
            }
            append("<w:r>")
            if (rpr.isNotEmpty()) append("<w:rPr>$rpr</w:rPr>")
            append("<w:t xml:space=\"preserve\">").append(escape(s.text)).append("</w:t></w:r>")
        }
    }

    /** Paragraph direction by first strong character, like the Unicode bidi algorithm's default. */
    internal fun isRtl(text: String): Boolean {
        for (ch in text) {
            if (ch in '\u0590'..'\u08FF' || ch in '\uFB1D'..'\uFDFF' || ch in '\uFE70'..'\uFEFF') return true
            if (ch.isLetter()) return false
        }
        return false
    }

    private fun escape(s: String): String = buildString(s.length) {
        for (c in s) when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c.code < 0x20 && c != '\t' -> Unit
            else -> append(c)
        }
    }

    private fun ZipOutputStream.put(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val XML_HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"

    private const val CONTENT_TYPES = XML_HEADER +
        "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
        "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
        "</Types>"

    private const val ROOT_RELS = XML_HEADER +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
        "</Relationships>"

    private const val DOC_RELS = XML_HEADER +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
        "</Relationships>"

    private fun heading(id: String, name: String, sizeHalfPts: Int) =
        "<w:style w:type=\"paragraph\" w:styleId=\"$id\"><w:name w:val=\"$name\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/>" +
            "<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"80\"/></w:pPr>" +
            "<w:rPr><w:b/><w:bCs/><w:sz w:val=\"$sizeHalfPts\"/><w:szCs w:val=\"$sizeHalfPts\"/></w:rPr></w:style>"

    private val STYLES = XML_HEADER +
        "<w:styles xmlns:w=\"$W_NS\">" +
        "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Arial\"/>" +
        "<w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/><w:lang w:val=\"en-US\" w:bidi=\"he-IL\"/></w:rPr></w:rPrDefault>" +
        "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>" +
        heading("Heading1", "heading 1", 36) + heading("Heading2", "heading 2", 30) + heading("Heading3", "heading 3", 26) +
        "</w:styles>"
}
