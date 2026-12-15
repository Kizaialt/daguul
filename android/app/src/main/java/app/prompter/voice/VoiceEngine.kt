package app.prompter.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

enum class VoiceStatus { OFF, LOADING, LISTENING, MIC_SILENT, NO_PERMISSION, FAILED }

/** One recognition result. [timeSec] = end of the audio it covers, counted from the start of this recording. */
data class Heard(val text: String, val timeSec: Double, val final: Boolean, val ms: Int)

/**
 * Listens and reports what it heard on the main thread.
 * Audio thread: microphone -> ring buffer -> voice detector. Worker thread: while someone speaks, transcribe the last
 * few seconds over and over ([WINDOW], [STRIDE]), plus once right after they stop. Passes never queue up: a late one just takes the newest audio.
 */
class VoiceEngine(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val nativeLock = Any()
    private var model = 0L
    private var vad = 0L
    private var run: Run? = null
    private var lastWorker: Thread? = null

    private val _status = MutableStateFlow(VoiceStatus.OFF)
    val status: StateFlow<VoiceStatus> = _status
    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking
    private val _lastPass = MutableStateFlow<Heard?>(null)
    val lastPass: StateFlow<Heard?> = _lastPass

    /** Set while the voice is being followed closely; results then cover a little less audio and come sooner. */
    @Volatile var steady = false

    /** Script words around the reader, in order. The model leans toward them when a sound is unclear. */
    @Volatile var expected = ""

    /** Called on the main thread when the voice falls silent or starts again, with the time on the recording's clock. */
    var onVoice: ((Boolean, Double) -> Unit)? = null

    /** Called on the main thread for every result. Every start() begins a new recording, with its clock at zero. */
    var onHeard: ((Heard) -> Unit)? = null

    fun start(saveSession: Boolean) {
        if (run != null) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _status.value = VoiceStatus.NO_PERMISSION
            return
        }
        _status.value = VoiceStatus.LOADING
        run = Run(if (saveSession) SessionRecorder.create(context) else null).also { it.begin() }
    }

    fun stop() {
        run?.end()
        run = null
        _speaking.value = false
        _status.value = VoiceStatus.OFF
    }

    private fun loadModels(): Boolean = synchronized(nativeLock) {
        if (!WhisperNative.init(context.applicationInfo.nativeLibraryDir)) return false
        if (model == 0L) model = WhisperNative.load(context.assets, "models/voice.bin")
        if (vad == 0L) vad = WhisperNative.vadLoad(context.assets, "models/vad.bin")
        model != 0L && vad != 0L
    }

    private inner class Run(private val recorder: SessionRecorder?) {
        @Volatile private var active = true
        private val ring = FloatArray(RATE * 6)
        private val lock = ReentrantLock()
        private val wake = lock.newCondition()

        // guarded by lock
        private var total = 0L
        private var speech = false
        private var finalDue = false
        private var nextPass = 0.0

        fun begin() {
            val before = lastWorker
            lastWorker = thread(name = "voice-worker") {
                before?.join()          // a quick pause/resume must not run two microphones or two models at once
                if (!loadModels()) {
                    Log.e(TAG, "voice model missing or broken")
                    if (active) _status.value = VoiceStatus.FAILED
                    return@thread
                }
                if (!active) return@thread
                val audio = thread(name = "audio-in") { listen() }
                transcribeLoop()
                audio.join()
                recorder?.close()
            }
        }

        fun end() {
            active = false
            lock.withLock { wake.signalAll() }
        }

        @SuppressLint("MissingPermission")
        private fun listen() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val mic = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE)).also { it.startRecording() }
            }.getOrNull()
            if (mic == null || mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Log.e(TAG, "microphone did not start")
                mic?.release()
                if (active) _status.value = VoiceStatus.MIC_SILENT
                return
            }
            if (active) _status.value = VoiceStatus.LISTENING
            synchronized(nativeLock) { WhisperNative.vadReset(vad) }
            val pcm = ShortArray(BLOCK)
            val block = FloatArray(BLOCK)
            var loud = 0
            var quiet = 0
            var silentBlocks = 0
            try {
                while (active) {
                    var got = 0
                    while (got < BLOCK && active) {
                        val n = mic.read(pcm, got, BLOCK - got)
                        if (n <= 0) break
                        got += n
                    }
                    if (got < BLOCK) continue
                    recorder?.audio(pcm)
                    var peak = 0
                    for (i in 0 until BLOCK) {
                        block[i] = pcm[i] / 32768f
                        peak = maxOf(peak, kotlin.math.abs(pcm[i].toInt()))
                    }
                    // Android feeds zeros when another app owns the microphone
                    silentBlocks = if (peak == 0) silentBlocks + 1 else 0
                    if (active) _status.value = if (silentBlocks * BLOCK > RATE * 3) VoiceStatus.MIC_SILENT else VoiceStatus.LISTENING

                    var started = false
                    var ended = false
                    for (p in WhisperNative.vad(vad, block)) {
                        if (p >= START) { loud++; quiet = 0 } else { loud = 0; if (p < STOP) quiet++ }
                        if (!speech && loud >= 2) { started = true; ended = false }
                        if (speech && quiet >= QUIET_FRAMES) { ended = true; started = false }
                        val now = if (loud >= 2) true else if (quiet >= BREATH_FRAMES) false else _speaking.value
                        if (now != _speaking.value) {
                            _speaking.value = now
                            val time = total / RATE.toDouble()
                            main.post { if (active) onVoice?.invoke(now, time) }
                        }
                    }
                    lock.withLock {
                        for (i in 0 until BLOCK) ring[((total + i) % ring.size).toInt()] = block[i]
                        total += BLOCK
                        if (started) { speech = true; nextPass = total / RATE.toDouble() + FIRST }
                        if (ended) { speech = false; finalDue = true }
                        wake.signal()
                    }
                }
            } finally {
                runCatching { mic.stop() }
                mic.release()
            }
        }

        private fun transcribeLoop() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            while (active) {
                var final = false
                var time = 0.0
                val pcm = lock.withLock {
                    while (active && !finalDue && !(speech && total / RATE.toDouble() >= nextPass)) wake.await(200, TimeUnit.MILLISECONDS)
                    final = finalDue
                    finalDue = false
                    time = total / RATE.toDouble()
                    nextPass = time + STRIDE
                    val n = ((if (steady && !final) WINDOW_STEADY else WINDOW) * RATE).toInt()
                    FloatArray(n) { i -> (total - n + i).let { if (it < 0) 0f else ring[(it % ring.size).toInt()] } }
                }
                if (!active) return
                val json = synchronized(nativeLock) { WhisperNative.transcribe(model, pcm, THREADS, AUDIO_CTX, MAX_TOKENS, expected.toByteArray(), LEAN, LEAN_NEXT) }
                val pass = runCatching { Json.decodeFromString<NativePass>(String(json, Charsets.UTF_8)) }.getOrNull() ?: continue
                recorder?.pass(time, pass.text, final, pass.ms)
                val noise = pass.noSpeech > 0.6f && pass.p < 0.4f
                val heard = Heard(if (noise) "" else pass.text.trim(), time, final, pass.ms)
                _lastPass.value = heard
                main.post { if (active) onHeard?.invoke(heard) }
            }
        }
    }

    @Serializable
    private data class NativePass(val ms: Int, val rc: Int, val text: String, val noSpeech: Float, val p: Float)

    private companion object {
        const val TAG = "Prompter.Voice"
        const val RATE = 16000
        const val BLOCK = 1024            // 64 ms = 2 voice-detector frames
        // Chosen by measuring words behind the voice (docs/how-it-works.md)
        const val WINDOW = 3.0            // shorter is quicker but loses the voice at a distance
        const val WINDOW_STEADY = 2.4
        const val STRIDE = 0.35           // about one pass: they run back to back while you speak
        const val FIRST = 0.35            // the detector itself needs ~0.15 s to notice speech
        // As many threads as the phone has fast cores: slow cores only hold them up (measured on a Snapdragon 765G)
        val THREADS = run {
            val speeds = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { i ->
                runCatching { java.io.File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toInt() }.getOrNull()
            }
            val fastest = speeds.maxOrNull() ?: 0
            speeds.count { it >= fastest * 0.85 }.coerceIn(2, 4)
        }
        const val AUDIO_CTX = 400         // 8 s. At 158 (just the 3 s) the model loops, because it never sees the speech end
        const val MAX_TOKENS = 72
        // Chosen with the live simulator (docs/how-it-works.md): more would make it hear the script while improvising
        const val LEAN = 2.5f
        const val LEAN_NEXT = 1.5f
        // Voice detector, in 32 ms frames. Sensitive and patient: from a metre away a stricter one kept cutting sentences up
        const val START = 0.30f
        const val STOP = 0.15f
        const val BREATH_FRAMES = 5       // 0.16 s: the gliding text pauses
        const val QUIET_FRAMES = 20       // 0.64 s: the sentence is over, one last pass
    }
}
