package app.prompter

import android.app.Application
import app.prompter.data.ScriptStore
import app.prompter.data.SettingsStore
import app.prompter.session.PrompterSession
import app.prompter.sync.SyncServer
import app.prompter.voice.VoiceEngine
import java.io.File

/** Holds everything that must survive rotation and screen changes. */
class PrompterApp : Application() {
    lateinit var scripts: ScriptStore; private set
    lateinit var settings: SettingsStore; private set
    lateinit var voice: VoiceEngine; private set
    lateinit var sync: SyncServer; private set

    /** The script on screen right now, if any. Main thread only. */
    var session: PrompterSession? = null

    override fun onCreate() {
        super.onCreate()
        scripts = ScriptStore(File(filesDir, "scripts"))
        settings = SettingsStore(this)
        voice = VoiceEngine(this)
        sync = SyncServer(this)
        if (scripts.scripts.value.isEmpty() && !getSharedPreferences("app", MODE_PRIVATE).getBoolean("sampleAdded", false)) {
            scripts.create("Жишээ скрипт", assets.open("sample.txt").bufferedReader().readText())
            getSharedPreferences("app", MODE_PRIVATE).edit().putBoolean("sampleAdded", true).apply()
        }
    }
}
