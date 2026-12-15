package app.prompter.ui

import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import app.prompter.core.Script
import app.prompter.data.FollowMode
import app.prompter.data.Settings
import app.prompter.session.PrompterSession
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.floor

/** Where every word sits, so a word index with a fraction becomes a place on the page. */
class WordMap(private val script: Script, private val layout: TextLayoutResult) {
    private val n = script.tokens.size
    private val lineOf = IntArray(n) { layout.getLineForOffset(script.tokens[it].start) }
    private val left = FloatArray(n) { layout.getHorizontalPosition(script.tokens[it].start, true) }
    private val right = FloatArray(n) { layout.getBoundingBox(script.tokens[it].end - 1).right }

    fun lineTop(word: Double) = layout.getLineTop(lineOf[index(word)])
    fun lineBottom(word: Double) = layout.getLineBottom(lineOf[index(word)])

    /** The vertical place to keep on the reading line: slides from a line's top to its bottom as it is read. */
    fun y(word: Double): Float {
        if (n == 0) return 0f
        val i = index(word)
        val here = anchor(i)
        val next = if (i + 1 < n) anchor(i + 1) else layout.getLineBottom(lineOf[i])
        return here + (next - here) * (word - i).toFloat().coerceIn(0f, 1f)
    }

    /** How far into its line the reader is. */
    fun x(word: Double): Float {
        val i = index(word)
        return left[i] + (right[i] - left[i]) * (word - i).toFloat().coerceIn(0f, 1f)
    }

    private fun index(word: Double) = floor(word).toInt().coerceIn(0, n - 1)
    private fun anchor(i: Int): Float {
        val top = layout.getLineTop(lineOf[i])
        return top + (layout.getLineBottom(lineOf[i]) - top) * (left[i] / layout.size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    /** First word on the line at [y], or the next one below when that line has none (a title or a note). */
    fun firstWordAt(y: Float): Int {
        val start = layout.getLineStart(layout.getLineForVerticalPosition(y))
        return script.tokens.indexOfFirst { it.start >= start }.let { if (it < 0) n - 1 else it }
    }

    fun wordAt(p: Offset): Int {
        val offset = layout.getOffsetForPosition(p)
        return script.tokens.indexOfFirst { it.end > offset }.let { if (it < 0) n - 1 else it }
    }
}

/**
 * The moving text. It is laid out once; every frame only shifts it. The text glides toward where the reader is
 * (a damped spring, so it never jerks), words already said fade out, and the top and bottom edges dissolve.
 */
@Composable
fun ReadingSurface(
    session: PrompterSession,
    settings: Settings,
    layout: TextLayoutResult,
    side: Float,
    readingY: Float,
    active: Boolean,
    onTap: () -> Unit,
    onTextSize: (Int) -> Unit,
    textSize: Int,
    modifier: Modifier = Modifier,
) {
    val map = remember(layout) { WordMap(session.script, layout) }
    val current by rememberUpdatedState(settings)
    val size by rememberUpdatedState(textSize)
    val running by rememberUpdatedState(active)
    val tap by rememberUpdatedState(onTap)
    val resize by rememberUpdatedState(onTextSize)
    val maxY = layout.size.height.toFloat()

    var y by remember(session) { mutableFloatStateOf(Float.NaN) }     // the place in the text that sits on the reading line
    var read by remember(session) { mutableDoubleStateOf(0.0) }       // words said so far, for fading
    var dragging by remember { mutableStateOf(false) }

    LaunchedEffect(session, layout) {
        if (session.isEmpty) return@LaunchedEffect
        // a new layout (text size, rotation) starts right at the current word instead of flying there
        y = map.y(session.heading(current.scrollAhead, 0.0, current.eyeLead / 10.0))
        read = session.said(current.scrollAhead)
        var speed = 0f
        val line = map.lineBottom(0.0) - map.lineTop(0.0)
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            if (dragging) { speed = 0f; continue }
            if (current.mode == FollowMode.AUTO_SCROLL && running) {
                val perWord = maxY / session.script.tokens.size
                y = (y + dt * current.autoScrollWpm / 60f * perWord).coerceAtMost(maxY)
                map.firstWordAt(y).let { if (it != session.position) session.moveTo(it, scroll = false) }
                read = session.position.toDouble()
                continue
            }
            // look SPRING_LAG further ahead, because a damped spring trails a moving target by that much
            val goal = map.y(session.heading(current.scrollAhead, if (running) SPRING_LAG else 0.0, current.eyeLead / 10.0))
            speed += (STIFFNESS * (goal - y) - DAMPING * speed) * dt
            // a correction of a line or two glides instead of snapping; long jumps by hand stay quick
            if (abs(goal - y) < 4 * line) speed = speed.coerceIn(-line * MAX_LINES_PER_SECOND, line * MAX_LINES_PER_SECOND)
            y += speed * dt
            read += (session.said(current.scrollAhead) - read) * (1 - Math.exp(-10.0 * dt))
            if (!running && abs(goal - y) < 0.5f && abs(speed) < 1f) {
                // nothing moves: let the phone rest until something changes
                val seen = session.moves
                snapshotFlow { session.moves != seen || running || dragging }.first { it }
                last = withFrameNanos { it }
            }
        }
    }

    Canvas(
        modifier.fillMaxSize().clipToBounds()
            .pointerInput(Unit) {                                     // two fingers: text size
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val base = size
                    var zoom = 1f
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.count { it.pressed } >= 2) {
                            zoom *= e.calculateZoom()
                            resize((base * zoom).toInt().coerceIn(18, 120))
                            e.changes.forEach { it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            }
            .pointerInput(session, layout) {
                detectTapGestures(
                    onTap = { tap() },
                    onDoubleTap = { p -> if (!session.isEmpty) session.moveTo(map.wordAt(Offset(p.x - side, p.y - readingY + y))) },
                )
            }
            .draggable(
                rememberDraggableState { d -> y = (y - d).coerceIn(0f, maxY) },
                Orientation.Vertical,
                enabled = !session.isEmpty,
                onDragStarted = { dragging = true },
                onDragStopped = { velocity ->
                    AnimationState(y, -velocity).animateDecay(exponentialDecay(frictionMultiplier = 1.4f)) {
                        y = value.coerceIn(0f, maxY)
                        if (value !in 0f..maxY) cancelAnimation()
                    }
                    session.moveTo(map.firstWordAt(y))
                    read = session.position.toDouble()
                    dragging = false
                },
            ),
    ) {
        if (y.isNaN()) return@Canvas
        val top = readingY - y
        translate(side, top) { drawText(layout) }
        if (settings.fadeRead && !session.isEmpty) {
            val lineTop = top + map.lineTop(read)
            val lineBottom = top + map.lineBottom(read)
            if (lineTop > 0) drawRect(READ, Offset.Zero, Size(this.size.width, lineTop))
            // the line being read: fade up to the current word, with a soft edge
            val edge = side + map.x(read)
            val soft = 36.dp.toPx()
            drawRect(
                Brush.horizontalGradient(listOf(READ, Color.Transparent), edge - soft, edge),
                Offset(0f, lineTop), Size(edge, lineBottom - lineTop),
            )
        }
        dissolveEdges()
        marker(readingY, left = true)
        marker(readingY, left = false)
    }
}

private val READ = Color.Black.copy(alpha = 0.62f)
private const val STIFFNESS = 49f           // natural frequency 7 per second: settles in about half a second
private const val DAMPING = 14f             // critical: no bounce
private const val SPRING_LAG = 0.28         // = DAMPING / STIFFNESS
private const val MAX_LINES_PER_SECOND = 3f

private fun DrawScope.dissolveEdges() {
    val h = size.height * 0.13f
    val status = 28.dp.toPx()                // the status line stays clear of text
    drawRect(Color.Black, Offset.Zero, Size(size.width, status))
    drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), status, status + h), Offset(0f, status), Size(size.width, h))
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), size.height - h, size.height), Offset(0f, size.height - h), Size(size.width, h))
}

private fun DrawScope.marker(y: Float, left: Boolean) {
    val s = 11.dp.toPx()
    val x = if (left) 0f else size.width
    val tip = if (left) s else size.width - s
    drawPath(Path().apply { moveTo(x, y - s / 2); lineTo(tip, y); lineTo(x, y + s / 2); close() }, Amber.copy(alpha = 0.8f))
}
