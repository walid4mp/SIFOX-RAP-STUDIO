// SIFOX RAP STUDIO - basic DSP building blocks. Everything runs at 48 kHz, 32-bit float.
#pragma once
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <complex>
#include <cstdint>
#include <cstring>
#include <vector>

namespace sifox {
constexpr int kSR = 48000;
constexpr int kBlock = 256;
constexpr float kPi = 3.14159265358979f;

inline float dbToGain(float db) { return std::pow(10.f, db * 0.05f); }
inline float gainToDb(float g) { return 20.f * std::log10(std::max(g, 1e-9f)); }
inline float clampf(float x, float a, float b) { return x < a ? a : (x > b ? b : x); }
inline float midiToHz(float m) { return 440.f * std::pow(2.f, (m - 69.f) / 12.f); }
inline float hzToMidi(float f) { return 69.f + 12.f * std::log2(f / 440.f); }
inline float msCoef(float ms) { return ms <= 0.f ? 0.f : std::exp(-1.f / (ms * 0.001f * kSR)); }

struct Biquad {
    float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0, z1 = 0, z2 = 0;
    inline float process(float x) {
        float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }
    void reset() { z1 = z2 = 0; }
    void set(double B0, double B1, double B2, double A0, double A1, double A2) {
        b0 = float(B0 / A0); b1 = float(B1 / A0); b2 = float(B2 / A0);
        a1 = float(A1 / A0); a2 = float(A2 / A0);
    }
    static double w(float f) { return 2.0 * M_PI * clampf(f, 10.f, kSR * 0.48f) / kSR; }
    void lowpass(float f, float q = 0.7071f) {
        double o = w(f), c = std::cos(o), al = std::sin(o) / (2 * q);
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al);
    }
    void highpass(float f, float q = 0.7071f) {
        double o = w(f), c = std::cos(o), al = std::sin(o) / (2 * q);
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al);
    }
    void bandpass(float f, float q) {
        double o = w(f), c = std::cos(o), al = std::sin(o) / (2 * q);
        set(al, 0, -al, 1 + al, -2 * c, 1 - al);
    }
    void peak(float f, float q, float db) {
        double A = std::pow(10.0, db / 40.0), o = w(f), c = std::cos(o), al = std::sin(o) / (2 * q);
        set(1 + al * A, -2 * c, 1 - al * A, 1 + al / A, -2 * c, 1 - al / A);
    }
    void lowShelf(float f, float db) {
        double A = std::pow(10.0, db / 40.0), o = w(f), c = std::cos(o), al = std::sin(o) / 2 * std::sqrt(2.0), s = 2 * std::sqrt(A) * al;
        set(A * ((A + 1) - (A - 1) * c + s), 2 * A * ((A - 1) - (A + 1) * c), A * ((A + 1) - (A - 1) * c - s),
            (A + 1) + (A - 1) * c + s, -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - s);
    }
    void highShelf(float f, float db) {
        double A = std::pow(10.0, db / 40.0), o = w(f), c = std::cos(o), al = std::sin(o) / 2 * std::sqrt(2.0), s = 2 * std::sqrt(A) * al;
        set(A * ((A + 1) + (A - 1) * c + s), -2 * A * ((A - 1) + (A + 1) * c), A * ((A + 1) + (A - 1) * c - s),
            (A + 1) - (A - 1) * c + s, 2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - s);
    }
};

struct Biquad2 {  // stereo pair sharing coefficients
    Biquad l, r;
    template <class F> void design(F f) { float a = l.z1, b = l.z2; f(l); l.z1 = a; l.z2 = b;
        float c = r.z1, d = r.z2; r = l; r.z1 = c; r.z2 = d; }
    inline void process(float& a, float& b) { a = l.process(a); b = r.process(b); }
    void reset() { l.reset(); r.reset(); }
};

template <int N>  // N must be a power of two
struct Ring {
    std::vector<float> d = std::vector<float>(N, 0.f);
    int w = 0;
    inline void push(float x) { d[w] = x; w = (w + 1) & (N - 1); }
    // delay of 1 returns the most recently pushed sample
    inline float at(int delay) const { return d[(w - delay) & (N - 1)]; }
    inline float lerp(float delay) const {
        int i = int(delay); float f = delay - i;
        return at(i) * (1 - f) + at(i + 1) * f;
    }
    inline float cubic(float delay) const {
        int i = int(delay); float f = delay - i;
        float ym = at(i - 1), y0 = at(i), y1 = at(i + 1), y2 = at(i + 2);
        float c1 = 0.5f * (y1 - ym), c2 = ym - 2.5f * y0 + 2.f * y1 - 0.5f * y2, c3 = 0.5f * (y2 - ym) + 1.5f * (y0 - y1);
        return ((c3 * f + c2) * f + c1) * f + y0;
    }
    void reset() { std::fill(d.begin(), d.end(), 0.f); w = 0; }
};

struct FFT {  // radix-2 complex FFT with precomputed twiddles
    int n;
    std::vector<std::complex<float>> tw;
    std::vector<int> rev;
    explicit FFT(int size) : n(size), tw(size / 2), rev(size) {
        for (int i = 0; i < n / 2; i++) tw[i] = std::polar(1.f, -2.f * kPi * i / n);
        int bits = 0; while ((1 << bits) < n) bits++;
        for (int i = 0; i < n; i++) { int r = 0; for (int b = 0; b < bits; b++) if (i >> b & 1) r |= 1 << (bits - 1 - b); rev[i] = r; }
    }
    void run(std::complex<float>* x, bool inverse) const {
        for (int i = 0; i < n; i++) if (i < rev[i]) std::swap(x[i], x[rev[i]]);
        for (int len = 2; len <= n; len <<= 1) {
            int h = len / 2, st = n / len;
            for (int i = 0; i < n; i += len)
                for (int k = 0; k < h; k++) {
                    float wr = tw[k * st].real(), wi = inverse ? -tw[k * st].imag() : tw[k * st].imag();
                    float br = x[i + k + h].real(), bi = x[i + k + h].imag();
                    float tr = br * wr - bi * wi, ti = br * wi + bi * wr;
                    float ar = x[i + k].real(), ai = x[i + k].imag();
                    x[i + k] = {ar + tr, ai + ti};
                    x[i + k + h] = {ar - tr, ai - ti};
                }
        }
        if (inverse) { float s = 1.f / n; for (int i = 0; i < n; i++) x[i] *= s; }
    }
};

struct Rng { uint32_t s = 0x12345678u; inline float next() { s ^= s << 13; s ^= s >> 17; s ^= s << 5; return float(int32_t(s)) * 4.6566129e-10f; } };
}  // namespace sifox
