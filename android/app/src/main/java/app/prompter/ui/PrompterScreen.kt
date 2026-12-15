package app.prompter.ui

import android.Manifest
import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.prompter.PrompterApp
import app.prompter.R
import app.prompter.core.Script
import app.prompter.core.SpanKind
import app.prompter.data.FollowMode
import app.prompter.data.Settings
import app.prompter.session.Command
import app.prompter.session.PrompterSession
import app.prompter.voice.VoiceStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The reading screen. The text is laid out once; afterwards only a vertical offset changes. */
@Composable
fun PrompterScreen(app: PrompterApp, session: PrompterSession, settings: Settings, onExit: () -> Unit) {
    val voiceStatus by app.voice.status.collectAsStateWithLifecycle()
    val speaking by app.voice.speaking.collectAsStateWithLifecycle()
    var countdown by remember(session) { mutableIntStateOf(if (session.elapsed == 0 && !session.running) settings.countdown else 0) }
    var visible by remember { mutableStateOf(false) }
    var micRefused by remember { mutableStateOf(false) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micRefused = !granted
        if (granted) { app.voice.stop(); session.running = true }
    }

    FullScreen(settings.maxBrightness)
    LifecycleStartEffect(session) {
        visible = true
        onStopOrDispose { visible = false; session.running = false }
    }
    LaunchedEffect(session) {
        while (countdown > 0) { delay(1000); countdown = (countdown - 1).coerceAtLeast(0) }
        if (session.elapsed == 0) session.running = true
    }
    val listening = visible && session.running && countdown == 0 && settings.mode == FollowMode.VOICE
    DisposableEffect(listening) {
        if (listening) {
            session.newRecording()
            app.voice.expected = session.expected
            app.voice.onVoice = session::onVoice
            app.voice.onHeard = { session.onHeard(it); app.voice.steady = session.steady; app.voice.expected = session.expected }
            app.voice.start(settings.saveSessions)
            if (app.voice.status.value == VoiceStatus.NO_PERMISSION) {
                session.running = false
                askMic.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        onDispose { if (listening) { app.voice.stop(); app.voice.onHeard = null; app.voice.onVoice = null } }
    }
    LaunchedEffect(session.running) { while (session.running) { delay(1000); session.elapsed++ } }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).graphicsLayer {
            scaleX = if (settings.mirrorHorizontal) -1f else 1f
            scaleY = if (settings.mirrorVertical) -1f else 1f
        },
    ) {
        val density = LocalDensity.current
        val landscape = maxWidth > maxHeight
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val cutout = WindowInsets.displayCutout
        val direction = LocalLayoutDirection.current
        val side = maxOf(width * settings.marginPercent / 100, cutout.getLeft(density, direction), cutout.getRight(density, direction))
        val textSize = if (landscape) settings.fontLandscape else settings.fontPortrait
        val measurer = rememberTextMeasurer(1)
        val layout = remember(session, textSize, settings.lineHeight, settings.bold, width, side) {
            measurer.measure(
                styled(session.script),
                TextStyle(color = Color.White, fontFamily = Noto, fontSize = textSize.sp, lineHeight = settings.lineHeight.em,
                    fontWeight = if (settings.bold) FontWeight.SemiBold else FontWeight.Normal),
                overflow = TextOverflow.Visible,
                constraints = Constraints(maxWidth = (width - 2 * side).coerceAtLeast(100)),
            )
        }
        val set = app.settings::update
        ReadingSurface(
            session, settings, layout, side.toFloat(), readingY = height * settings.readingLine / 100f,
            active = session.running && countdown == 0,
            onTap = { if (countdown > 0) countdown = 0 else session.command(Command.TOGGLE) },
            textSize = textSize,
            onTextSize = { v -> if (v != textSize) set { if (landscape) it.copy(fontLandscape = v) else it.copy(fontPortrait = v) } },
        )

        Hud(session, settings, voiceStatus, speaking, Modifier.align(Alignment.TopCenter).padding(horizontal = with(density) { side.toDp() }))
        if (settings.showHeard) Heard(app, Modifier.align(Alignment.BottomCenter))

        val problem = when (voiceStatus) {
            VoiceStatus.MIC_SILENT -> stringResource(R.string.mic_silent)
            VoiceStatus.FAILED -> stringResource(R.string.voice_failed)
            else -> null
        }
        if (session.isEmpty) Text(stringResource(R.string.nothing_to_read), Modifier.align(Alignment.Center), color = Color.White, fontSize = 24.sp, fontFamily = Noto)
        Countdown(countdown, Modifier.align(Alignment.Center))

        val barOnTop = settings.readingLine >= 45
        AnimatedVisibility(
            !session.running && countdown == 0, Modifier.align(if (barOnTop) Alignment.TopCenter else Alignment.BottomCenter),
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { if (barOnTop) -it else it },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { if (barOnTop) -it else it },
        ) { PausedBar(app, session, settings, landscape, onExit) }

        val hint = when {
            micRefused -> stringResource(R.string.mic_needed)
            !session.running || countdown > 0 -> null
            problem != null && settings.mode == FollowMode.VOICE -> problem
            else -> null
        }
        var lastHint by remember { mutableStateOf("") }
        if (hint != null) lastHint = hint
        AnimatedVisibility(hint != null, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) {
            Pill(lastHint, Color(0xFFEF5350), Modifier)
        }
    }
}

/** Each number grows in softly and fades out; the text stays readable behind it. */
@Composable
private fun Countdown(value: Int, modifier: Modifier) {
    if (value <= 0) return
    val t = remember(value) { Animatable(0f) }
    LaunchedEffect(value) { t.animateTo(1f, tween(950, easing = LinearEasing)) }
    Text("$value", modifier.graphicsLayer {
        val appear = (t.value / 0.2f).coerceAtMost(1f)
        val leave = ((t.value - 0.65f) / 0.35f).coerceIn(0f, 1f)
        alpha = appear * (1 - leave) * 0.9f
        scaleX = 0.85f + 0.15f * appear + 0.1f * leave
        scaleY = scaleX
    }, color = Amber, fontSize = 110.sp, fontFamily = Noto, fontWeight = FontWeight.SemiBold)
}

private fun styled(script: Script) = buildAnnotatedString {
    append(script.display)
    for (s in script.spans) addStyle(
        if (s.kind == SpanKind.TITLE) SpanStyle(color = Amber, fontSize = 0.6.em)
        else SpanStyle(color = NoteBlue, fontSize = 0.7.em, fontStyle = FontStyle.Italic),
        s.start, s.end,
    )
}

@Composable
private fun Hud(session: PrompterSession, settings: Settings, status: VoiceStatus, speaking: Boolean, modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp).graphicsLayer { alpha = 0.75f }, verticalAlignment = Alignment.CenterVertically) {
        val scene = session.script.scenes[session.sceneIndex]
        val count = session.script.scenes.size
        Text(if (count > 1) "${session.sceneIndex + 1}/$count ${scene.title}" else scene.title, Modifier.weight(1f), color = Color.LightGray, fontSize = 13.sp, fontFamily = Noto, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(clock(session.elapsed), color = Color.LightGray, fontSize = 13.sp, fontFamily = Noto)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.time_left, clock(session.wordsLeft * 60 / settings.paceWpm)), Modifier.padding(end = 10.dp), color = Color.LightGray, fontSize = 13.sp, fontFamily = Noto)
            val color = when (status) {
                VoiceStatus.OFF, VoiceStatus.LOADING -> Color(0xFF757575)
                VoiceStatus.LISTENING -> if (speaking) Color(0xFF69F0AE) else Color(0xFF2E7D32)
                else -> Color(0xFFEF5350)
            }
            Box(Modifier.size(11.dp).background(color, CircleShape))
        }
    }
}

@Composable
private fun Heard(app: PrompterApp, modifier: Modifier) {
    val pass by app.voice.lastPass.collectAsStateWithLifecycle()
    pass?.let { Text("${it.ms} ms  ${it.text}", modifier.background(Color(0xCC000000)).padding(4.dp), color = Color(0xFF69F0AE), fontSize = 14.sp, fontFamily = Noto, maxLines = 2) }
}

@Composable
private fun Pill(text: String, color: Color, modifier: Modifier) =
    Text(text, modifier.padding(12.dp).background(Color(0xEE222222), RoundedCornerShape(50)).padding(horizontal = 22.dp, vertical = 10.dp), color = color, fontSize = 18.sp, fontFamily = Noto)

@Composable
private fun PausedBar(app: PrompterApp, session: PrompterSession, settings: Settings, landscape: Boolean, onExit: () -> Unit, modifier: Modifier = Modifier) {
    val set = app.settings::update
    fun size(by: Int) = set { if (landscape) it.copy(fontLandscape = (it.fontLandscape + by).coerceIn(18, 120)) else it.copy(fontPortrait = (it.fontPortrait + by).coerceIn(18, 120)) }
    fun line(by: Int) = set { if (it.phoneAboveLens) it.copy(readingLineAbove = (it.readingLineAbove + by).coerceIn(10, 90)) else it.copy(readingLineBelow = (it.readingLineBelow + by).coerceIn(10, 90)) }
    Row(
        modifier.fillMaxWidth().background(Color(0xE6141414)).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(onExit) { Text(stringResource(R.string.exit)) }
        Button({ session.command(Command.RESUME) }) { Text(stringResource(if (session.elapsed == 0) R.string.start else R.string.resume)) }
        FilledTonalButton({ session.command(Command.RESTART) }) { Text(stringResource(R.string.restart)) }
        FilledTonalButton({ session.command(Command.PREV_SCENE) }) { Text(stringResource(R.string.previous_scene)) }
        FilledTonalButton({ session.command(Command.NEXT_SCENE) }) { Text(stringResource(R.string.next_scene)) }
        FilledTonalButton({ size(-2) }) { Text("A−") }
        FilledTonalButton({ size(2) }) { Text("A+") }
        FilledTonalButton({ line(-5) }) { Text(stringResource(R.string.line_up)) }
        FilledTonalButton({ line(5) }) { Text(stringResource(R.string.line_down)) }
    }
}

@Composable
private fun FullScreen(maxBrightness: Boolean) {
    val window = (LocalContext.current as Activity).window
    DisposableEffect(maxBrightness) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = if (maxBrightness) 1f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
}
