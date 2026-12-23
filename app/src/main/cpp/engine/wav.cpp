#include "wav.h"
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

namespace sifox {
AudioFile::~AudioFile() { if (map) munmap(const_cast<uint8_t*>(map), mapLen); }
static uint32_t u32(const uint8_t* p) { return p[0] | p[1] << 8 | p[2] << 16 | uint32_t(p[3]) << 24; }
static uint16_t u16(const uint8_t* p) { return uint16_t(p[0] | p[1] << 8); }

std::shared_ptr<AudioFile> AudioFile::open(const std::string& path) {
    const int fd = ::open(path.c_str(), O_RDONLY);
    if (fd < 0) return nullptr;
    struct stat st;
    if (fstat(fd, &st) != 0 || st.st_size < 44) { ::close(fd); return nullptr; }
    void* m = mmap(nullptr, size_t(st.st_size), PROT_READ, MAP_SHARED, fd, 0);
    ::close(fd);
    if (m == MAP_FAILED) return nullptr;
    auto a = std::make_shared<AudioFile>();
    a->map = static_cast<uint8_t*>(m); a->mapLen = size_t(st.st_size);
    const uint8_t* p = a->map; const size_t n = a->mapLen;
    if (std::memcmp(p, "RIFF", 4) || std::memcmp(p + 8, "WAVE", 4)) return nullptr;
    size_t o = 12; int fmt = 0;
    while (o + 8 <= n) {
        const size_t len = u32(p + o + 4), body = o + 8;
        if (!std::memcmp(p + o, "fmt ", 4) && len >= 16 && body + len <= n) {
            fmt = u16(p + body); a->channels = u16(p + body + 2); a->rate = int(u32(p + body + 4)); a->bits = u16(p + body + 14);
            if (fmt == 0xFFFE && len >= 26) fmt = u16(p + body + 24);
        } else if (!std::memcmp(p + o, "data", 4)) {
            if (fmt == 0 || a->channels < 1 || a->channels > 8) return nullptr;
            a->flt = fmt == 3;
            if (!((fmt == 3 && a->bits == 32) || (fmt == 1 && (a->bits == 16 || a->bits == 24 || a->bits == 32)))) return nullptr;
            a->data = p + body;
            // an interrupted recording has a zero length field: use what is on disk
            const size_t avail = n - body, use = len == 0 || len > avail ? avail : len;
            a->frames = int64_t(use / (size_t(a->channels) * a->bits / 8));
            madvise(m, a->mapLen, MADV_WILLNEED);
            return a;
        }
        o = body + len + (len & 1);
    }
    return nullptr;
}

bool WavWriter::open(const std::string& path, int channels, int b) {
    f = std::fopen(path.c_str(), "wb"); ch = channels; bits = b; frames = 0; ok = f != nullptr;
    if (f) header();
    return ok;
}
void WavWriter::header() {
    uint8_t h[44]; const uint32_t bytes = uint32_t(frames * ch * bits / 8);
    auto w32 = [&](int o, uint32_t v) { for (int i = 0; i < 4; i++) h[o + i] = uint8_t(v >> 8 * i); };
    auto w16 = [&](int o, uint32_t v) { h[o] = uint8_t(v); h[o + 1] = uint8_t(v >> 8); };
    std::memcpy(h, "RIFF", 4); w32(4, frames ? 36 + bytes : 0); std::memcpy(h + 8, "WAVEfmt ", 8); w32(16, 16);
    w16(20, bits == 32 ? 3 : 1); w16(22, ch); w32(24, kSR); w32(28, kSR * ch * bits / 8); w16(32, ch * bits / 8); w16(34, bits);
    std::memcpy(h + 36, "data", 4); w32(40, bytes);
    if (std::fwrite(h, 1, 44, f) != 44) ok = false;
}
bool WavWriter::write(const float* x, int n) {
    if (!f) return false;
    const size_t c = size_t(n) * ch;
    size_t done;
    if (bits == 32) done = std::fwrite(x, 4, c, f);
    else {
        std::vector<uint8_t> b(c * bits / 8);
        for (size_t i = 0; i < c; i++) {
            if (bits == 16) {   // triangular dither
                const float d = 0.5f * (rng.next() + rng.next());
                const int v = int(std::lround(clampf(x[i] * 32767.f + d, -32768.f, 32767.f)));
                b[2 * i] = uint8_t(v); b[2 * i + 1] = uint8_t(v >> 8);
            } else {
                const int v = int(std::llround(double(clampf(x[i], -1.f, 1.f)) * 8388607.0));
                b[3 * i] = uint8_t(v); b[3 * i + 1] = uint8_t(v >> 8); b[3 * i + 2] = uint8_t(v >> 16);
            }
        }
        done = std::fwrite(b.data(), bits / 8, c, f);
    }
    frames += n;
    if (done != c) ok = false;
    return ok;
}
bool WavWriter::close() {
    if (!f) return ok;
    if (std::fflush(f) != 0 || std::fseek(f, 0, SEEK_SET) != 0) ok = false; else header();
    if (std::fclose(f) != 0) ok = false;
    f = nullptr;
    return ok;
}
}  // namespace sifox
