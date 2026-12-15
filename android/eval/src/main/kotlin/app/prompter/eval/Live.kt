package app.prompter.eval

import app.prompter.core.Follower
import app.prompter.core.MatcherParams
import app.prompter.core.MoveReason
import app.prompter.core.Script
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/** How the phone listens. Must match VoiceEngine. */
data class Listening(
    val window: Double = 3.0, val steadyWindow: Double = 2.4, val stride: Double = 0.35, val audioCtx: Int = 400,
    val lean: Double = 0.0, val leanNext: Double = 0.0, val maxAhead: Double = 2.5,
)

/** tools/live_engine: the app's own recogniser code on the PC. */
class Engine(exe: String, model: String, wavs: List<File>) : AutoCloseable {
    private val process = ProcessBuilder(listOf(exe, model) + wavs.map { "${it.nameWithoutExtension}=${it.path}" })
        .redirectError(ProcessBuilder.Redirect.INHERIT).start()
    private val input = process.outputStream.bufferedWriter(Charsets.UTF_8)
    private val output = process.inputStream.bufferedReader(Charsets.UTF_8)

    init { check(output.readLine() == "ready") }

    /** Text and how long this pass would take on the phone (fitted to the logs of a Snapdragon 765G phone). */
    fun hear(take: String, end: Double, window: Double, l: Listening, expected: String): Pair<String, Double> {
        input.write("$take\t$end\t$window\t${l.audioCtx}\t${l.lean}\t${l.leanNext}\t$expected\n")
        input.flush()
        val (tokens, noSpeech, p, text) = output.readLine().split('\t', limit = 4)
        val noise = noSpeech.toDouble() > 0.6 && p.toDouble() < 0.4
        return (if (noise) "" else text) to (0.60 * l.audioCtx + 6.0 * tokens.toInt()) / 1000
    }

    override fun close() { input.close(); process.waitFor() }
}

/** Seconds of quiet before the phone calls it the end (VoiceEngine QUIET_FRAMES), and before the glide stops. */
private const val SILENCE = 0.64
private const val QUIET_NOTICED = 0.2

private class Pass(val end: Double, val final: Boolean)

/** Plays [segments] of speech through the phone's schedule. [pass] returns how long that pass took. */
private fun schedule(segments: List<Pair<Double, Double>>, l: Listening, pass: (Pass) -> Double) {
    var free = 0.0                                        // when the recogniser is free again
    for ((a, b) in segments) {
        var t = maxOf(a + 0.5, free)
        while (t < b + SILENCE) {
            free = t + pass(Pass(t, false))
            t = maxOf(t + l.stride, free)
        }
        free = maxOf(b + SILENCE, free).let { it + pass(Pass(it, true)) }
    }
}

class LiveResult {
    val error = ArrayList<Double>()                       // words on screen minus words said; negative = late
    val speed = ArrayList<Double>()                       // how fast the text moves while reading
    var sentences = 0; var followed = 0; var passes = 0; var moves = 0; var missed = 0
    var wrong = 0; var wrongWords = 0; var wrongMinutes = 0.0

    val late get() = -error.average()
    /** Share of the time the text is more than two words ahead of the voice: it feels like running away. */
    val runsAhead get() = error.count { it > 2 }.toDouble() / error.size
    /** ... or more than two words behind: it feels late. */
    val lags get() = error.count { it < -2 }.toDouble() / error.size
    val off90 get() = error.map(::abs).sorted()[(error.size * 0.9).toInt()]
    /** 0 = perfectly even movement. */
    val uneven: Double get() { val m = speed.average(); return sqrt(speed.sumOf { (it - m) * (it - m) } / speed.size) / m }
}

private fun segments(sim: File, take: String) =
    Json.parseToJsonElement(File(sim, "$take.json").readText()).jsonArray.map { it.jsonArray.let { s -> s[0].jsonPrimitive.double to s[1].jsonPrimitive.double } }

/** One take of the script, as seen on the phone's screen. */
fun simulateReading(engine: Engine, script: Script, runs: File, take: String, sceneIndex: Int, l: Listening, params: MatcherParams, r: LiveResult, verbose: Boolean) {
    val sim = File(runs, "sim")
    val truth = Json.parseToJsonElement(File(runs, "truth/${take.substringBefore('-')}.json").readText()).jsonObject
    val said = align(script, sceneIndex, truth.getValue("words").jsonArray.map {
        val w = it.jsonObject
        w.getValue("w").jsonPrimitive.content to w.getValue("e").jsonPrimitive.double
    }).entries.sortedBy { it.value }
    val scene = script.scenes[sceneIndex]
    val follower = Follower(script, params, l.maxAhead).apply { matcher.moveTo(scene.first) }
    // the phone notices speech and silence a little late
    val voice = segments(sim, take).flatMap { (a, b) -> listOf(a + 0.1 to true, b + QUIET_NOTICED to false) }.toMutableList()
    follower.onVoice(false, 0.0)
    var steady = false
    var clock = said.first().value
    var y = scene.first.toDouble(); var v = 0.0            // the screen's damped spring, in words
    val reached = HashMap<Int, Double>()
    fun screenUntil(t: Double) {
        while (clock < minOf(t, said.last().value)) {
            while (voice.isNotEmpty() && voice.first().first <= clock) voice.removeAt(0).let { follower.onVoice(it.second, it.first) }
            val now = follower.saying(clock)
            repeat(5) { v += (49 * (follower.heading(clock, 0.28, 0.0) - y) - 14 * v) * 0.01; y += v * 0.01 }
            // the word being said right now, with its fraction, between the known word endings
            val i = said.indexOfLast { it.value <= clock }
            val next = said.getOrNull(i + 1)
            val gap = if (next == null) 1.0 else next.value - said[i].value
            if (gap < 1.0) {                              // not in the reader's own pauses
                val truthNow = said[i].key + 1 + if (next == null) 0.0 else (clock - said[i].value) / gap * (next.key - said[i].key)
                r.error += now - truthNow
                r.speed += v
            }
            clock += 0.05
        }
    }
    schedule(segments(sim, take), l) { p ->
        val (text, took) = engine.hear(take, p.end, if (steady && !p.final) l.steadyWindow else l.window, l, follower.expected())
        screenUntil(p.end + took)
        val move = follower.onText(text, p.end, p.final)
        steady = move?.reason == MoveReason.PHRASE
        r.passes++
        if (move != null) { r.moves++; reached.putIfAbsent(script.tokens[move.matched].sentence, p.end) }
        if (verbose) println("%5.1f%s %3.0f ms %-80s | %s".format(p.end, if (p.final) "*" else " ", took * 1000, text.trim().take(80), move?.let { "${script.tokens[it.matched].word.raw} ${it.reason}" } ?: if (follower.matcher.onTrack) "~" else "hold"))
        took
    }
    screenUntil(1e9)
    for (s in script.tokens.subList(scene.first, scene.last + 1).map { it.sentence }.distinct()) { r.sentences++; if (s in reached) r.followed++ }
}

/** Someone talking about something else. Every move is wrong; afterwards the script continues from another place. */
fun simulateImprovising(engine: Engine, script: Script, runs: File, take: String, l: Listening, params: MatcherParams, r: LiveResult, verbose: Boolean) {
    val follower = Follower(script, params)
    var start = 0
    fun elsewhere() { start = (start + 11) % (script.tokens.size - 3); follower.matcher.moveTo(start); follower.onManualMove() }
    var since = 0.0
    val segs = segments(File(runs, "sim"), take)
    schedule(segs, l) { p ->
        val (text, took) = engine.hear(take, p.end, l.window, l, follower.expected())
        val before = follower.matcher.position
        val move = follower.onText(text, p.end, p.final)
        if (move != null) {
            r.wrong++
            r.wrongWords += abs(move.position - before)
            if (verbose) println("WRONG at %.1f: %+d words -> %s (%s) heard: %s".format(p.end, move.position - before, script.tokens[move.matched].word.raw, move.reason, text.trim()))
        }
        if (move != null || p.end - since > 10) { elsewhere(); since = p.end }
        took
    }
    r.wrongMinutes += segs.sumOf { it.second - it.first } / 60
}

fun live(opt: Map<String, String>, script: Script, takes: List<Pair<String, Int>>) {
    val runs = File(opt.getValue("runs"))
    val unrelated = opt["unrelated"]
    val distances = opt["distances"]?.split(',') ?: listOf("", "-mid", "-far")
    val wavs = (takes.flatMap { (t, _) -> distances.map { t + it } } + listOfNotNull(unrelated)).map { File(runs, "sim/$it.wav") }
    Engine(opt.getValue("exe"), opt.getValue("model"), wavs).use { engine ->
        println("%-9s %-6s %9s %11s %11s %11s %8s".format("max ahead", "phone", "followed", "words late", ">2 ahead", ">2 behind", "uneven"))
        val (lean, next) = (opt["lean"] ?: "2.5/1.5").split('/').map { it.toDouble() }
        for (setting in (opt["ahead"] ?: "2.5").split(',')) {
            val l = Listening(lean = lean, leanNext = next, maxAhead = setting.toDouble(), window = opt["window"]?.toDouble() ?: 3.0, steadyWindow = opt["steady"]?.toDouble() ?: 2.4)
            for (d in distances) {
                val r = LiveResult()
                for ((t, s) in takes) simulateReading(engine, script, runs, t + d, s, l, MatcherParams(), r, "verbose" in opt)
                println("%-9s %-6s %6d/%2d %11.1f %10.0f%% %10.0f%% %8.2f".format(setting, d.ifEmpty { "close" }.trimStart('-'), r.followed, r.sentences, r.late, r.runsAhead * 100, r.lags * 100, r.uneven))
            }
            if (unrelated != null) {
                val r = LiveResult()
                simulateImprovising(engine, script, runs, unrelated, l, MatcherParams(), r, "verbose" in opt)
                println("%-12s improvising: %.1f wrong moves per minute, %.1f words per minute".format(setting, r.wrong / r.wrongMinutes, r.wrongWords / r.wrongMinutes))
            }
        }
    }
}
