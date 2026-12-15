package app.prompter.ui

import android.icu.text.DateFormat
import android.icu.text.RelativeDateTimeFormatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.prompter.R
import app.prompter.core.ScriptParser
import app.prompter.data.StoredScript
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ScriptsScreen(
    scripts: List<StoredScript>,
    paceWpm: Int,
    onOpen: (StoredScript) -> Unit,
    onNew: () -> Unit,
    onEdit: (StoredScript) -> Unit,
    onShare: (StoredScript) -> Unit,
    onDelete: (StoredScript) -> Unit,
    onSync: () -> Unit,
    onSettings: () -> Unit,
) {
    var deleting by remember { mutableStateOf<StoredScript?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(stringResource(R.string.scripts)) {
                TextButton(onSettings) { Text(stringResource(R.string.settings)) }
                TextButton(onSync) { Text(stringResource(R.string.pc)) }
            }
            if (scripts.isEmpty()) {
                Text(stringResource(R.string.no_scripts), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(scripts, key = { it.id }) { s ->
                    val words = remember(s.body) { ScriptParser.parse(s.body).tokens.size }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                            .combinedClickable(onClick = { onOpen(s) }, onLongClickLabel = stringResource(R.string.more), onLongClick = { menuFor = s.id })
                            .padding(start = 18.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Column(Modifier.weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium)
                        val age = ago(s.updatedAt, LocalConfiguration.current.locales[0])
                        val resume = if (s.lastPos > 0) stringResource(R.string.continues_at, s.lastPos) else ""
                        Text(stringResource(R.string.script_line, words, clock(words * 60 / paceWpm), age) + resume, color = MaterialTheme.colorScheme.onSurfaceVariant)
                      }
                      Box {
                        val more = stringResource(R.string.more_for, s.title)
                        TextButton({ menuFor = s.id }, Modifier.semantics { contentDescription = more }) { Text("⋮", fontSize = 24.sp) }
                        DropdownMenu(menuFor == s.id, { menuFor = null }) {
                            DropdownMenuItem({ Text(stringResource(R.string.edit)) }, { menuFor = null; onEdit(s) })
                            DropdownMenuItem({ Text(stringResource(R.string.share)) }, { menuFor = null; onShare(s) })
                            DropdownMenuItem({ Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }, { menuFor = null; deleting = s })
                        }
                      }
                    }
                }
            }
        }
        Button(onNew, Modifier.align(Alignment.BottomEnd).padding(20.dp).height(56.dp)) { Text(stringResource(R.string.new_button), fontSize = 17.sp) }
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_question, s.title)) },
            text = { Text(stringResource(R.string.delete_warning)) },
            confirmButton = { TextButton({ onDelete(s); deleting = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.keep)) } },
        )
    }
}

/** "4 цагийн өмнө", in the app's language. Android's own DateUtils goes back to the phone's language when the screen turns. */
private fun ago(time: Long, locale: Locale): String {
    val minutes = (System.currentTimeMillis() - time) / 60_000
    val words = RelativeDateTimeFormatter.getInstance(locale)
    fun last(n: Long, unit: RelativeDateTimeFormatter.RelativeUnit) = words.format(n.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
    return when {
        minutes < 1 -> words.format(RelativeDateTimeFormatter.Direction.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW)
        minutes < 60 -> last(minutes, RelativeDateTimeFormatter.RelativeUnit.MINUTES)
        minutes < 24 * 60 -> last(minutes / 60, RelativeDateTimeFormatter.RelativeUnit.HOURS)
        minutes < 7 * 24 * 60 -> last(minutes / (24 * 60), RelativeDateTimeFormatter.RelativeUnit.DAYS)
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(time))
    }
}
