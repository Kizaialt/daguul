// PC side of the live simulator (android/eval, "live"): the app's own engine.h behind stdin/stdout.
// usage: live_engine MODEL.bin NAME=16k-mono-pcm16.wav ...
// request:  NAME \t end seconds \t window seconds \t audio_ctx \t lean \t lean_next \t expected words
// answer:   tokens \t no-speech probability \t mean token probability \t text
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <iostream>
#include <map>
#include <sstream>

#include "../../android/app/src/main/cpp/engine.h"

static std::vector<float> read_wav(const std::string &path) {
    std::ifstream f(path, std::ios::binary);
    std::string d((std::istreambuf_iterator<char>(f)), {});
    const size_t at = d.find("data");
    std::vector<float> out;
    if (at == std::string::npos) return out;
    for (size_t i = at + 8; i + 1 < d.size(); i += 2) out.push_back((int16_t) ((uint8_t) d[i] | (uint8_t) d[i + 1] << 8) / 32768.0f);
    return out;
}

int main(int argc, char **argv) {
    whisper_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    Engine *e = engine_create(whisper_init_from_file_with_params(argv[1], cp));
    if (!e) { std::cerr << "model not loaded\n"; return 1; }
    std::map<std::string, std::vector<float>> audio;
    for (int i = 2; i < argc; i++) {
        const std::string a = argv[i];
        const size_t eq = a.find('=');
        audio[a.substr(0, eq)] = read_wav(a.substr(eq + 1));
    }
    std::cout << "ready" << std::endl;
    std::string line;
    while (std::getline(std::cin, line)) {
        std::vector<std::string> c;
        std::stringstream ss(line);
        for (std::string x; std::getline(ss, x, '\t');) c.push_back(x);
        const auto &pcm = audio[c[0]];
        const int n = (int) (std::stod(c[2]) * 16000);
        const long end = (long) (std::stod(c[1]) * 16000);
        std::vector<float> window(n, 0.0f);
        for (int i = 0; i < n; i++) { const long k = end - n + i; if (k >= 0 && k < (long) pcm.size()) window[i] = pcm[k]; }
        engine_expect(e, c.size() > 6 ? c[6] : "", std::stof(c[4]), std::stof(c[5]));
        Transcript t = engine_transcribe(e, window.data(), n, 5, std::stoi(c[3]), 72);
        for (char &ch: t.text) if (ch == '\n' || ch == '\t' || ch == '\r') ch = ' ';
        std::cout << t.tokens << '\t' << t.no_speech << '\t' << t.p << '\t' << t.text << std::endl;
    }
}
