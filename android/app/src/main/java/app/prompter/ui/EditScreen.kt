package app.prompter.ui

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.prompter.R
import app.prompter.core.ScriptParser
import app.prompter.data.StoredScript

/** A script being written. [original] is null for a new one. Kept by the activity, so nothing is lost when it stops. */
class Draft(original: StoredScript?, title: String, body: String) {
    var original by mutableStateOf(original); private set
    var title by mutableStateOf(title)
    var body by mutableStateOf(TextFieldValue(body, TextRange(body.length)))     // ready to go on at the end
    val changed get() = title != original?.title.orEmpty() || body.text != original?.body.orEmpty()
    val empty get() = body.text.isBlank()

    /** It was stored while still being edited. */
    fun saved(s: StoredScript) { original = s; title = s.title }

    /** Starts a new scene below the line the cursor is in, never in the middle of a sentence. */
    fun addScene() {
        val text = body.text
        if (text.isBlank()) { body = TextFieldValue("# ", TextRange(2)); return }
        val end = text.indexOf('\n', body.selection.max).let { if (it < 0) text.length else it }
        body = TextFieldValue(text.substring(0, end).trimEnd() + "\n\n# " + text.substring(end), TextRange(text.substring(0, end).trimEnd().length + 4))
    }

    /** Puts text where the cursor is, replacing a selection. */
    fun insert(text: String) {
        val s = body.selection
        val new = body.text.replaceRange(s.min, s.max, text)
        body = TextFieldValue(new, TextRange(s.min + text.length))
    }
}

@Composable
fun EditScreen(draft: Draft, paceWpm: Int, onSave: () -> Unit, onSaveAndRead: () -> Unit, onShare: () -> Unit, onDiscard: () -> Unit) {
    val context = LocalContext.current
    var asking by remember { mutableStateOf(false) }
    val leave = { if (draft.changed && !draft.empty) asking = true else onDiscard() }
    BackHandler { leave() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        TopBar(stringResource(if (draft.original == null) R.string.new_script else R.string.edit), leave) {
            if (draft.original != null && !draft.empty) TextButton(onShare) { Text(stringResource(R.string.share)) }
            Button(onSave, enabled = !draft.empty) { Text(stringResource(R.string.save)) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                draft.title, { draft.title = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.title)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                draft.body, { draft.body = it }, Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text(stringResource(R.string.body_hint), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            )
            val words = remember(draft.body.text) { ScriptParser.parse(draft.body.text).tokens.size }
            Text(stringResource(R.string.words_about, words, clock(words * 60 / paceWpm)), Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            TextButton({
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                if (!text.isNullOrBlank()) draft.insert(text)
            }) { Text(stringResource(R.string.paste)) }
            TextButton({ draft.addScene() }) { Text(stringResource(R.string.add_scene)) }
            Spacer(Modifier.weight(1f))
            if (!draft.empty) TextButton(onSaveAndRead) { Text(stringResource(R.string.read)) }
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.save_question)) },
        text = { Text(stringResource(R.string.unsaved)) },
        confirmButton = { TextButton({ asking = false; onSave() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton({ asking = false; onDiscard() }) { Text(stringResource(R.string.discard)) } },
    )
}
