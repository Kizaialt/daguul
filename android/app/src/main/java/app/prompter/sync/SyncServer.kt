package app.prompter.sync

import android.net.ConnectivityManager
import androidx.annotation.StringRes
import app.prompter.R
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.prompter.PrompterApp
import app.prompter.core.ScriptParser
import app.prompter.core.TextFiles
import app.prompter.data.StoredScript
import app.prompter.session.Command
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The web page the PC opens to write and send scripts. Runs while the PC screen is open, or the whole time the app is open
 * when the user asked for that. Needs the PIN on the screen, or the key of a computer that entered it before.
 */
class SyncServer(private val app: PrompterApp) {
    private val main = Handler(Looper.getMainLooper())
    private var server: Server? = null

    private val _pin = MutableStateFlow(newPin())
    val pin: StateFlow<String> = _pin
    private fun newPin() = "%04d".format(SecureRandom().nextInt(10000))

    /** A sentence for the PC screen; [detail] is a script's title or a number. */
    data class Event(@StringRes val id: Int, val detail: String = "")
    private val _event = MutableStateFlow<Event?>(null)
    /** Last thing that happened. */
    val event: StateFlow<Event?> = _event

    private val _port = MutableStateFlow<Int?>(null)
    /** Where the PC finds the page, while the server runs. */
    val port: StateFlow<Int?> = _port

    // Computers that entered the PIN once and were asked to be remembered. Only a hash of each key is kept.
    private val prefs = app.getSharedPreferences("paired", android.content.Context.MODE_PRIVATE)
    private val _paired = MutableStateFlow(prefs.all.size)
    val paired: StateFlow<Int> = _paired

    private fun hash(key: String) = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun pair(name: String): String {
        val key = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(hash(key), name.take(60)).apply()
        _paired.value = prefs.all.size
        return key
    }

    fun forgetPaired() {
        prefs.edit().clear().apply()
        _paired.value = 0
    }

    fun start(): Boolean {
        if (server != null) return true
        for (port in 8080..8089) {
            val s = Server(port)
            if (runCatching { s.start(10_000, true) }.isSuccess) {
                server = s
                _port.value = port
                return true
            }
        }
        Log.e(TAG, "no free port between 8080 and 8089")
        return false
    }

    fun stop() {
        server?.stop()
        server = null
        _port.value = null
        _event.value = null
    }

    /** The phone's Wi-Fi address (or its hotspot address when the PC joins the phone). */
    fun address(): String? {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val wifi = cm.getLinkProperties(cm.activeNetwork)
        val fromWifi = wifi?.takeIf { it.interfaceName?.startsWith("wlan") == true }?.linkAddresses
            ?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull { !it.isLoopbackAddress }
        val ip = fromWifi ?: runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { i -> i.isUp && listOf("wlan", "ap", "swlan", "softap").any { i.name.startsWith(it) } }
                .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull()
        }.getOrNull()
        return ip?.hostAddress
    }

    private inner class Server(port: Int) : NanoHTTPD(port) {
        private var wrongPins = 0
        private var lockedUntil = 0L

        override fun serve(session: IHTTPSession): Response {
            val response = runCatching { route(session) }.getOrElse {
                Log.e(TAG, "${session.method} ${session.uri}", it)
                error(Response.Status.INTERNAL_ERROR, "phone error")
            }
            response.addHeader("Cache-Control", "no-store")
            response.addHeader("X-Content-Type-Options", "nosniff")
            response.addHeader("X-Frame-Options", "DENY")
            response.addHeader("Content-Security-Policy", "default-src 'none'; connect-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; base-uri 'none'; form-action 'none'")
            return response
        }

        private fun route(s: IHTTPSession): Response {
            if (s.uri == "/") {
                return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", app.assets.open("editor/index.html").bufferedReader().readText().replace("__LANG__", app.settings.settings.value.language))
            }
            if (!s.uri.startsWith("/api/")) return error(Response.Status.NOT_FOUND, "not found")
            if (s.uri == "/api/hello") return ok(buildJsonObject { put("app", "prompter") }.toString())
            val body = readBody(s) ?: return error(Response.Status.BAD_REQUEST, "TOO_LARGE")
            val known = s.headers["x-key"]?.let { prefs.contains(hash(it)) } ?: false
            if (!known && s.headers["x-pin"].isNullOrEmpty()) return error(Response.Status.UNAUTHORIZED, "pin")
            if (!known) synchronized(this) {
                val now = System.currentTimeMillis()
                if (now < lockedUntil) return error(Response.Status.FORBIDDEN, "locked")
                if (s.headers["x-pin"] != _pin.value) {
                    if (++wrongPins >= 5) { lockedUntil = now + 60_000; wrongPins = 0; _pin.value = newPin() }
                    return error(Response.Status.UNAUTHORIZED, "pin")
                }
                wrongPins = 0
            }
            if (_event.value == null) _event.value = Event(R.string.pc_connected)
            if (s.uri == "/api/pair" && s.method == Method.POST) {
                return ok(buildJsonObject { put("key", pair(json(body).text("name").ifBlank { "PC" })) }.toString())
            }
            val id = s.uri.removePrefix("/api/scripts/").takeIf { it != s.uri }
            return when {
                s.uri == "/api/scripts" && s.method == Method.GET -> ok(JsonArray(app.scripts.scripts.value.map { summary(it) }).toString())
                s.uri == "/api/scripts" && s.method == Method.POST -> {
                    val o = json(body)
                    val saved = app.scripts.create(o.text("title"), o.text("body"))
                    _event.value = Event(R.string.pc_received, saved.title)
                    ok(full(saved))
                }
                id != null && s.method == Method.GET -> app.scripts.get(id)?.let { ok(full(it)) } ?: error(Response.Status.NOT_FOUND, "gone")
                id != null && s.method == Method.PUT -> {
                    val current = app.scripts.get(id) ?: return error(Response.Status.NOT_FOUND, "gone")
                    val o = json(body)
                    val base = o["baseUpdatedAt"]?.jsonPrimitive?.longOrNull
                    if (base != current.updatedAt) return error(Response.Status.CONFLICT, "changed")
                    val saved = app.scripts.update(id, o.text("title"), o.text("body"))!!
                    _event.value = Event(R.string.pc_updated, saved.title)
                    ok(full(saved))
                }
                id != null && s.method == Method.DELETE -> { app.scripts.delete(id); ok("{}") }
                // reads a dropped .txt or .docx; nothing is saved yet
                s.uri == "/api/import" && s.method == Method.POST -> runCatching {
                    val file = TextFiles.read(URLDecoder.decode(s.headers["x-name"].orEmpty(), "UTF-8"), body)
                    ok(buildJsonObject { put("title", file.title); put("body", file.body) }.toString())
                }.getOrElse { e -> if (e is TextFiles.Unreadable) error(Response.Status.BAD_REQUEST, e.why.name) else throw e }
                s.uri == "/api/backup" && s.method == Method.GET -> ok(app.scripts.backup())
                s.uri == "/api/restore" && s.method == Method.POST -> {
                    val n = runCatching { app.scripts.restore(String(body, Charsets.UTF_8)) }
                        .getOrElse { return error(Response.Status.BAD_REQUEST, "NOT_BACKUP") }
                    _event.value = Event(R.string.pc_restored, "$n")
                    ok(buildJsonObject { put("restored", n) }.toString())
                }
                s.uri == "/api/control" && s.method == Method.POST -> {
                    val c = runCatching { Command.valueOf(json(body).text("action")) }.getOrNull() ?: return error(Response.Status.BAD_REQUEST, "action")
                    main.post { app.session?.command(c) }
                    ok("{}")
                }
                else -> error(Response.Status.NOT_FOUND, "not found")
            }
        }

        /** Read the bytes ourselves: NanoHTTPD would decode Cyrillic JSON as ASCII. */
        private fun readBody(s: IHTTPSession): ByteArray? {
            val length = s.headers["content-length"]?.toLongOrNull() ?: 0
            if (length > MAX_BODY) return null
            val out = ByteArray(length.toInt())
            var got = 0
            while (got < out.size) {
                val n = s.inputStream.read(out, got, out.size - got)
                if (n < 0) break
                got += n
            }
            return out.copyOf(got)
        }

        private fun json(body: ByteArray) = Json.parseToJsonElement(String(body, Charsets.UTF_8)).jsonObject
        private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        private fun ok(json: String) = newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", json)
        private fun error(status: Response.Status, why: String) =
            newFixedLengthResponse(status, "application/json; charset=utf-8", buildJsonObject { put("error", why) }.toString())

        private fun JsonObjectBuilder.common(s: StoredScript) {
            put("id", s.id)
            put("title", s.title)
            put("updatedAt", s.updatedAt)
        }
        private fun summary(s: StoredScript) = buildJsonObject { common(s); put("words", ScriptParser.parse(s.body).tokens.size) }
        private fun full(s: StoredScript) = buildJsonObject { common(s); put("body", s.body) }.toString()
    }

    private companion object {
        const val TAG = "Prompter.Sync"
        const val MAX_BODY = 10_000_000L        // Word files carry their pictures along
    }
}
