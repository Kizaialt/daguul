package app.prompter.core

/** Tunable numbers of the matcher. Chosen by measuring (docs/how-it-works.md), not by feel. */
data class MatcherParams(
    /** How many words ahead the voice can reach. Far enough to skip a sentence, near enough not to jump. */
    val ahead: Int = 15,
    /** Evidence needed to move. One distinctive word is worth about 1, a filler word 0.1. */
    val evidence: Double = 0.70,
    /** Extra evidence for each word that directly follows the one before, in the script and in speech. */
    val inOrder: Double = 0.10,
    val distancePenalty: Double = 0.025,
    val stem: Int = 5,
    /** How many sentences before the current one the voice may go back to. */
    val backSentences: Int = 1,
)

enum class MoveReason { WORD, PHRASE, BACK }

/** The text should move so that [position] is the next word to read; [matched] is the last word recognised. */
data class Move(val position: Int, val matched: Int, val reason: MoveReason)

/**
 * Anchor-follow: lines up the phrase that was just heard with the script around the current position, and moves to
 * where it ends. While the speaker improvises nothing lines up, so nothing moves. Several small words in the right
 * order count as much as one distinctive word. Reading flows on into the next scene without touching the phone; leaving a
 * scene before its end takes a clear phrase from the next one, not a single word.
 */
class AnchorMatcher(private val script: Script, private val params: MatcherParams = MatcherParams()) {
    /** Next word to read. May be one past the scene's last word, see [atSceneEnd]. */
    var position = script.scenes.firstOrNull { !it.isEmpty }?.first ?: 0
        private set
    var sceneIndex = script.tokens.getOrNull(position)?.scene ?: 0
        private set

    private var lastForward = Double.NEGATIVE_INFINITY

    /** Did the last result at least vaguely resemble the text here? Tells garbled reading from improvising. */
    var onTrack = false
        private set

    val scene get() = script.scenes[sceneIndex]
    val atSceneEnd get() = !scene.isEmpty && position > scene.last

    /** The best way to line up heard words with script words, ending with heard[heardEnd] = token [end]. */
    private class Chain(val evidence: Double, val start: Int, val end: Int, val heardEnd: Int, val words: Int, val strongWords: Int, val likeness: Double)

    /**
     * [heard]: everything recognised in the last few seconds, oldest first. Results overlap, so most of it was seen
     * before; those words line up with text already read and serve as context. Unless [final], the last word may be cut
     * off or invented, so it counts only when it is just what comes next.
     */
    fun onHeard(heard: List<Word>, timeSec: Double, final: Boolean): Move? {
        onTrack = false
        if (scene.isEmpty || heard.isEmpty()) return null
        val lo = maxOf(scene.first, position - CONTEXT)
        val hi = minOf(script.tokens.lastIndex, position + params.ahead - 1)
        val chains = chains(heard, lo, hi, final)
        onTrack = chains.any { it.end in position - 4..position + 5 && it.heardEnd >= heard.size - 4 && it.evidence >= ON_TRACK }

        val read = chains.filter { it.end < position }.maxByOrNull { it.evidence }
        val next = chains.filter { it.end >= position && mayReach(it) && (it.words > 1 || it.likeness >= ALONE) }.maxByOrNull { worth(it) }
        if (next != null && worth(next) >= params.evidence) {
            // The same spoken words may also fit text that was already read (a repeated word): the nearer, older
            // explanation wins unless the new one is better or rests on something said later.
            val newer = read == null || next.heardEnd > read.heardEnd || worth(next) > read.evidence
            if (newer) {
                lastForward = timeSec
                return move(next, if (next.words == 1) MoveReason.WORD else MoveReason.PHRASE)
            }
        }

        // Going back: only when a clear phrase from the previous sentence is being said again, long after it was read.
        val current = script.tokens[position.coerceAtMost(scene.last)]
        val backLimit = maxOf(scene.first, script.sentenceStarts[(current.sentence - params.backSentences).coerceAtLeast(0)])
        if (read != null && read.end in backLimit..position - 4 && read.heardEnd >= heard.size - 2 &&
            read.strongWords >= 2 && read.evidence >= BACK_EVIDENCE && timeSec - lastForward >= BACK_AFTER_SECONDS
        ) return move(read, MoveReason.BACK)
        return null
    }

    /** Anywhere in this scene. Into the next one freely once this one is finished, before that only with a clear phrase. */
    private fun mayReach(c: Chain) = c.end <= scene.last || atSceneEnd ||
        (c.start > scene.last && c.strongWords >= 2 && c.evidence >= LEAVE_EVIDENCE) || c.start <= position + 1 && c.strongWords >= 2

    /** Evidence, reduced with distance when the phrase is not connected to where the reader was. */
    private fun worth(c: Chain) =
        if (c.start <= position + 1) c.evidence else c.evidence * (1 - params.distancePenalty * (c.start - position))

    private fun chains(heard: List<Word>, lo: Int, hi: Int, final: Boolean): List<Chain> {
        val out = ArrayList<Chain>()
        val at = Array(heard.size) { arrayOfNulls<Chain>(hi - lo + 1) }
        for (i in heard.indices) {
            val unconfirmed = i == heard.lastIndex && !final
            if (unconfirmed && heard[i].folded.length < 2) continue      // a one-letter word or the start of another
            for (j in lo..hi) {
                val token = script.tokens[j]
                val similarity = Normalizer.similarity(heard[i], token.word, params.stem)
                if (similarity < if (unconfirmed) 0.8 else MIN_SIMILARITY) continue
                val own = similarity * token.weight
                val strong = if (token.weight >= 0.6) 1 else 0

                // the best chain this word can continue
                var before: Chain? = null
                var total = 0.0
                for (di in 1..minOf(MAX_GAP, i)) for (dj in 1..minOf(MAX_GAP, j - lo)) {
                    val c = at[i - di][j - dj - lo] ?: continue
                    if (dj >= 3 && strong == 0) continue              // a filler word must not skip over script words
                    if (unconfirmed && dj > 2) continue
                    val sum = c.evidence + own - 0.05 * (di - 1) - 0.08 * (dj - 1) + if (di == 1 && dj == 1) params.inOrder else 0.0
                    if (before == null || sum > total) { before = c; total = sum }
                }
                val chain = when {
                    before != null && total > own -> Chain(total, before.start, j, i, before.words + 1, before.strongWords + strong, similarity)
                    unconfirmed && !(j == position && token.weight > 0.1) && !(strong == 1 && j in position..position + 2) -> continue
                    // a lone expected word is enough even when it is short: moving on by one word does no harm
                    unconfirmed -> Chain(maxOf(own, params.evidence), j, j, i, 1, strong, similarity)
                    else -> Chain(own, j, j, i, 1, strong, similarity)
                }
                at[i][j - lo] = chain
                out += chain
            }
        }
        return out
    }

    private fun move(c: Chain, reason: MoveReason): Move {
        position = c.end + 1
        sceneIndex = script.tokens[c.end].scene
        return Move(position, c.end, reason)
    }

    /** A new recording starts: its clock begins at zero again. */
    fun newAudio() {
        lastForward = Double.NEGATIVE_INFINITY
    }

    // ---- by hand: always wins over the voice ----

    fun moveTo(token: Int) {
        if (script.tokens.isEmpty()) return
        position = token.coerceIn(0, script.tokens.lastIndex)
        sceneIndex = script.tokens[position].scene
    }

    fun nextSentence() =
        moveTo(script.sentenceStarts.firstOrNull { it > position || (atSceneEnd && it == position) } ?: script.tokens.lastIndex)

    /** Back to the start of this sentence, or of the one before when already at (or just past) the start. */
    fun previousSentence() = moveTo(script.sentenceStarts.lastOrNull { it < position - 1 } ?: 0)

    fun nextScene() {
        script.scenes.firstOrNull { it.index > sceneIndex && !it.isEmpty }?.let { moveTo(it.first) }
    }

    fun previousScene() {
        val target = if (!scene.isEmpty && position > scene.first) scene
        else script.scenes.lastOrNull { it.index < sceneIndex && !it.isEmpty } ?: return
        moveTo(target.first)
    }

    private companion object {
        const val MIN_SIMILARITY = 0.6
        /** A word without company must be the script's word, give or take its ending (not өндөр for өнөөдөр). */
        const val ALONE = 0.88
        const val ON_TRACK = 0.45
        /** Words already read that may serve as context for a phrase. */
        const val CONTEXT = 20
        /** A phrase may skip up to 3 heard words (additions) and up to 3 script words (left out or misheard). */
        const val MAX_GAP = 4
        const val BACK_EVIDENCE = 1.3
        const val LEAVE_EVIDENCE = 1.3
        /** Longer than one window, so words heard before the last move are gone from the audio. */
        const val BACK_AFTER_SECONDS = 3.0
    }
}
