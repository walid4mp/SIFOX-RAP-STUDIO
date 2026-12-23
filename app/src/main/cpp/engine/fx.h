// Effects and the per-track / master processing chains.
#pragma once
#include "dsp.h"
#include "params.h"
#include "pitch.h"

namespace sifox {

// STFT Wiener noise suppressor with minimum-statistics noise tracking.
struct NoiseReducer {
    static constexpr int N = 1024, HOP = 256, BINS = N / 2 + 1, LATENCY = N;
    FFT fft{N};
    std::vector<float> win, in, acc, noise, minCur, minPrev, smooth, prevGain, prevPost;
    std::vector<std::complex<float>> spec;
    int pos = 0, frames = 0, blockFrames = 0;
    float amount = 0.6f;
    NoiseReducer();
    void reset();
    void process(float* x, int n);
private:
    void frame();
};

struct DeEsser {
    Biquad2 lp1, lp2, hp1, hp2;
    float freq = 0, envH = 0, envA = 0, gr = 1;
    void reset() { lp1.reset(); lp2.reset(); hp1.reset(); hp2.reset(); envH = envA = 0; gr = 1; }
    void process(float* l, float* r, int n, float f, float amt);
};

struct Equalizer {
    Biquad2 hp, b[5];
    float cur[6] = {-1, 99, 99, 99, 99, 99};
    void reset() { hp.reset(); for (auto& x : b) x.reset(); }
    void process(float* l, float* r, int n, const float* p /* hpf, 5 gains */);
};

struct Compressor {
    float env = 0;               // gain reduction in dB (>=0)
    std::atomic<float> meter{0};
    void reset() { env = 0; }
    void process(float* l, float* r, int n, float thr, float ratio, float attMs, float relMs, float makeup, float knee = 6.f);
};

struct Enhancer {                // harmonic exciter + presence
    Biquad2 hp, lp, air;
    float cur = -1;
    void reset() { hp.reset(); lp.reset(); air.reset(); }
    void process(float* l, float* r, int n, float amt);
};

struct Distortion {              // 4x oversampled tube-style waveshaper
    Biquad up[2][2], dn[2][2]; Biquad2 tone; float curTone = 0; float dcx[2] = {0, 0}, dcy[2] = {0, 0};
    Distortion();
    void reset();
    void process(float* l, float* r, int n, float driveDb, float toneHz, float mix);
};

struct Doubler {
    SpliceShifter s[2]; Ring<4096> d[2]; float ph = 0;
    void reset() { s[0].reset(); s[1].reset(); d[0].reset(); d[1].reset(); }
    void process(float* l, float* r, int n, float cents, float spread, float mix);
};

struct Chorus {
    Ring<4096> b[2]; float ph = 0;
    void reset() { b[0].reset(); b[1].reset(); }
    void process(float* l, float* r, int n, float rate, float depth, float mix);
};

struct Flanger {
    Ring<1024> b[2]; float ph = 0, fb[2] = {0, 0};
    void reset() { b[0].reset(); b[1].reset(); fb[0] = fb[1] = 0; }
    void process(float* l, float* r, int n, float rate, float depth, float feedback, float mix);
};

struct SyncDelay {               // tempo-synced, optional ping-pong
    Ring<131072> b[2]; float t = 0;
    void reset() { b[0].reset(); b[1].reset(); t = 0; }
    void process(float* l, float* r, int n, float samples, float fb, bool ping, float mix);
};

struct TapeEcho {                // free time, filtered + saturated + wow in the feedback path
    Ring<65536> b[2]; float t = 0, ph = 0, lp[2] = {0, 0}, hp[2] = {0, 0};
    void reset() { b[0].reset(); b[1].reset(); t = 0; lp[0] = lp[1] = hp[0] = hp[1] = 0; }
    void process(float* l, float* r, int n, float ms, float fb, float tone, float mix);
};

struct Reverb {                  // 8-line feedback delay network with input diffusion
    Ring<8192> line[8]; Ring<2048> ap[4]; Ring<8192> pre; float lp[8] = {0}; float ph = 0; float dc = 0;
    void reset();
    void process(float* l, float* r, int n, float size, float damp, float preMs, float mix);
};

struct Limiter {                 // look-ahead brick-wall
    static constexpr int LA = 240, LATENCY = LA;
    Ring<1024> b[2]; float hold[LA] = {0}; float box[LA]; double sum = LA; int i = 0; float rel = 1;
    std::atomic<float> meter{0};
    // monotonic queue of the window minimum
    struct Q { float v; int64_t t; } q[LA + 1]; int qh = 0, qn = 0; int64_t t = 0;
    Limiter() { reset(); }
    void reset();
    void process(float* l, float* r, int n, float ceil);
};

struct LoudnessMeter {           // ITU-R BS.1770 integrated loudness
    Biquad k1[2], k2[2]; double acc = 0; int cnt = 0; std::vector<double> q; std::vector<double> blocks;
    float peak = 0;
    LoudnessMeter();
    void process(const float* l, const float* r, int n);
    float integrated() const;
};

struct TrackChain {
    NoiseReducer nr[2]; AutoTune at; SpliceShifter ps; DeEsser ds; Equalizer eq; Compressor cp; Enhancer en;
    Distortion dt; Doubler db; Harmony hm; Chorus ch; Flanger fl; SyncDelay dl; TapeEcho ec; Reverb rv;
    Ring<4096> psDry[2];
    float gl = -1, gr = -1;
    bool live = false;           // monitoring: skips noise reduction, harmony dry undelayed
    uint32_t active = 0;
    void reset();
    static int latency(const float* p);
    void process(float* l, float* r, int n, const float* p, float bpm, bool stereo);
    static float divisionBeats(int idx);
};

struct MasterChain {
    Biquad2 bass, low, mid, high; Biquad2 sub; Compressor cp; Limiter lim;
    float cur[4] = {99, 99, 99, 99}; float vol = -1, drv = -1;
    void reset();
    void process(float* l, float* r, int n, const float* p);
    static constexpr int LATENCY = Limiter::LATENCY;
};
}  // namespace sifox
