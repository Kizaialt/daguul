package app.prompter.eval

import app.prompter.core.Follower
import app.prompter.core.MatcherParams
import app.prompter.core.Move
import app.prompter.core.Normalizer
import app.prompter.core.Script
import app.prompter.core.ScriptParser
import app.prompter.core.SpokenWords
import app.prompter.core.Word
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * live  --script S --runs DIR --takes a:0,b:1 --exe live_engine.exe --model ggml.bin [--lean 0/0,1.5/1] [--unrelated NAME]
 *   the whole loop as on the phone, close, at mid distance and far (tools/prepare_sim.py makes the audio)
 * score --script S --runs DIR --takes a:0,b:1,c:2 --engines x,y [--pass-ms 550] [--verbose]
 *   takes = NAME:SCENE (the scene that take reads). Also plays every take against the OTHER scenes ("wrong text").
 *   --unrelated NAME: a long recording of unrelated speech, played against every scene in the same way.
 *   There every jump is false, so it measures how well the text holds still while the reader improvises.
 */
fun main(args: Array<String>) {
    val opt = args.toList().windowed(2).filter { it[0].startsWith("--") }.associate { it[0].drop(2) to it[1] }
    val script = ScriptParser.parse(File(opt.getValue("script")).readText())
    val runs = File(opt.getValue("runs"))
    val takes = opt.getValue("takes").split(',').map { it.substringBefore(':') to it.substringAfter(':').toInt() }
    if (args.first() == "live") return live(opt, script, takes)
    val passMs = opt["pass-ms"]?.toDouble() ?: 550.0
    val verbose = "--verbose" in args
    // NAME or NAME@MS: the time one pass takes on the phone
    val engines = opt.getValue("engines").split(',')

    println("%-16s %8s %7s %8s %14s %14s %14s %12s".format("engine", "hit rate", "false", "lag (s)", "words behind", "as shown", ">3 too far", "wrong text"))
    for (engine in engines) {
        val r = evaluate(script, runs, engine.substringBefore('@'), takes, MatcherParams(), engine.substringAfter('@', "").toDoubleOrNull() ?: passMs, verbose, opt["unrelated"])
        println("%-16s %7.0f%% %7d %8.2f %14.1f %14.1f %13.0f%% %7.1f/min".format(engine, r.hitRate * 100, r.falseJumps, r.lag, r.behind, r.behindShown, r.tooFar * 100, r.wrongTextPerMin))
    }
    if ("--grid" !in args) return
    println("\ntuning (best 12 of the grid, averaged over ${engines.joinToString()}):")
    val results = ArrayList<Triple<MatcherParams, Double, Double>>()
    for (evidence in listOf(0.60, 0.65, 0.70, 0.75, 0.80, 0.90)) for (inOrder in listOf(0.0, 0.05, 0.10, 0.15))
        for (dp in listOf(0.015, 0.025, 0.035)) for (stem in listOf(4, 5)) {
            val p = MatcherParams(evidence = evidence, inOrder = inOrder, distancePenalty = dp, stem = stem)
            val r = engines.map { e -> evaluate(script, runs, e.substringBefore('@'), takes, p, e.substringAfter('@', "").toDoubleOrNull() ?: passMs, false, opt["unrelated"]) }
            results += Triple(p, r.map { it.behind }.average(), r.map { it.wrongTextPerMin + it.falsePerMin }.average())
        }
    results.sortedBy { it.second + it.third }.take(12)
        .forEach { (p, behind, bad) -> println("  %.2f words behind, %.2f wrong/min  evidence=%.2f inOrder=%.2f penalty=%.3f stem=%d".format(behind, bad, p.evidence, p.inOrder, p.distancePenalty, p.stem)) }
}

class Result(val hitRate: Double, val correct: Int, val falseJumps: Int, val falsePerMin: Double, val lag: Double, val wrongTextPerMin: Double, val behind: Double, val behindShown: Double, val tooFar: Double)

private class ReplayedPass(val t: Double, val text: String, val final: Boolean)

private fun readPasses(file: File) = file.readLines().filter { it.isNotBlank() }.map {
    val o = Json.parseToJsonElement(it).jsonObject
    ReplayedPass(o.getValue("t").jsonPrimitive.double, o.getValue("text").jsonPrimitive.content, o.getValue("final").jsonPrimitive.boolean)
}

fun evaluate(script: Script, runs: File, engine: String, takes: List<Pair<String, Int>>, params: MatcherParams, passMs: Double, verbose: Boolean, unrelated: String? = null): Result {
    var hits = 0; var sentences = 0; var correct = 0; var wrong = 0; var wrongText = 0
    var minutes = 0.0; var wrongMinutes = 0.0
    val lags = ArrayList<Double>()
    val behind = ArrayList<Double>()
    val behindShown = ArrayList<Double>()
    for ((name, sceneIndex) in takes) {
        val passes = readPasses(File(runs, "$engine/$name.jsonl"))
        val truth = Json.parseToJsonElement(File(runs, "truth/$name.json").readText()).jsonObject
        val length = truth.getValue("duration").jsonPrimitive.double / 60
        val spokenAt = align(script, sceneIndex, truth.getValue("words").jsonArray.map {
            val w = it.jsonObject
            w.getValue("w").jsonPrimitive.content to w.getValue("e").jsonPrimitive.double
        })
        if (verbose) println("\n--- $engine / $name")
        val jumps = play(script, sceneIndex, passes, params, verbose)
        val good = jumps.filter { j ->
            val e = spokenAt[j.move.matched]
            e != null && e in (j.time - 4.0)..(j.time + 0.5)
        }
        if (verbose) (jumps - good.toSet()).forEach { println("FALSE at %.1f: %s, really said at %s".format(it.time, script.tokens[it.move.matched].word.raw, spokenAt[it.move.matched])) }
        correct += good.size
        wrong += jumps.size - good.size
        minutes += length
        good.forEach { lags += it.time + passMs / 1000 - spokenAt.getValue(it.move.matched) }
        // every 0.1 s: which word was really being said, and which word did the screen show as current?
        val said = spokenAt.entries.sortedBy { it.value }
        var clock = said.first().value
        while (clock <= said.last().value) {
            val truth = said.last { it.value <= clock }.key + 1
            val on = jumps.lastOrNull { it.time + passMs / 1000 <= clock }
            behind += (truth - (on?.move?.position ?: script.scenes[sceneIndex].first)).toDouble()
            behindShown += (truth - (on?.shown(clock) ?: script.scenes[sceneIndex].first.toDouble()))
            clock += 0.1
        }
        val scene = script.scenes[sceneIndex]
        for ((s, tokens) in script.tokens.subList(scene.first, scene.last + 1).groupBy { it.sentence }) {
            val end = tokens.mapNotNull { spokenAt[it.index] }.maxOrNull() ?: continue   // sentence not read
            sentences++
            if (good.any { script.tokens[it.move.matched].sentence == s && it.time <= end + 3.0 }) hits++
        }
        for (other in script.scenes.indices.filter { it != sceneIndex && unrelated == null }) {
            val moves = play(script, other, passes, params, false)
            wrongText += moves.size
            if (verbose) for (m in moves) println("WRONG TEXT %s vs scene %d at %.1f: -> %s (%s)".format(name, other, m.time, script.tokens[m.move.matched].word.raw, m.move.reason))
            wrongMinutes += length
        }
    }
    if (unrelated != null) for (scene in script.scenes.indices) {
        val passes = readPasses(File(runs, "$engine/$unrelated.jsonl"))
        val moves = play(script, scene, passes, params, false)
        wrongText += moves.size
        wrongMinutes += passes.last().t / 60
        if (verbose) for (m in moves) println("UNRELATED vs scene %d at %.1f: -> %s (%s) heard: %s".format(scene, m.time, script.tokens[m.move.matched].word.raw, m.move.reason, passes.last { it.t <= m.time }.text))
    }
    return Result(hits.toDouble() / sentences.coerceAtLeast(1), correct, wrong, wrong / minutes, lags.sorted().getOrElse(lags.size / 2) { Double.NaN }, wrongText / wrongMinutes.coerceAtLeast(1e-9),
        behind.average(), behindShown.average(), behindShown.count { it < -3 }.toDouble() / behindShown.size)
}

/** [speed]: how fast the screen keeps moving after this move until the next one. */
private class Played(val time: Double, val move: Move, val speed: Double) {
    fun shown(now: Double) = move.position + (speed * (now - time)).coerceIn(0.0, 3.0)
}

private fun play(script: Script, scene: Int, passes: List<ReplayedPass>, params: MatcherParams, verbose: Boolean): List<Played> {
    val follower = Follower(script, params)
    follower.matcher.moveTo(script.scenes[scene].first)
    return passes.mapNotNull { p ->
        val move = follower.onText(p.text, p.t, p.final)
        if (verbose) println("%5.1f%s %-78s %s".format(p.t, if (p.final) "*" else " ", p.text.take(78), move?.let { "-> ${script.tokens[it.matched].word.raw} (${it.reason})" } ?: "hold"))
        move?.let { Played(p.t, it, (follower.saying(p.t + 0.1) - it.position) * 10) }
    }
}

/** When was each script word really said? Global alignment of the reference transcript to the scene. */
fun align(script: Script, sceneIndex: Int, heard: List<Pair<String, Double>>): Map<Int, Double> {
    val scene = script.scenes[sceneIndex]
    val a = script.tokens.subList(scene.first, scene.last + 1)
    val b = heard.flatMap { (w, e) -> SpokenWords.of(w.lowercase()).map { Word(it.text) to e } }
    val best = Array(a.size + 1) { DoubleArray(b.size + 1) }
    val sim = Array(a.size) { i -> DoubleArray(b.size) { j -> Normalizer.similarity(a[i].word, b[j].first).let { if (it >= 0.6) it else 0.0 } } }
    for (i in a.indices.reversed()) for (j in b.indices.reversed())
        best[i][j] = maxOf(best[i + 1][j], best[i][j + 1], if (sim[i][j] > 0) sim[i][j] + best[i + 1][j + 1] else 0.0)
    val out = HashMap<Int, Double>()
    var i = 0; var j = 0
    while (i < a.size && j < b.size) when {
        sim[i][j] > 0 && best[i][j] == sim[i][j] + best[i + 1][j + 1] -> { out[a[i].index] = b[j].second; i++; j++ }
        best[i][j] == best[i + 1][j] -> i++
        else -> j++
    }
    return out
}
