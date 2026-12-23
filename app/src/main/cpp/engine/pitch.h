// Pitch detection (YIN) and pitch-synchronous overlap-add (TD-PSOLA) resynthesis.
#pragma once
#include "dsp.h"

namespace sifox {

// ---- Musical scales, in cents, including quarter-tone maqamat -------------------------------
struct Scale { const char* id; int n; int cents[12]; };
extern const Scale kScales[];
extern const int kNumScales;
// Nearest note of the scale (fractional MIDI). `prev` gives hysteresis so notes don't flutter.
float snapToScale(float midi, int key, int scale, float prev);
// Moves `midi` (already on the scale) by a number of scale degrees.
float shiftDegrees(float midi, int key, int scale, int degrees);

// Shared analysis: ring buffer of input plus one pitch estimate every 256 samples.
struct PitchAnalysis {
    static constexpr int RB = 16384, M = RB - 1, HOP = 256, NH = 64;
    static constexpr int W = 800, MAXP = 600, MINP = 48;     // 80 Hz .. 1000 Hz
    static constexpr int CENTER = (W + MAXP) / 2;            // estimate at time w describes w-CENTER
    struct Hop { float period = 240; float f0 = 0; bool voiced = false; };
    std::vector<float> x = std::vector<float>(RB, 0.f), lo = std::vector<float>(RB / 4, 0.f);
    std::array<Hop, NH> hops;
    Biquad lp1, lp2;
    int64_t w = 0;
    float lastPeriod = 240;
    PitchAnalysis() { lp1.lowpass(3500, 0.54f); lp2.lowpass(3500, 1.31f); }
    void reset();
    bool push(float s) {  // returns true when a new hop has been analysed
        x[w & M] = s;
        float f = lp2.process(lp1.process(s));
        if ((w & 3) == 3) lo[(w >> 2) & (RB / 4 - 1)] = f;
        w++;
        if ((w & (HOP - 1)) == 0) { analyse(); return true; }
        return false;
    }
    int64_t hopIndex() const { return w / HOP; }
    static int64_t hopFor(int64_t t) { return (t + CENTER + HOP / 2) / HOP; }
    const Hop& hop(int64_t k) const { return hops[k & (NH - 1)]; }
    inline float read(double p) const {
        int64_t i = int64_t(std::floor(p)); float f = float(p - i);
        float ym = x[(i - 1) & M], y0 = x[i & M], y1 = x[(i + 1) & M], y2 = x[(i + 2) & M];
        float c1 = 0.5f * (y1 - ym), c2 = ym - 2.5f * y0 + 2.f * y1 - 0.5f * y2, c3 = 0.5f * (y2 - ym) + 1.5f * (y0 - y1);
        return ((c3 * f + c2) * f + c1) * f + y0;
    }
private:
    void analyse();
};

// One resynthesised voice reading grains from a PitchAnalysis.
struct PsolaVoice {
    static constexpr int LATENCY = 1728;
    std::vector<float> out = std::vector<float>(PitchAnalysis::RB, 0.f), ws = out;
    std::array<float, PitchAnalysis::NH> ratio;
    double ts = 0;
    double ta = -1;
    float formant = 1.f;
    PsolaVoice() { ratio.fill(1.f); }
    void reset();
    void setRatio(int64_t hop, float r) { ratio[hop & (PitchAnalysis::NH - 1)] = r; }
    void synth(const PitchAnalysis& a);               // call at least every 64 samples
    inline float pop(int64_t t) {                     // output sample for input time t (= w - LATENCY)
        if (t < 0) return 0.f;
        int i = int(t & PitchAnalysis::M);
        float y = out[i] / std::max(0.5f, ws[i]);
        out[i] = 0; ws[i] = 0;
        return y;
    }
};

struct AutoTune {
    PitchAnalysis an;
    PsolaVoice v;
    int key = 0, scale = 0;
    float speedMs = 0, amount = 1;
    float corr = 0, target = -1;
    bool wasVoiced = false;
    std::atomic<float> detected{0}, tuned{0};         // MIDI notes for the on-screen tuner
    void reset() { an.reset(); v.reset(); corr = 0; target = -1; wasVoiced = false; }
    void process(float* x, int n);
    static constexpr int LATENCY = PsolaVoice::LATENCY;
};

struct Harmony {
    PitchAnalysis an;
    PsolaVoice v[2];
    int key = 0, scale = 0, deg[2] = {2, 4};
    float target = -1;
    bool live = false;                                // live: dry is not delayed
    Ring<4096> dry, dryR;
    void reset() { an.reset(); v[0].reset(); v[1].reset(); dry.reset(); dryR.reset(); target = -1; }
    void process(float* l, float* r, int n, float mix);
    static constexpr int LATENCY = PsolaVoice::LATENCY;
};

// Constant-latency pitch shifter for any material: resampling read head with
// correlation-matched splices.
struct SpliceShifter {
    static constexpr int DMIN = 640, XF = 512, JMIN = 480, JMAX = 1500, LATENCY = 1200;
    Ring<8192> b[2];
    float d = LATENCY, dOld = 0;
    int xf = 0;
    void reset() { b[0].reset(); b[1].reset(); d = LATENCY; xf = 0; }
    void process(float* l, float* r, int n, float ratio);   // r may be null
private:
    int bestJump(int dir, bool st);
};

}  // namespace sifox
