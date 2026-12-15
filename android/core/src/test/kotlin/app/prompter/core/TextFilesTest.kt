package app.prompter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TextFilesTest {
    private val text = "Сайн байна уу, өнөөдөр үнэ 5₮."

    private fun docx(body: String) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z ->
            z.putNextEntry(ZipEntry("[Content_Types].xml")); z.write("<x/>".toByteArray())
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write("""<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="urn:w"><w:body>$body</w:body></w:document>""".toByteArray())
        }
    }.toByteArray()

    private fun p(t: String, style: String? = null) =
        "<w:p>${style?.let { """<w:pPr><w:pStyle w:val="$it"/></w:pPr>""" }.orEmpty()}<w:r><w:t xml:space=\"preserve\">$t</w:t></w:r></w:p>"

    private fun failure(name: String, b: ByteArray) = (runCatching { TextFiles.read(name, b) }.exceptionOrNull() as? TextFiles.Unreadable)?.why

    @Test fun everyCommonTextEncoding() {
        assertEquals(text, TextFiles.read("a.txt", text.toByteArray()).body)
        assertEquals(text, TextFiles.read("a.txt", byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray()).body)
        assertEquals(text, TextFiles.read("a.txt", byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)).body)
        val old = "Сайн байна уу. Маргааш уулзъя."
        assertEquals(old, TextFiles.read("хуучин.txt", old.toByteArray(Charset.forName("windows-1251"))).body)
    }

    @Test fun titleComesFromTheFileName() {
        assertEquals("Камерын тойм v1.2", TextFiles.read("C:\\docs\\Камерын тойм v1.2.txt", text.toByteArray()).title)
        assertEquals("a\nb", TextFiles.read("x.txt", "a\r\nb\r\n".toByteArray()).body)
    }

    @Test fun wordFilesKeepParagraphsAndHeadingsBecomeScenes() {
        val b = docx(p("Танилцуулга", "Heading1") + p("Сайн байна уу &amp; ") + "<w:p/>" + p("Өнөөдөр") + p("Төгсгөл", "Heading2") + p("Баяртай"))
        val body = TextFiles.read("скрипт.docx", b).body
        assertEquals("# Танилцуулга\nСайн байна уу &\n\nӨнөөдөр\n\n# Төгсгөл\nБаяртай", body)
        assertEquals(listOf("Танилцуулга", "Төгсгөл"), ScriptParser.parse(body).scenes.map { it.title })
    }

    @Test fun saysWhyAFileCannotBeRead() {
        assertTrue(failure("a.doc", byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 1, 2)) == TextFiles.Why.OLD_WORD)
        assertTrue(failure("a.pdf", "%PDF-1.7".toByteArray()) == TextFiles.Why.PDF)
        assertTrue(failure("photo.jpg", ByteArray(500) { (it % 7).toByte() }) == TextFiles.Why.NOT_TEXT)
        assertTrue(failure("empty.txt", "  \n ".toByteArray()) != null)
        assertTrue(failure("fake.docx", "PK\u0003\u0004 not a zip".toByteArray()) != null)
        val evil = docx("").let { _ -> ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml")); z.write("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><x>&e;</x>".toByteArray()) } }.toByteArray() }
        assertTrue(failure("evil.docx", evil) != null)
    }
}
