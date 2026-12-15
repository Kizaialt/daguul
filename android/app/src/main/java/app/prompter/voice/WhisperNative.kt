package app.prompter.voice

import android.content.res.AssetManager

/** JNI bridge to whisper.cpp. One context must only be used from one thread at a time. */
object WhisperNative {
    init {
        System.loadLibrary("prompter_native")
    }

    /** Must run once before anything else. False when no speech library fits this phone. */
    external fun init(libraryDir: String): Boolean

    /** Returns 0 when the model is missing or broken. */
    external fun load(assets: AssetManager, path: String): Long

    /** UTF-8 JSON bytes: {"ms":412,"rc":0,"text":"…","noSpeech":0.02,"p":0.81} */
    external fun transcribe(
        handle: Long, pcm: FloatArray, threads: Int, audioCtx: Int, maxTokens: Int,
        /** UTF-8: script words around the reader; unclear sounds are taken for one of these (engine.h). */
        expected: ByteArray, lean: Float, leanNext: Float,
    ): ByteArray

    external fun vadLoad(assets: AssetManager, path: String): Long
    external fun vad(handle: Long, pcm: FloatArray): FloatArray
    external fun vadReset(handle: Long)
}
