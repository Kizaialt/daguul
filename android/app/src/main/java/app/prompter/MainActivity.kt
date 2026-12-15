package app.prompter

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.prompter.core.ImportedText
import app.prompter.core.TextFiles
import app.prompter.data.SettingsStore
import app.prompter.data.StoredScript
import app.prompter.session.Command
import app.prompter.session.PrompterSession
import app.prompter.ui.AppTheme
import app.prompter.ui.Draft
import app.prompter.ui.EditScreen
import app.prompter.ui.PrompterScreen
import app.prompter.ui.ScriptsScreen
import app.prompter.ui.SettingsScreen
import app.prompter.ui.SyncScreen
import java.util.Locale

private enum class Screen { SCRIPTS, PROMPTER, EDIT, SYNC, SETTINGS }

class MainActivity : ComponentActivity() {
    private val app get() = application as PrompterApp
    private var screen by mutableStateOf(Screen.SCRIPTS)
    private var draft by mutableStateOf<Draft?>(null)
    private var longPressDone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (app.session != null) screen = Screen.PROMPTER
        if (savedInstanceState?.getBoolean("settings") == true) screen = Screen.SETTINGS
        if (savedInstanceState == null) receive(intent)
        setContent {
            AppTheme {
                val scripts by app.scripts.scripts.collectAsStateWithLifecycle()
                val settings by app.settings.settings.collectAsStateWithLifecycle()
                BackHandler(enabled = screen != Screen.SCRIPTS && screen != Screen.EDIT) { back() }
                LaunchedEffect(screen, settings.stayConnected) { connect() }
                LaunchedEffect(settings.language) { if (settings.language != shownLanguage) recreate() }
                LaunchedEffect(screen, settings.portrait) {
                    requestedOrientation = when {
                        screen != Screen.PROMPTER -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                        settings.portrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    }
                }
                Crossfade(screen, animationSpec = tween(220), label = "screen") { shown -> when {
                    // the session is remembered while this screen fades out after leaving it
                    shown == Screen.PROMPTER -> remember { app.session }?.let { PrompterScreen(app, it, settings, onExit = ::back) }
                    shown == Screen.EDIT -> remember { draft }?.let { d ->
                        EditScreen(
                            d, settings.paceWpm,
                            onSave = { save(d); close(d) },
                            onSaveAndRead = { read(save(d)); draft = null },
                            onShare = { share(d.title, d.body.text) },
                            onDiscard = { close(d) },
                        )
                    }
                    shown == Screen.SYNC -> SyncScreen(app.sync, settings.stayConnected, { on -> app.settings.update { it.copy(stayConnected = on) } }, onBack = ::back)
                    shown == Screen.SETTINGS -> SettingsScreen(settings, version(), app.settings::update, onBack = ::back)
                    else -> ScriptsScreen(
                        scripts,
                        settings.paceWpm,
                        onOpen = ::read,
                        onNew = { write(Draft(null, "", "")) },
                        onEdit = { write(Draft(it, it.title, it.body)) },
                        onShare = { share(it.title, it.body) },
                        onDelete = { app.scripts.delete(it.id) },
                        onSync = { screen = Screen.SYNC },
                        onSettings = { screen = Screen.SETTINGS },
                    )
                } }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        connect()
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
        // leaving the app while writing must not lose anything
        draft?.let { d -> if (d.changed && !d.empty) d.saved(save(d)) }
        visible = false
        if (!isChangingConfigurations) app.sync.stop()
    }

    private var visible = false
    private var shownLanguage = ""

    /** The PC can reach the phone only while its screen is open, unless the user chose to stay connected. */
    private fun connect() {
        if (visible && (screen == Screen.SYNC || app.settings.settings.value.stayConnected)) app.sync.start() else app.sync.stop()
    }

    override fun attachBaseContext(base: Context) {
        shownLanguage = SettingsStore(base).settings.value.language
        val locale = Locale.forLanguageTag(shownLanguage)
        Locale.setDefault(locale)
        super.attachBaseContext(base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(locale) }))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("settings", screen == Screen.SETTINGS)      // stay there when the language changes
    }

    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    // ---- writing, and text coming in from or going out to other apps ----

    private fun read(s: StoredScript) {
        app.session = PrompterSession(s, app.settings.settings.value)
        screen = Screen.PROMPTER
    }

    private fun write(d: Draft) {
        draft = d
        screen = Screen.EDIT
    }

    private fun save(d: Draft): StoredScript {
        val old = d.original
        return (if (old == null) null else app.scripts.update(old.id, d.title, d.body.text)) ?: app.scripts.create(d.title, d.body.text)
    }

    private fun close(d: Draft) {
        if (draft === d || draft == null) { draft = null; screen = Screen.SCRIPTS }
    }

    private fun share(title: String, body: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, body)
        startActivity(Intent.createChooser(send, title.ifBlank { getString(R.string.share) }))
    }

    /** Text or a file from another app opens as a new, not yet saved script, so the user sees it first. */
    private fun receive(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> null
            else -> return
        }
        @Suppress("DEPRECATION")
        val file: Uri? = intent.getParcelableExtra(Intent.EXTRA_STREAM) ?: intent.data
        val result = runCatching {
            if (file != null && file.scheme == "content") readFile(file)
            else ImportedText(intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty(), text?.toString().orEmpty().trim())
        }
        intent.action = null                        // once only, not again after a rotation
        result.onSuccess {
            if (it.body.isBlank()) return
            draft?.let { d -> if (d.changed && !d.empty) save(d) }
            if (screen == Screen.PROMPTER) back()
            write(Draft(null, it.title, it.body))
        }.onFailure {
            Log.e("Prompter", "could not read the shared file", it)
            Toast.makeText(this, explain(it), Toast.LENGTH_LONG).show()
        }
    }

    private fun explain(e: Throwable) = getString(when ((e as? TextFiles.Unreadable)?.why) {
        TextFiles.Why.OLD_WORD -> R.string.file_old_word
        TextFiles.Why.PDF -> R.string.file_pdf
        TextFiles.Why.EMPTY -> R.string.file_empty
        TextFiles.Why.NOT_TEXT -> R.string.file_not_text
        TextFiles.Why.TOO_LARGE -> R.string.file_too_large
        null -> R.string.file_failed
    })

    private fun readFile(uri: Uri): ImportedText {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment ?: "Script"
        val bytes = contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_FILE) throw TextFiles.Unreadable(TextFiles.Why.TOO_LARGE)
            }
            out.toByteArray()
        } ?: error("no stream")
        return TextFiles.read(name, bytes)
    }

    private fun saveProgress() {
        app.session?.let { s ->
            val finished = s.position >= s.script.tokens.lastIndex
            app.scripts.setLastPos(s.stored.id, if (finished) 0 else s.position)
        }
    }

    private fun back() {
        if (screen == Screen.PROMPTER) {
            saveProgress()
            app.session = null
        }
        screen = Screen.SCRIPTS
    }

    // ---- volume buttons, Bluetooth remotes and keyboards ----

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val session = app.session
        if (screen != Screen.PROMPTER || session == null) return super.dispatchKeyEvent(event)
        val (short, long) = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> Command.NEXT_SENTENCE to Command.NEXT_SCENE
            KeyEvent.KEYCODE_VOLUME_UP -> Command.PREV_SENTENCE to Command.PREV_SCENE
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_ENTER,
            -> Command.NEXT_SENTENCE to null
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT -> Command.PREV_SENTENCE to null
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_SPACE,
            -> Command.TOGGLE to null
            KeyEvent.KEYCODE_MEDIA_NEXT -> Command.NEXT_SCENE to null
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> Command.PREV_SCENE to null
            else -> return super.dispatchKeyEvent(event)
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> when {
                event.repeatCount == 0 -> longPressDone = false
                long != null && !longPressDone && event.eventTime - event.downTime >= 500 -> {
                    longPressDone = true
                    session.command(long)
                }
            }
            KeyEvent.ACTION_UP -> if (!longPressDone) session.command(short)
        }
        return true
    }

    private companion object {
        const val MAX_FILE = 10_000_000
    }
}
