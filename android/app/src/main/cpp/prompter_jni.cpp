// JNI bridge to whisper.cpp. Models are read straight from the APK, so they take no extra storage.
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <jni.h>

#include <string>
#include <vector>

#include "engine.h"
#include "ggml-backend.h"

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "Prompter.Native", __VA_ARGS__)

namespace {

void quiet_log(ggml_log_level level, const char *text, void *) {
    if (level == GGML_LOG_LEVEL_ERROR) LOGE("%s", text);
}

whisper_model_loader asset_loader(AAsset *asset) {
    whisper_model_loader loader{};
    loader.context = asset;
    loader.read = [](void *a, void *out, size_t n) -> size_t {
        const int got = AAsset_read(static_cast<AAsset *>(a), out, n);
        return got > 0 ? static_cast<size_t>(got) : 0;
    };
    loader.eof = [](void *a) { return AAsset_getRemainingLength64(static_cast<AAsset *>(a)) <= 0; };
    loader.close = [](void *a) { AAsset_close(static_cast<AAsset *>(a)); };
    return loader;
}

AAsset *open_asset(JNIEnv *env, jobject manager, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    AAsset *asset = AAssetManager_open(AAssetManager_fromJava(env, manager), p, AASSET_MODE_STREAMING);
    env->ReleaseStringUTFChars(path, p);
    return asset;
}

void append_json(std::string &out, const char *s) {
    for (; *s; s++) {
        const auto c = static_cast<unsigned char>(*s);
        if (c == '"' || c == '\\') { out += '\\'; out += static_cast<char>(c); }
        else if (c < 0x20) out += ' ';
        else out += static_cast<char>(c);
    }
}

}  // namespace

// Picks the fastest speech library this phone's processor can run. dir: where Android unpacked the app's libraries.
extern "C" JNIEXPORT jboolean JNICALL
Java_app_prompter_voice_WhisperNative_init(JNIEnv *env, jobject, jstring dir) {
    whisper_log_set(quiet_log, nullptr);
    const char *d = env->GetStringUTFChars(dir, nullptr);
    if (ggml_backend_dev_count() == 0) ggml_backend_load_all_from_path(d);
    env->ReleaseStringUTFChars(dir, d);
    return ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) != nullptr;
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_prompter_voice_WhisperNative_load(JNIEnv *env, jobject, jobject assets, jstring path) {
    whisper_log_set(quiet_log, nullptr);
    AAsset *asset = open_asset(env, assets, path);
    if (!asset) return 0;
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    whisper_model_loader loader = asset_loader(asset);
    return reinterpret_cast<jlong>(engine_create(whisper_init_with_params(&loader, params)));
}

// expected: lowercase script words around the reader, separated by spaces.
// Returns UTF-8 JSON bytes, not a String: the model can emit half a letter, which NewStringUTF does not survive.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_app_prompter_voice_WhisperNative_transcribe(JNIEnv *env, jobject, jlong handle, jfloatArray pcm, jint threads,
                                                 jint audioCtx, jint maxTokens, jbyteArray expected, jfloat lean, jfloat leanNext) {
    auto *engine = reinterpret_cast<Engine *>(handle);
    const jsize n = env->GetArrayLength(pcm);
    std::vector<float> samples(static_cast<size_t>(n));
    env->GetFloatArrayRegion(pcm, 0, n, samples.data());
    std::string words(static_cast<size_t>(env->GetArrayLength(expected)), '\0');
    env->GetByteArrayRegion(expected, 0, static_cast<jsize>(words.size()), reinterpret_cast<jbyte *>(words.data()));
    engine_expect(engine, words, lean, leanNext);
    const Transcript t = engine_transcribe(engine, samples.data(), n, threads, audioCtx, maxTokens);

    std::string out = "{\"ms\":" + std::to_string(t.ms) + ",\"rc\":" + std::to_string(t.rc) + ",\"text\":\"";
    append_json(out, t.text.c_str());
    out += "\",\"noSpeech\":" + std::to_string(t.no_speech) + ",\"p\":" + std::to_string(t.p) + "}";
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(out.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte *>(out.data()));
    return bytes;
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_prompter_voice_WhisperNative_vadLoad(JNIEnv *env, jobject, jobject assets, jstring path) {
    whisper_log_set(quiet_log, nullptr);
    AAsset *asset = open_asset(env, assets, path);
    if (!asset) return 0;
    whisper_vad_context_params params = whisper_vad_default_context_params();
    params.n_threads = 1;
    params.use_gpu = false;
    whisper_model_loader loader = asset_loader(asset);
    return reinterpret_cast<jlong>(whisper_vad_init_with_params(&loader, params));
}

// One speech probability per 512 samples; keeps its memory between calls.
extern "C" JNIEXPORT jfloatArray JNICALL
Java_app_prompter_voice_WhisperNative_vad(JNIEnv *env, jobject, jlong handle, jfloatArray pcm) {
    auto *vad = reinterpret_cast<whisper_vad_context *>(handle);
    const jsize n = env->GetArrayLength(pcm);
    std::vector<float> samples(static_cast<size_t>(n));
    env->GetFloatArrayRegion(pcm, 0, n, samples.data());
    const bool ok = whisper_vad_detect_speech_no_reset(vad, samples.data(), n);
    const int count = ok ? whisper_vad_n_probs(vad) : 0;
    jfloatArray out = env->NewFloatArray(count);
    if (count > 0) env->SetFloatArrayRegion(out, 0, count, whisper_vad_probs(vad));
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_app_prompter_voice_WhisperNative_vadReset(JNIEnv *, jobject, jlong handle) {
    whisper_vad_reset_state(reinterpret_cast<whisper_vad_context *>(handle));
}
