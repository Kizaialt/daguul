package app.prompter.core

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/** A file someone wants to use as a script. */
data class ImportedText(val title: String, val body: String)

/** Turns text and Word files into scripts. Used for files shared on the phone and files dropped on the PC page. */
object TextFiles {
    enum class Why { OLD_WORD, PDF, EMPTY, NOT_TEXT, TOO_LARGE }
    class Unreadable(val why: Why) : Exception(why.name)

    fun read(fileName: String, bytes: ByteArray): ImportedText {
        val name = fileName.substringAfterLast('/').substringAfterLast('\\')
        val isZip = bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val body = when {
            isZip -> word(bytes)
            name.endsWith(".doc", ignoreCase = true) -> throw Unreadable(Why.OLD_WORD)
            name.endsWith(".pdf", ignoreCase = true) || bytes.take(5) == "%PDF-".map { it.code.toByte() } ->
                throw Unreadable(Why.PDF)
            else -> text(bytes)
        }
        val clean = body.replace("\r\n", "\n").replace('\r', '\n').replace('\u00A0', ' ').trim()
        if (clean.isEmpty()) throw Unreadable(Why.EMPTY)
        return ImportedText(name.substringBeforeLast('.').trim(), clean)
    }

    private fun text(b: ByteArray): String {
        fun starts(vararg x: Int) = b.size >= x.size && x.indices.all { b[it] == x[it].toByte() }
        if (starts(0xEF, 0xBB, 0xBF)) return String(b, 3, b.size - 3, Charsets.UTF_8)
        if (starts(0xFF, 0xFE)) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (starts(0xFE, 0xFF)) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        val s = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
        }.getOrElse { String(b, Charset.forName("windows-1251")) }          // older Cyrillic files
        if (s.count { it < ' ' && it !in "\n\r\t" } > s.length / 100) throw Unreadable(Why.NOT_TEXT)
        return s
    }

    /** Paragraphs of a .docx. Headings become scenes ("# …"). */
    private fun word(bytes: ByteArray): String {
        var xml: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = runCatching { zip.nextEntry }.getOrNull() ?: break
                if (entry.name != "word/document.xml") continue
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16384)
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_XML) throw Unreadable(Why.TOO_LARGE)
                }
                xml = out.toByteArray()
                break
            }
        }
        val content = String(xml ?: throw Unreadable(Why.NOT_TEXT), Charsets.UTF_8)
        if ("<!DOCTYPE" in content) throw Unreadable(Why.NOT_TEXT)      // never part of a real one
        val out = StringBuilder()
        val paragraph = StringBuilder()
        var heading = false
        var inText = false
        SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(content)), object : DefaultHandler() {
            private fun name(local: String?, q: String?) = (local.takeUnless { it.isNullOrEmpty() } ?: q.orEmpty()).substringAfter(':')

            override fun startElement(uri: String?, local: String?, q: String?, a: Attributes) {
                when (name(local, q)) {
                    "p" -> { paragraph.clear(); heading = false }
                    "t" -> inText = true
                    "br", "cr" -> paragraph.append('\n')
                    "tab" -> paragraph.append(' ')
                    "pStyle" -> {
                        val style = (a.getValue("w:val") ?: a.getValue("val")).orEmpty()
                        heading = style.startsWith("Heading", true) || style.equals("Title", true)
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inText) paragraph.append(ch, start, length)
            }

            override fun endElement(uri: String?, local: String?, q: String?) {
                when (name(local, q)) {
                    "t" -> inText = false
                    "p" -> {
                        val text = paragraph.toString().trim()
                        if (text.isEmpty()) out.append('\n')
                        else if (heading && !text.startsWith("#")) out.append("\n# ").append(text.replace('\n', ' ')).append('\n')
                        else out.append(text).append('\n')
                    }
                }
            }
        })
        return out.toString().replace(Regex("\n{3,}"), "\n\n")
    }

    private const val MAX_XML = 8_000_000
}
