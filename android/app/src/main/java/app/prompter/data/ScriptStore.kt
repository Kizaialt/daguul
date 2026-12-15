package app.prompter.data

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class StoredScript(
    val id: String,
    val title: String,
    val body: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Word index where reading stopped; 0 = from the top. */
    val lastPos: Int = 0,
    val schema: Int = 1,
)

@Serializable
data class Backup(val app: String = "prompter", val schema: Int = 1, val exportedAt: Long, val scripts: List<StoredScript>)

/** One JSON file per script. Safe to call from any thread (the sync server writes from its own). */
class ScriptStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _scripts = MutableStateFlow<List<StoredScript>>(emptyList())
    val scripts: StateFlow<List<StoredScript>> = _scripts

    init {
        dir.mkdirs()
        _scripts.value = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
            runCatching { json.decodeFromString<StoredScript>(f.readText()) }
                .onFailure { Log.e("Prompter", "unreadable script file ${f.name}", it) }.getOrNull()
        }.sortedByDescending { it.updatedAt }
    }

    fun get(id: String) = _scripts.value.firstOrNull { it.id == id }

    @Synchronized fun create(title: String, body: String): StoredScript {
        val now = System.currentTimeMillis()
        return save(StoredScript(UUID.randomUUID().toString(), title.ifBlank { defaultTitle(body) }, body, now, now))
    }

    @Synchronized fun update(id: String, title: String, body: String): StoredScript? {
        val old = get(id) ?: return null
        return save(old.copy(title = title.ifBlank { defaultTitle(body) }, body = body, updatedAt = System.currentTimeMillis(),
            lastPos = if (body == old.body) old.lastPos else 0))
    }

    @Synchronized fun setLastPos(id: String, pos: Int) {
        get(id)?.let { if (it.lastPos != pos) save(it.copy(lastPos = pos)) }
    }

    @Synchronized fun delete(id: String) {
        File(dir, "$id.json").delete()
        _scripts.value = _scripts.value.filter { it.id != id }
    }

    fun backup(): String = Json { encodeDefaults = true; prettyPrint = true }
        .encodeToString(Backup(exportedAt = System.currentTimeMillis(), scripts = _scripts.value))

    /** Brings back scripts from a backup. A script on the phone is replaced only by a newer version. Returns how many came in. */
    @Synchronized fun restore(text: String): Int {
        val b = json.decodeFromString<Backup>(text)
        require(b.app == "prompter") { "not a Prompter backup" }
        // ids become file names, so nothing but plain ids may pass
        require(b.scripts.all { SAFE_ID.matches(it.id) }) { "damaged backup" }
        val incoming = b.scripts.filter { s -> get(s.id).let { it == null || it.updatedAt < s.updatedAt } }
        incoming.forEach(::save)
        return incoming.size
    }

    private fun save(s: StoredScript): StoredScript {
        val tmp = File(dir, "${s.id}.tmp")
        tmp.writeText(json.encodeToString(s))
        check(tmp.renameTo(File(dir, "${s.id}.json"))) { "could not save the script" }
        _scripts.value = (_scripts.value.filter { it.id != s.id } + s).sortedByDescending { it.updatedAt }
        return s
    }

    private companion object {
        val SAFE_ID = Regex("[A-Za-z0-9-]{1,64}")
    }

    private fun defaultTitle(body: String) =
        body.lineSequence().map { it.trim().trimStart('#', '(', ' ') }.firstOrNull { it.isNotEmpty() }?.take(40) ?: "Гарчиггүй"
}
