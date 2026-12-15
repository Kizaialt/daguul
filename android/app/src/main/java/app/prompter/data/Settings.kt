package app.prompter.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class FollowMode { VOICE, AUTO_SCROLL, MANUAL }
/** [evidence]: see MatcherParams.evidence. */
enum class Sensitivity(val evidence: Double) { LOW(0.90), MEDIUM(0.70), HIGH(0.60) }

/**
 * Text defaults follow common prompter practice: 30-45 letters per line, so the eyes don't visibly sweep, and enough
 * lines to read ahead.
 */
@Serializable
data class Settings(
    /** "mn" or "en". Mongolian whatever the phone's own language is. */
    val language: String = "mn",
    /** Let the PC connect while the app is open, not only on the PC screen. */
    val stayConnected: Boolean = false,
    val fontLandscape: Int = 34,
    val fontPortrait: Int = 30,
    val lineHeight: Float = 1.4f,
    val marginPercent: Int = 10,
    val bold: Boolean = false,
    /** Phone above the lens: the reading line sits low, near the lens. Below: high. */
    val phoneAboveLens: Boolean = true,
    val readingLineAbove: Int = 55,
    val readingLineBelow: Int = 30,
    val mirrorHorizontal: Boolean = false,
    val mirrorVertical: Boolean = false,
    val portrait: Boolean = false,
    val maxBrightness: Boolean = true,
    val countdown: Int = 3,
    val mode: FollowMode = FollowMode.VOICE,
    val sensitivity: Sensitivity = Sensitivity.MEDIUM,
    val lookAhead: Int = 15,
    /** Scroll to where the reader probably is by now, instead of to the last word the phone understood. */
    val scrollAhead: Boolean = true,
    /** How far the reading line runs ahead of the voice, in tenths of a second. Eyes read ahead of what is said. */
    val eyeLead: Int = 2,
    val autoScrollWpm: Int = 120,
    val paceWpm: Int = 140,
    /** Words already said fade out, so the reader always sees where they are. */
    val fadeRead: Boolean = true,
    val showHeard: Boolean = false,
    val saveSessions: Boolean = false,
    val version: Int = 1,
) {
    val readingLine get() = if (phoneAboveLens) readingLineAbove else readingLineBelow
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val _settings = MutableStateFlow(upgrade(
        prefs.getString("json", null)?.let { runCatching { json.decodeFromString<Settings>(it) }.getOrNull() } ?: Settings(),
    ))
    val settings: StateFlow<Settings> = _settings

    /** Version 2 brought new text defaults; sizes saved by an older version were chosen against the old ones. */
    private fun upgrade(s: Settings) = if (s.version >= 2) s else {
        val d = Settings()
        s.copy(version = 2, fontLandscape = d.fontLandscape, fontPortrait = d.fontPortrait, lineHeight = d.lineHeight, marginPercent = d.marginPercent)
    }

    fun update(change: (Settings) -> Settings) {
        val s = change(_settings.value)
        _settings.value = s
        prefs.edit().putString("json", json.encodeToString(s)).apply()
    }
}
