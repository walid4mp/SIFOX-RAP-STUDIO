// WAV reading (memory mapped) and writing.
#pragma once
#include <cstdio>
#include <memory>
#include <string>
#include "dsp.h"

namespace sifox {
struct AudioFile {               // immutable, memory-mapped 16/24/32-bit PCM or 32-bit float WAV
    const uint8_t* map = nullptr; size_t mapLen = 0; const uint8_t* data = nullptr;
    int64_t frames = 0; int channels = 1, rate = kSR, bits = 32; bool flt = true;
    ~AudioFile();
    static std::shared_ptr<AudioFile> open(const std::string& path);
    inline float get(int64_t i, int c) const {
        if (i < 0 || i >= frames) return 0.f;
        const uint8_t* p = data + (size_t(i) * channels + std::min(c, channels - 1)) * (bits / 8);
        if (flt) { float f; std::memcpy(&f, p, 4); return f; }
        if (bits == 16) { int16_t v; std::memcpy(&v, p, 2); return v / 32768.f; }
        if (bits == 24) return float(int32_t(uint32_t(p[0]) << 8 | uint32_t(p[1]) << 16 | uint32_t(p[2]) << 24)) / 2147483648.f;
        int32_t v; std::memcpy(&v, p, 4); return v / 2147483648.f;
    }
};
struct WavWriter {
    FILE* f = nullptr; int ch = 1, bits = 32; int64_t frames = 0; bool ok = true; Rng rng;
    ~WavWriter() { close(); }
    bool open(const std::string& path, int channels, int bitsPerSample);  // 16, 24 or 32 (float)
    bool write(const float* interleaved, int n);
    bool close();                // finalises the header; false on any I/O error
private:
    void header();
};
}  // namespace sifox
