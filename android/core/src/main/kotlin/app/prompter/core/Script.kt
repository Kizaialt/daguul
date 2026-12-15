package app.prompter.core

import kotlin.math.min
import kotlin.math.sqrt

/** One word to read. [start]/[end] = its characters in [Script.display]. */
class Token(
    val index: Int,
    val scene: Int,
    val sentence: Int,
    val start: Int,
    val end: Int,
    val word: Word,
    val isName: Boolean,
) {
    /** 0..1: how much hearing this word alone tells us about the position (B10.3). Set by the parser. */
    var weight: Double = 0.0
        internal set
}

/** [first]..[last] = token range; empty scenes have last < first. [start] = where the scene begins in the display. */
class Scene(val index: Int, val title: String, val start: Int, val first: Int, val last: Int) {
    val isEmpty get() = last < first
}

enum class SpanKind { TITLE, NOTE }
class Span(val kind: SpanKind, val start: Int, val end: Int)

class Script(
    val display: String,
    val tokens: List<Token>,
    val scenes: List<Scene>,
    /** Token index where each sentence starts. */
    val sentenceStarts: List<Int>,
    val spans: List<Span>,
)

/** Script format (B9): "# title" starts a scene, ((…)) is a private note, blank line = new paragraph. */
object ScriptParser {
    private val title = Regex("^#+\\s+(.+)$")
    private val sentenceBreak = Regex("[.!?…]+[\"»”'’)\\]]*\\s|\\n")

    fun parse(source: String): Script {
        val display = StringBuilder()
        val tokens = ArrayList<Token>()
        val scenes = ArrayList<Scene>()
        val sentenceStarts = ArrayList<Int>()
        val spans = ArrayList<Span>()

        for ((name, body) in splitScenes(source)) {
            val sceneIndex = scenes.size
            val sceneStart = display.length
            val first = tokens.size
            if (name.isNotEmpty()) {
                spans += Span(SpanKind.TITLE, display.length, display.length + name.length)
                display.append(name).append("\n\n")
            }
            for (paragraph in body.split(Regex("\\n[ \\t]*\\n+")).map(String::trim).filter(String::isNotEmpty)) {
                var forceBreak = true
                for ((text, isNote) in splitNotes(paragraph)) {
                    val at = display.length
                    display.append(text)
                    if (isNote) {
                        spans += Span(SpanKind.NOTE, at, display.length)
                        forceBreak = true
                        continue
                    }
                    var prevEnd = 0
                    for (w in SpokenWords.of(text)) {
                        val gap = if (w.start >= prevEnd) text.substring(prevEnd, w.start) else ""
                        val firstInSentence = forceBreak || sentenceBreak.containsMatchIn(gap)
                        if (firstInSentence) sentenceStarts += tokens.size
                        forceBreak = false
                        val raw = text[w.start]
                        val latin = raw in 'a'..'z' || raw in 'A'..'Z'
                        tokens += Token(
                            tokens.size, sceneIndex, sentenceStarts.size - 1, at + w.start, at + w.end, Word(w.text),
                            isName = latin || (raw.isUpperCase() && !firstInSentence),
                        )
                        prevEnd = w.end
                    }
                }
                display.append("\n\n")
            }
            scenes += Scene(sceneIndex, name, sceneStart, first, tokens.size - 1)
        }
        while (display.isNotEmpty() && display.last() == '\n') display.setLength(display.length - 1)
        weigh(tokens)
        return Script(display.toString(), tokens, scenes, sentenceStarts, spans)
    }

    private fun splitScenes(source: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, StringBuilder>>()
        for (line in source.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ').split('\n')) {
            val m = title.find(line.trim())
            if (m != null) out += m.groupValues[1].trim() to StringBuilder()
            else {
                if (out.isEmpty()) {
                    if (line.isBlank()) continue
                    out += "" to StringBuilder()
                }
                out.last().second.append(line.trimEnd()).append('\n')
            }
        }
        if (out.isEmpty()) out += "" to StringBuilder()
        return out.map { it.first to it.second.toString() }
    }

    /** "text ((note)) text" -> pieces. An unclosed (( runs to the end of the paragraph. */
    private fun splitNotes(paragraph: String): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        var i = 0
        while (i < paragraph.length) {
            val open = paragraph.indexOf("((", i)
            if (open < 0) {
                out += paragraph.substring(i) to false
                break
            }
            if (open > i) out += paragraph.substring(i, open) to false
            val close = paragraph.indexOf("))", open + 2)
            val end = if (close < 0) paragraph.length else close
            val note = paragraph.substring(open + 2, end).trim()
            if (note.isNotEmpty()) out += note to true
            i = if (close < 0) paragraph.length else close + 2
        }
        return out
    }

    /** B10.3. Rarity counts the same word within reach of the look-ahead window, where confusion could happen. */
    private fun weigh(tokens: List<Token>, reach: Int = 15) {
        for (t in tokens) {
            val w = t.word
            if (w.isStop) {
                t.weight = 0.1
                continue
            }
            val base = when {
                w.folded in Normalizer.everyday -> 0.55
                w.folded.length >= 6 -> 1.0
                w.folded.length >= 4 -> 0.6
                else -> 0.2
            }
            val stem = w.folded.take(5)
            var same = 0
            for (j in (t.index - reach).coerceAtLeast(0)..(t.index + reach).coerceAtMost(tokens.size - 1)) {
                if (tokens[j].scene == t.scene && tokens[j].word.folded.take(5) == stem) same++
            }
            t.weight = min(1.0, base / sqrt(same.coerceAtLeast(1).toDouble()) * if (t.isName) 1.3 else 1.0)
        }
    }
}
