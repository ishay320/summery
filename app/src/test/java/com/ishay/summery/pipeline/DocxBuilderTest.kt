package com.ishay.summery.pipeline

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocxBuilderTest {
    private fun entries(bytes: ByteArray): Map<String, String> {
        val m = HashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                m[e.name] = z.readBytes().toString(Charsets.UTF_8)
            }
        }
        return m
    }

    @Test
    fun producesWellFormedPackageWithHebrewRtlAndEscaping() {
        val md = "# כותרת\n\n- **החלטה** על a < b & c\n1. one\n- [x] done\n\nEnglish *text*"
        val files = entries(DocxBuilder.build(md))
        assertTrue(files.keys.containsAll(listOf("[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/styles.xml")))
        for ((name, xml) in files) {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
            assertTrue(name, xml.isNotEmpty())
        }
        val doc = files.getValue("word/document.xml")
        assertTrue(doc.contains("<w:bidi/>"))
        assertTrue(doc.contains("a &lt; b &amp; c"))
        assertTrue(doc.contains("Heading1"))
        assertTrue(doc.contains("☑ done"))
        assertEquals(1, Regex("<w:i/>").findAll(doc).count())
    }

    @Test
    fun plainTextStripsMarkdown() {
        val t = MarkdownBuilder.toPlainText("# T\n\n**Bold** and *it*\n- item\n- [ ] todo")
        assertEquals("T\n\nBold and it\n• item\n☐ todo\n", t)
    }
}
