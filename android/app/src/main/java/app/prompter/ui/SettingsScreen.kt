package app.prompter.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.prompter.R
import app.prompter.data.FollowMode
import app.prompter.data.Sensitivity
import app.prompter.data.Settings
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(s: Settings, version: String, update: ((Settings) -> Settings) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.settings), onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val seconds = stringResource(R.string.u_seconds)
            Header(stringResource(R.string.language))
            Choice(listOf("mn" to "Монгол", "en" to "English"), s.language) { v -> update { it.copy(language = v) } }

            Header(stringResource(R.string.s_following))
            Choice(listOf(FollowMode.VOICE to stringResource(R.string.s_voice), FollowMode.AUTO_SCROLL to stringResource(R.string.s_steady), FollowMode.MANUAL to stringResource(R.string.s_hand)), s.mode) { v -> update { it.copy(mode = v) } }
            Text(stringResource(R.string.s_sensitivity), Modifier.padding(top = 8.dp))
            Choice(listOf(Sensitivity.LOW to stringResource(R.string.s_careful), Sensitivity.MEDIUM to stringResource(R.string.s_normal), Sensitivity.HIGH to stringResource(R.string.s_eager)), s.sensitivity) { v -> update { it.copy(sensitivity = v) } }
            Number(stringResource(R.string.s_ahead), s.lookAhead, 5..40, stringResource(R.string.u_words)) { v -> update { it.copy(lookAhead = v) } }
            Toggle(stringResource(R.string.s_glide), s.scrollAhead, stringResource(R.string.s_glide_detail)) { v -> update { it.copy(scrollAhead = v) } }
            Number(stringResource(R.string.s_lead), s.eyeLead, 0..20, show = { "${it / 10}.${it % 10}$seconds" }) { v -> update { it.copy(eyeLead = v) } }
            Number(stringResource(R.string.s_steady_speed), s.autoScrollWpm, 60..220, stringResource(R.string.u_wpm)) { v -> update { it.copy(autoScrollWpm = v) } }

            Header(stringResource(R.string.s_text))
            Number(stringResource(R.string.s_size_landscape), s.fontLandscape, 18..120) { v -> update { it.copy(fontLandscape = v) } }
            Number(stringResource(R.string.s_size_portrait), s.fontPortrait, 18..120) { v -> update { it.copy(fontPortrait = v) } }
            Number(stringResource(R.string.s_line_spacing), (s.lineHeight * 100).roundToInt(), 100..200, "%") { v -> update { it.copy(lineHeight = v / 100f) } }
            Number(stringResource(R.string.s_margin), s.marginPercent, 0..25, "%") { v -> update { it.copy(marginPercent = v) } }
            Toggle(stringResource(R.string.s_bold), s.bold) { v -> update { it.copy(bold = v) } }
            Toggle(stringResource(R.string.s_fade), s.fadeRead) { v -> update { it.copy(fadeRead = v) } }

            Header(stringResource(R.string.s_camera))
            Choice(listOf(true to stringResource(R.string.s_above), false to stringResource(R.string.s_below)), s.phoneAboveLens) { v -> update { it.copy(phoneAboveLens = v) } }
            Number(stringResource(R.string.s_reading_line), s.readingLine, 10..90, stringResource(R.string.u_from_top)) { v ->
                update { if (it.phoneAboveLens) it.copy(readingLineAbove = v) else it.copy(readingLineBelow = v) }
            }
            Toggle(stringResource(R.string.s_portrait), s.portrait) { v -> update { it.copy(portrait = v) } }
            Toggle(stringResource(R.string.s_mirror_h), s.mirrorHorizontal) { v -> update { it.copy(mirrorHorizontal = v) } }
            Toggle(stringResource(R.string.s_mirror_v), s.mirrorVertical) { v -> update { it.copy(mirrorVertical = v) } }
            Toggle(stringResource(R.string.s_brightness), s.maxBrightness) { v -> update { it.copy(maxBrightness = v) } }
            Number(stringResource(R.string.s_countdown), s.countdown, 0..10, stringResource(R.string.u_seconds)) { v -> update { it.copy(countdown = v) } }

            Header(stringResource(R.string.s_testing))
            Toggle(stringResource(R.string.s_show_heard), s.showHeard, stringResource(R.string.s_show_heard_detail)) { v -> update { it.copy(showHeard = v) } }
            Toggle(stringResource(R.string.s_save_sound), s.saveSessions, stringResource(R.string.s_save_sound_detail)) { v -> update { it.copy(saveSessions = v) } }

            Header(stringResource(R.string.about))
            Text(stringResource(R.string.about_text))
            Text(stringResource(R.string.about_version, version), color = MaterialTheme.colorScheme.onSurfaceVariant)
            var credits by remember { mutableStateOf<String?>(null) }
            val context = LocalContext.current
            TextButton({ credits = if (credits == null) context.assets.open("NOTICES.txt").bufferedReader().readText() else null }) { Text(stringResource(R.string.about_credits)) }
            credits?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("", Modifier.padding(bottom = 24.dp))
        }
    }
}

@Composable
private fun Header(text: String) =
    Text(text, Modifier.padding(top = 20.dp, bottom = 4.dp), color = Amber, style = MaterialTheme.typography.titleMedium)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(options: List<Pair<T, String>>, value: T, onPick: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((v, label) in options) FilterChip(selected = v == value, onClick = { onPick(v) }, label = { Text(label) })
    }

@Composable
private fun Number(label: String, value: Int, range: IntRange, unit: String = "", show: (Int) -> String = { "$it$unit" }, onChange: (Int) -> Unit) = Column(Modifier.fillMaxWidth()) {
    Row { Text(label, Modifier.weight(1f)); Text(show(value), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    Slider(value.toFloat(), { onChange(it.roundToInt()) }, valueRange = range.first.toFloat()..range.last.toFloat())
}

@Composable
fun Toggle(label: String, value: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onCheckedChange = null)
    }
