package app.prompter.voice

import android.content.Context
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Optional (Settings > Save voice sessions): keeps the microphone audio and what was heard, for tuning on the PC.
 * Lines have the same format as tools/replay.py writes, so :eval can score them.
 */
class SessionRecorder private constructor(dir: File) {
    private val wav = File(dir, "audio.wav")
    private val sound = BufferedOutputStream(wav.outputStream().also { it.write(ByteArray(44)) })
    private val events = File(dir, "passes.jsonl").bufferedWriter()
    private var bytes = 0

    @Synchronized fun audio(pcm: ShortArray) {
        val b = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        sound.write(b.array())
        bytes += b.capacity()
    }

    @Synchronized fun pass(t: Double, text: String, final: Boolean, ms: Int) {
        events.write(buildJsonObject {
            put("t", JsonPrimitive(t)); put("text", JsonPrimitive(text)); put("final", JsonPrimitive(final)); put("ms", JsonPrimitive(ms))
        }.toString())
        events.newLine()
    }

    @Synchronized fun close() {
        runCatching { events.close(); sound.close() }
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes)
        runCatching { RandomAccessFile(wav, "rw").use { it.write(h.array()) } }
    }

    companion object {
        fun create(context: Context): SessionRecorder? = runCatching {
            val name = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
            val dir = File(context.getExternalFilesDir(null), "sessions/$name")
            dir.mkdirs()
            SessionRecorder(dir)
        }.getOrNull()
    }
}
