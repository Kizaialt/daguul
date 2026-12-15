// Transcribes short windows with whisper.cpp, leaning toward the words the script expects.
// Shared by the app (prompter_jni.cpp) and the PC simulator (tools/live_engine), so both behave the same.
#pragma once

#include <algorithm>
#include <cctype>
#include <chrono>
#include <cmath>
#include <string>
#include <vector>

#include "whisper.h"

struct Engine {
    whisper_context *ctx = nullptr;
    std::vector<whisper_token> latin;               // text tokens with Latin letters, found once at load
    std::vector<bool> starts_word;                  // tokens that begin with a space

    // the script around the reader, in order, as model tokens
    std::vector<std::vector<whisper_token>> expected;
    float lean = 0;                                 // how strongly to prefer an expected word
    float lean_next = 0;                            // extra when it directly follows the expected word before it
};

struct Transcript {
    int rc = 0;
    long long ms = 0;
    std::string text;
    float no_speech = 0;
    float p = 0;
    int tokens = 0;
};

namespace engine_detail {

inline bool is_repeating(const whisper_token_data *t, int n) {
    for (int period = 1; period <= 12; period++) {
        const int rounds = period <= 2 ? 5 : 3;
        if (n < period * rounds) continue;
        bool same = true;
        for (int i = 1; same && i <= period * (rounds - 1); i++) same = t[n - i].id == t[n - i - period].id;
        if (same) return true;
    }
    return false;
}

// Contextual biasing: nudges the model toward script words, one token at a time. It only helps words the sound already
// half supports; clearly different speech still wins, so improvising is transcribed as it is.
inline void lean_to_script(const Engine &e, const whisper_token_data *tokens, int n, float *logits) {
    if (e.expected.empty() || e.lean <= 0) return;
    const auto starts = [&](whisper_token id) { return id < (int) e.starts_word.size() && e.starts_word[id]; };
    // the word being written, and the one before it
    int begin = n;
    while (begin > 0 && !starts(tokens[begin - 1].id)) begin--;
    if (begin > 0) begin--;
    int before = begin;
    while (before > 0 && !starts(tokens[before - 1].id)) before--;
    if (before > 0) before--;
    const auto matches = [&](const std::vector<whisper_token> &w, int from, int count) {
        if (count > (int) w.size()) return false;
        for (int i = 0; i < count; i++) if (w[i] != tokens[from + i].id) return false;
        return true;
    };
    const int written = n - begin, previous = begin - before;
    // each token is raised once, by the strongest reason
    static thread_local std::vector<std::pair<whisper_token, float>> raise;
    raise.clear();
    for (size_t k = 0; k < e.expected.size(); k++) {
        const auto &w = e.expected[k];
        if (w.empty()) continue;
        const bool follows = k > 0 && previous > 0 && (int) e.expected[k - 1].size() == previous && matches(e.expected[k - 1], before, previous);
        if (written > 0 && written < (int) w.size() && matches(w, begin, written)) raise.emplace_back(w[written], e.lean + (follows ? e.lean_next : 0));
        if (written > 0 && written == (int) w.size() && matches(w, begin, written) && k + 1 < e.expected.size() && !e.expected[k + 1].empty())
            raise.emplace_back(e.expected[k + 1][0], e.lean + e.lean_next);
        raise.emplace_back(w[0], e.lean * 0.5f);
    }
    std::sort(raise.begin(), raise.end(), [](const auto &a, const auto &b) { return a.first != b.first ? a.first < b.first : a.second > b.second; });
    whisper_token last = -1;
    for (const auto &[id, by]: raise) if (id != last) { logits[id] += by; last = id; }
}

// Runs before each token is picked.
inline void filter_logits(whisper_context *ctx, whisper_state *, const whisper_token_data *tokens, int n, float *logits, void *user) {
    const auto *engine = static_cast<const Engine *>(user);
    lean_to_script(*engine, tokens, n, logits);
    for (whisper_token id: engine->latin) logits[id] = -INFINITY;
    if (is_repeating(tokens, n)) {                   // a loop: end the text here
        const whisper_token eot = whisper_token_eot(ctx);
        const float keep = logits[eot];
        const int vocab = whisper_n_vocab(ctx);
        for (int i = 0; i < vocab; i++) logits[i] = -INFINITY;
        logits[eot] = std::isfinite(keep) ? keep : 0.0f;
    }
}

}  // namespace engine_detail

inline Engine *engine_create(whisper_context *ctx) {
    if (!ctx) return nullptr;
    auto *e = new Engine;
    e->ctx = ctx;
    const whisper_token end = whisper_token_eot(ctx);
    e->starts_word.resize(end);
    for (whisper_token id = 0; id < end; id++) {
        const char *s = whisper_token_to_str(ctx, id);
        e->starts_word[id] = s && *s == ' ';
        for (; s && *s; s++) {
            if ((*s >= 'a' && *s <= 'z') || (*s >= 'A' && *s <= 'Z')) { e->latin.push_back(id); break; }
        }
    }
    return e;
}

// words: lowercase script words around the reader, separated by single spaces, in script order.
inline void engine_expect(Engine *e, const std::string &words, float lean, float lean_next) {
    e->expected.clear();
    e->lean = lean;
    e->lean_next = lean_next;
    size_t i = 0;
    while (i < words.size()) {
        size_t j = words.find(' ', i);
        if (j == std::string::npos) j = words.size();
        if (j > i) {
            whisper_token buf[48];
            const int n = whisper_tokenize(e->ctx, (" " + words.substr(i, j - i)).c_str(), buf, 48);
            e->expected.emplace_back(buf, buf + std::max(n, 0));
        }
        i = j + 1;
    }
}

inline Transcript engine_transcribe(Engine *e, const float *pcm, int n, int threads, int audio_ctx, int max_tokens) {
    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.language = "mn";
    p.translate = false;
    p.no_context = true;
    p.no_timestamps = true;
    p.single_segment = true;
    p.print_special = p.print_progress = p.print_realtime = p.print_timestamps = false;
    p.suppress_blank = true;
    p.suppress_nst = true;
    p.temperature = 0.0f;
    p.temperature_inc = 0.0f;
    p.greedy.best_of = 1;
    p.audio_ctx = audio_ctx;
    p.max_tokens = max_tokens;
    p.logits_filter_callback = engine_detail::filter_logits;
    p.logits_filter_callback_user_data = e;

    Transcript out;
    const auto t0 = std::chrono::steady_clock::now();
    out.rc = whisper_full(e->ctx, p, pcm, n);
    out.ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
    if (out.rc != 0) return out;
    float sum = 0;
    for (int i = 0; i < whisper_full_n_segments(e->ctx); i++) {
        out.text += whisper_full_get_segment_text(e->ctx, i);
        out.no_speech = whisper_full_get_segment_no_speech_prob(e->ctx, i);
        for (int j = 0; j < whisper_full_n_tokens(e->ctx, i); j++, out.tokens++) sum += whisper_full_get_token_p(e->ctx, i, j);
    }
    out.p = out.tokens ? sum / out.tokens : 0.0f;
    return out;
}
