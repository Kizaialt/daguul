package app.prompter.core

/**
 * Everything between "the model wrote this text" and "the screen shows this word". Same code in the app and :eval.
 * All times are seconds on the recording's clock, which starts at zero with every [newAudio].
 */
class Follower(private val script: Script, params: MatcherParams = MatcherParams(), maxAhead: Double = 2.5) {
    val matcher = AnchorMatcher(script, params)
    private val pace = Pace(maxAhead)
    private var shown = 0.0
    private var misses = 0

    /** [audioEnd]: end of the audio this text came from. Returns null while the reader improvises or pauses. */
    fun onText(text: String, audioEnd: Double, final: Boolean): Move? {
        val move = matcher.onHeard(HeardText.words(text), audioEnd, final)
        if (move != null) {
            misses = 0
            if (move.reason == MoveReason.BACK) shown = 0.0
            pace.onMove(move, audioEnd)
        } else {
            // Nothing new understood. If it still sounds like the text, keep gliding; if not, they are improvising.
            misses = if (matcher.onTrack) 0 else misses + 1
            if (misses >= 2) pace.pause()
        }
        return move
    }

    /**
     * The word the reader is probably saying at [now], as an index with a fraction. Understanding speech takes most of
     * a second; while they read, this keeps moving at their speed in the meantime. It stands still when they stop or
     * improvise, and never slips backward by itself.
     */
    fun saying(now: Double): Double {
        val end = matcher.scene.last + 0.999           // never into the next scene
        shown = maxOf(shown, matcher.position + pace.ahead(now)).coerceAtMost(end)
        return shown
    }

    /** Where the text should head: [sec] seconds and [words] words past [saying]. Looking ahead changes nothing. */
    fun heading(now: Double, sec: Double, words: Double): Double {
        // scene finished: bring up the next one and wait there for the reader
        if (matcher.atSceneEnd && matcher.position < script.tokens.size) return matcher.position + words
        return (maxOf(saying(now), matcher.position + pace.ahead(now + sec)) + words).coerceAtMost(matcher.scene.last + 0.999)
    }

    /** Words per second, learned from this reader. */
    val usualSpeed: Double get() = pace.usual

    /** Script words around the reader, for the recogniser to lean toward. */
    fun expected(): String {
        val s = matcher.scene
        if (s.isEmpty) return ""
        val from = maxOf(s.first, matcher.position - 10)
        val to = minOf(script.tokens.lastIndex, matcher.position + 14)
        return (from..to).joinToString(" ") { script.tokens[it].word.raw.lowercase() }
    }

    /** Voice detector: did the reader just fall silent, or start again? The text glides only while they speak. */
    fun onVoice(speaking: Boolean, time: Double) = pace.onVoice(speaking, time)

    fun newAudio() {
        matcher.newAudio()
        pace.restart()
        misses = 0
    }

    fun onManualMove() {
        pace.restart()
        shown = 0.0
    }
}

/** [maxAhead]: words the text may glide past the last one understood. More hides misheard words but runs away. */
private class Pace(private val maxAhead: Double) {
    private val recent = ArrayDeque<Pair<Double, Int>>()   // time, position
    private var speed = 0.0
    private var time = 0.0

    var usual = 2.3
        private set

    // Seconds of actual speech so far: silences don't count, so the glide stops with the voice and resumes with it.
    private var speakingSince: Double? = 0.0
    private var quietSince = 0.0
    private val silences = ArrayDeque<Pair<Double, Double>>()   // start, end

    fun onVoice(speaking: Boolean, now: Double) {
        val since = speakingSince
        if (speaking && since == null) {
            silences.addLast(quietSince to now)
            if (silences.size > 20) silences.removeFirst()
            speakingSince = now
        } else if (!speaking && since != null) {
            quietSince = now
            speakingSince = null
        }
    }

    /** Seconds spoken between [from] and [to]. */
    private fun spoken(from: Double, to: Double): Double {
        var t = to - from
        for ((a, b) in silences) t -= (minOf(b, to) - maxOf(a, from)).coerceAtLeast(0.0)
        if (speakingSince == null) t -= (to - maxOf(quietSince, from)).coerceAtLeast(0.0)
        return t.coerceAtLeast(0.0)
    }

    fun ahead(now: Double) = (speed * spoken(time, now)).coerceIn(0.0, maxAhead)

    /** Stand still, but remember how fast this reader is. */
    fun pause() { speed = 0.0 }

    fun restart() {
        recent.clear()
        silences.clear()
        speakingSince = 0.0
        speed = 0.0
        time = 0.0
    }

    fun onMove(move: Move, now: Double) {
        val last = recent.lastOrNull()
        // a jump (skipped text, or back) or a long gap (improvising) is not steady reading: measure again
        if (last != null && (move.position < last.second || move.position - last.second > 9 || now - last.first > 3.0)) recent.clear()
        recent.addLast(now to move.position)
        while (now - recent.first().first > 5.0) recent.removeFirst()
        val span = spoken(recent.first().first, now)
        if (span >= 1.5) {
            val measured = ((move.position - recent.first().second) / span).coerceIn(MIN_SPEED, MAX_SPEED)
            usual += (measured - usual) * 0.15
        }
        time = now
        speed = if (move.reason == MoveReason.BACK) 0.0 else usual
    }

    private companion object {
        const val MIN_SPEED = 1.2
        const val MAX_SPEED = 4.0
    }
}
