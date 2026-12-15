package app.prompter.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.prompter.core.Follower
import app.prompter.core.MatcherParams
import app.prompter.core.MoveReason
import app.prompter.core.ScriptParser
import app.prompter.data.Settings
import app.prompter.data.StoredScript
import app.prompter.voice.Heard
import android.os.SystemClock
import android.util.Log

enum class Command { START, PAUSE, RESUME, TOGGLE, NEXT_SENTENCE, PREV_SENTENCE, NEXT_SCENE, PREV_SCENE, RESTART }

/** One script being read. Main thread only: voice, keys, gestures and the PC all end up here. */
class PrompterSession(val stored: StoredScript, private val settings: Settings) {
    val script = ScriptParser.parse(stored.body)
    private val follower = Follower(script, MatcherParams(ahead = settings.lookAhead, evidence = settings.sensitivity.evidence))
    private val matcher = follower.matcher

    /** Word that should sit on the reading line. */
    var position by mutableIntStateOf(0); private set
    var sceneIndex by mutableIntStateOf(0); private set
    var atSceneEnd by mutableStateOf(false); private set

    /** Grows with every move, so the screen scrolls even when the position is the same as before. */
    var moves by mutableIntStateOf(0); private set

    /** True while the voice is being followed closely: the phone may then listen to shorter pieces, which is quicker. */
    var steady = false; private set

    // Where the screen is, as a word index with a fraction. Between moves it glides on at the reader's speed.
    private var clockOffset = 0.0          // phone clock minus recording clock

    var running by mutableStateOf(false)
    var elapsed by mutableIntStateOf(0)

    val wordsLeft get() = (script.tokens.size - position).coerceAtLeast(0)
    val isEmpty get() = script.tokens.isEmpty()

    init {
        matcher.moveTo(stored.lastPos)
        publish()
    }

    fun newRecording() {
        follower.newAudio()
        follower.onVoice(false, 0.0)
        steady = false
    }

    fun onVoice(speaking: Boolean, time: Double) = follower.onVoice(speaking, time)

    fun onHeard(h: Heard) {
        if (!running) return
        clockOffset = now() - (h.timeSec + h.ms / 1000.0) - MIC_DELAY
        val move = follower.onText(h.text, h.timeSec, h.final)
        steady = move?.reason == MoveReason.PHRASE
        // what people say is private: it goes to the phone's log only while testing
        if (settings.showHeard) Log.d("Prompter.Follow", "%.1f%s %d ms: %s | %s".format(h.timeSec, if (h.final) "*" else "", h.ms, h.text,
            move?.let { "${script.tokens[it.matched].word.raw} ${it.reason}" } ?: "hold"))
        if (move != null) {
            publish()
        }
    }

    val expected get() = follower.expected()

    /** Words before this one fade: only what was surely said, so the fading never runs ahead of the voice. */
    fun said(predict: Boolean): Double =
        if (isEmpty) 0.0 else maxOf(saying(predict) - 1, matcher.position.toDouble().coerceAtMost(matcher.scene.last + 0.999))

    /** The word being said right now, with a fraction. */
    private fun saying(predict: Boolean): Double =
        if (isEmpty) 0.0 else if (predict) follower.saying(clock()) else matcher.position.toDouble().coerceAtMost(matcher.scene.last + 0.999)

    /** The word to keep on the reading line: a little past the one being said, because eyes run ahead of the voice. */
    fun heading(predict: Boolean, springLag: Double, eyeLeadSec: Double): Double {
        if (isEmpty) return 0.0
        val eyes = eyeLeadSec * follower.usualSpeed
        return when {
            predict || matcher.atSceneEnd -> follower.heading(clock(), springLag, eyes)
            else -> (saying(false) + eyes).coerceAtMost(matcher.scene.last + 0.999)
        }
    }

    /** Time on the recording's clock. While paused nothing is being said, so it does not matter that it runs on. */
    private fun clock() = now() - clockOffset
    private fun now() = SystemClock.elapsedRealtimeNanos() / 1e9

    fun command(c: Command) {
        when (c) {
            Command.START, Command.RESUME -> running = true
            Command.PAUSE -> running = false
            Command.TOGGLE -> running = !running
            Command.NEXT_SENTENCE -> manual { matcher.nextSentence() }
            Command.PREV_SENTENCE -> manual { matcher.previousSentence() }
            Command.NEXT_SCENE -> manual { matcher.nextScene() }
            Command.PREV_SCENE -> manual { matcher.previousScene() }
            Command.RESTART -> manual { matcher.moveTo(0); elapsed = 0 }
        }
    }

    /** The reader dragged the text (or auto-scroll moved it): continue from there. */
    fun moveTo(token: Int, scroll: Boolean = true) {
        matcher.moveTo(token)
        byHand()
        publish(scroll)
    }

    private fun manual(change: () -> Unit) {
        if (isEmpty) return
        change()
        byHand()
        publish()
    }

    private fun byHand() {
        follower.onManualMove()
        steady = false
    }

    private companion object {
        /** Sound is already this old (s) when Android hands it over. */
        const val MIC_DELAY = 0.1
    }

    private fun publish(scroll: Boolean = true) {
        if (isEmpty) return
        atSceneEnd = matcher.atSceneEnd
        sceneIndex = matcher.sceneIndex
        position = if (matcher.atSceneEnd) matcher.scene.last else matcher.position
        if (scroll) moves++
    }
}
