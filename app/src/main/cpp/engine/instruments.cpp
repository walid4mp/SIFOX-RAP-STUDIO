#include "instruments.h"
#include <mutex>

namespace sifox {
namespace {
struct KitDef {
    float kStart, kEnd, kSweep, kDecay, kDrive;       // kick
    float sTone, sDecay, sNoise, sSnap;               // snare
    float hatDecay, hatTone, openDecay;               // hats
    float percPitch; int lofi;                        // lofi: bit/sample-rate reduction
};
// Algerian Trap, Drill DZ, Rai Rap, Boom Bap, Lo-Fi, Melodic Rap
const KitDef kKitDefs[kKits] = {
    {190, 46, 30, 0.42f, 2.2f, 190, 0.16f, 0.75f, 1.0f, 0.045f, 8500, 0.30f, 1.00f, 0},
    {230, 50, 22, 0.30f, 3.0f, 230, 0.12f, 0.85f, 1.3f, 0.035f, 9500, 0.24f, 1.15f, 0},
    {150, 55, 28, 0.28f, 1.5f, 200, 0.14f, 0.70f, 0.8f, 0.050f, 7800, 0.32f, 0.92f, 0},
    {130, 58, 24, 0.24f, 2.6f, 175, 0.20f, 0.65f, 0.7f, 0.060f, 6500, 0.28f, 0.85f, 1},
    {110, 52, 34, 0.26f, 1.3f, 160, 0.18f, 0.55f, 0.5f, 0.055f, 5000, 0.25f, 0.80f, 2},
    {170, 44, 32, 0.38f, 1.6f, 205, 0.18f, 0.70f, 0.8f, 0.040f, 9000, 0.34f, 1.08f, 0},
};
inline float ex(float t, float d) { return std::exp(-t / d); }

void finish(std::vector<float>& s, float peak, int lofi) {
    if (lofi) {
        const int hold = lofi == 1 ? 2 : 3; const float q = lofi == 1 ? 2048.f : 512.f;
        Biquad lp; lp.lowpass(lofi == 1 ? 11000 : 7500);
        for (size_t i = 0; i < s.size(); i++) s[i] = std::round(s[i - i % hold] * q) / q;
        for (auto& x : s) x = lp.process(x);
    }
    float m = 1e-9f; for (float x : s) m = std::max(m, std::fabs(x));
    const int f = std::min<int>(480, int(s.size()));
    for (size_t i = 0; i < s.size(); i++) {
        s[i] *= peak / m;
        if (i + f > s.size()) s[i] *= float(s.size() - i) / f;
    }
}
float metal(double t, float base) {   // six inharmonic squares, the classic analogue cymbal source
    static const float r[6] = {1.f, 1.342f, 1.2312f, 1.6532f, 1.9523f, 2.1523f};
    float s = 0; for (float k : r) s += std::sin(2 * M_PI * base * k * t) > 0 ? 1.f : -1.f; return s / 6;
}
}  // namespace

std::vector<float> renderDrum(int kit, int pad) {
    const KitDef& K = kKitDefs[std::min(std::max(kit, 0), kKits - 1)];
    Rng rng; rng.s = 77777u + kit * 131u + pad * 7919u;
    auto buf = [](float sec) { return std::vector<float>(size_t(sec * kSR), 0.f); };
    std::vector<float> s;
    double ph = 0, ph2 = 0;
    switch (pad) {
        case KICK: {
            s = buf(K.kDecay * 3);
            for (size_t i = 0; i < s.size(); i++) {
                const float t = float(i) / kSR;
                ph += 2 * M_PI * (K.kEnd + (K.kStart - K.kEnd) * ex(t, K.kSweep * 0.001f)) / kSR;
                const float body = float(std::sin(ph)) * ex(t, K.kDecay), click = rng.next() * ex(t, 0.002f) * 0.35f;
                s[i] = std::tanh((body + click) * K.kDrive);
            }
            finish(s, 0.95f, K.lofi); break;
        }
        case SNARE: {
            s = buf(K.sDecay * 4); Biquad hp, pk; hp.highpass(1400); pk.peak(4500, 0.8f, 5);
            for (size_t i = 0; i < s.size(); i++) {
                const float t = float(i) / kSR;
                ph += 2 * M_PI * K.sTone * (1 + 0.7f * ex(t, 0.008f)) / kSR; ph2 += 2 * M_PI * K.sTone * 1.78f / kSR;
                const float tone = (float(std::sin(ph)) + 0.5f * float(std::sin(ph2))) * ex(t, K.sDecay * 0.45f);
                const float nz = pk.process(hp.process(rng.next())) * (ex(t, K.sDecay) + K.sSnap * ex(t, 0.006f));
                s[i] = std::tanh(1.4f * (tone * (1.1f - K.sNoise) * 1.6f + nz * K.sNoise));
            }
            finish(s, 0.85f, K.lofi); break;
        }
        case CLAP: {
            s = buf(0.45f); Biquad bp, hp; bp.bandpass(1300 + 200 * kit, 0.9f); hp.highpass(500);
            for (size_t i = 0; i < s.size(); i++) {
                const float t = float(i) / kSR; float e = 0;
                for (int k = 0; k < 3; k++) { const float u = t - k * 0.0105f; if (u >= 0) e = std::max(e, ex(u, 0.0035f)); }
                if (t > 0.0315f) e = std::max(e, 0.85f * ex(t - 0.0315f, 0.075f));
                s[i] = std::tanh(4.f * hp.process(bp.process(rng.next())) * e);
            }
            finish(s, 0.8f, K.lofi); break;
        }
        case HAT: case OPENHAT: case CRASH: {
            const float d = pad == HAT ? K.hatDecay : pad == OPENHAT ? K.openDecay : 1.1f;
            s = buf(std::min(d * 5, 3.f)); Biquad h1, h2; h1.highpass(pad == CRASH ? 3500 : K.hatTone * 0.85f, 0.9f); h2.highpass(pad == CRASH ? 3000 : K.hatTone * 0.8f);
            const float base = pad == CRASH ? 310.f : 520.f;
            for (size_t i = 0; i < s.size(); i++) {
                const float t = float(i) / kSR;
                s[i] = h2.process(h1.process(0.6f * metal(t, base) + 0.7f * rng.next())) * ex(t, d) * (1 - ex(t, 0.0005f));
            }
            finish(s, pad == CRASH ? 0.7f : 0.55f, K.lofi); break;
        }
        case RIM: {
            s = buf(0.12f);
            for (size_t i = 0; i < s.size(); i++) { const float t = float(i) / kSR;
                s[i] = (float(std::sin(2 * M_PI * 1720 * t)) + 0.8f * float(std::sin(2 * M_PI * 830 * K.percPitch * t))) * ex(t, 0.012f) + rng.next() * 0.4f * ex(t, 0.003f); }
            finish(s, 0.7f, K.lofi); break;
        }
        case TOM: {
            s = buf(0.6f);
            for (size_t i = 0; i < s.size(); i++) { const float t = float(i) / kSR;
                ph += 2 * M_PI * 105 * K.percPitch * (1 + 0.6f * ex(t, 0.03f)) / kSR; s[i] = std::tanh(1.5f * float(std::sin(ph)) * ex(t, 0.16f) + 0.15f * rng.next() * ex(t, 0.01f)); }
            finish(s, 0.8f, K.lofi); break;
        }
        case PERC: {  // conga-like
            s = buf(0.4f);
            for (size_t i = 0; i < s.size(); i++) { const float t = float(i) / kSR;
                ph += 2 * M_PI * 330 * K.percPitch * (1 + 0.25f * ex(t, 0.012f)) / kSR; s[i] = float(std::sin(ph)) * ex(t, 0.085f) + 0.35f * float(std::sin(2.2 * ph)) * ex(t, 0.03f) + 0.3f * rng.next() * ex(t, 0.004f); }
            finish(s, 0.7f, K.lofi); break;
        }
        case DOUM: {  // derbouka, centre stroke
            s = buf(0.6f);
            for (size_t i = 0; i < s.size(); i++) { const float t = float(i) / kSR;
                ph += 2 * M_PI * 92 * K.percPitch * (1 + 0.5f * ex(t, 0.02f)) / kSR; s[i] = std::tanh(1.4f * (float(std::sin(ph)) * ex(t, 0.13f) + 0.3f * float(std::sin(2.3 * ph)) * ex(t, 0.05f) + 0.25f * rng.next() * ex(t, 0.005f))); }
            finish(s, 0.85f, K.lofi); break;
        }
        case TEK: {  // derbouka, rim stroke
            s = buf(0.25f); Biquad bp; bp.bandpass(3200 * K.percPitch, 1.6f);
            for (size_t i = 0; i < s.size(); i++) { const float t = float(i) / kSR;
                s[i] = (0.7f * float(std::sin(2 * M_PI * 610 * K.percPitch * t)) + 0.6f * float(std::sin(2 * M_PI * 1390 * K.percPitch * t)) + 0.4f * float(std::sin(2 * M_PI * 2310 * K.percPitch * t))) * ex(t, 0.035f) + 2.f * bp.process(rng.next()) * ex(t, 0.018f); }
            finish(s, 0.7f, K.lofi); break;
        }
        default: {  // karkabou: iron castanets, a double metallic strike
            s = buf(0.3f); Biquad hp; hp.highpass(1800);
            for (size_t i = 0; i < s.size(); i++) { const float t = float(i) / kSR; float y = 0;
                for (int k = 0; k < 2; k++) { const float u = t - k * 0.021f; if (u < 0) continue; const float g = k ? 1.f : 0.6f;
                    y += g * ex(u, 0.045f) * (float(std::sin(2 * M_PI * 2150 * u)) + 0.8f * float(std::sin(2 * M_PI * 3370 * u)) + 0.6f * float(std::sin(2 * M_PI * 5210 * u))) + g * rng.next() * ex(u, 0.006f); }
                s[i] = hp.process(y); }
            finish(s, 0.6f, K.lofi);
        }
    }
    return s;
}

SamplePtr drumSample(int kit, int pad) {
    static std::mutex m; static SamplePtr cache[kKits][kPads];
    std::lock_guard<std::mutex> g(m);
    auto& c = cache[std::min(std::max(kit, 0), kKits - 1)][std::min(std::max(pad, 0), kPads - 1)];
    if (!c) c = std::make_shared<const std::vector<float>>(renderDrum(kit, pad));
    return c;
}

// ------------------------------------------------------------------------------------ synth
namespace {
struct Preset { float att, dec, sus, rel, cutoff, fenvAmt, fdec, gain, glideMs; };
const Preset kP[I_COUNT] = {
    /*808*/     {0.002f, 1.6f, 0.25f, 0.06f, 0, 0, 0.05f, 0.80f, 45},
    /*sub*/     {0.005f, 0.5f, 0.85f, 0.05f, 0, 0, 0.1f, 0.65f, 30},
    /*reese*/   {0.008f, 0.6f, 0.85f, 0.08f, 420, 700, 0.35f, 0.55f, 40},
    /*pluckb*/  {0.002f, 0.35f, 0.2f, 0.05f, 220, 2400, 0.12f, 0.70f, 0},
    /*epiano*/  {0.002f, 1.4f, 0.12f, 0.18f, 0, 0, 0.35f, 0.34f, 0},
    /*bell*/    {0.001f, 1.6f, 0.0f, 0.5f, 0, 0, 0.6f, 0.28f, 0},
    /*gasba*/   {0.045f, 0.3f, 0.85f, 0.09f, 0, 0, 0.1f, 0.34f, 0},
    /*strings*/ {0.12f, 0.8f, 0.8f, 0.35f, 2600, 0, 0.5f, 0.17f, 0},
    /*lead*/    {0.004f, 0.4f, 0.65f, 0.09f, 2400, 3500, 0.2f, 0.20f, 0},
    /*guitar*/  {0.001f, 0.7f, 0.0f, 0.12f, 700, 5200, 0.09f, 0.42f, 0},
    /*rai*/     {0.012f, 0.3f, 0.75f, 0.07f, 3000, 1500, 0.15f, 0.20f, 0},
};
inline float blep(float t, float dt) {
    if (t < dt) { t /= dt; return t + t - t * t - 1.f; }
    if (t > 1.f - dt) { t = (t - 1.f) / dt; return t * t + t + t + 1.f; }
    return 0.f;
}
inline float saw(float p, float dt) { return 2.f * p - 1.f - blep(p, dt); }
inline float sq(float p, float dt, float w) { float q = p + 1 - w; if (q >= 1) q -= 1; return 0.5f * (saw(p, dt) - saw(q, dt)); }
inline float adv(float& p, float d) { p += d; if (p >= 1) p -= 1; return p; }
}  // namespace

void Synth::noteOn(int note, float vel, int64_t len) {
    const Preset& P = kP[inst];
    const bool mono = inst <= I_PLUCKBASS;
    SynthVoice* s = nullptr;
    if (mono) {
        s = &v[0];
        for (int i = 1; i < 12; i++) if (v[i].on && !v[i].released) v[i].left = 0;
        if (s->on && !s->released && s->left > 64 && s->inst == inst && P.glideMs > 0) {   // overlapping notes slide
            s->tgt = midiToHz(float(note)); s->note = note; s->left = len; s->vel = vel; return;
        }
    } else {
        for (auto& x : v) if (!x.on) { s = &x; break; }
        if (!s) { s = &v[0]; for (auto& x : v) if (x.age > s->age) s = &x; }
    }
    const uint32_t seed = s->rng.s;
    *s = SynthVoice(); s->rng.s = seed;
    s->on = true; s->mono = mono; s->inst = inst; s->note = note; s->left = len; s->vel = vel;
    s->freq = s->tgt = midiToHz(float(note));
    s->ph[1] = mono ? 0.f : 0.37f; s->ph[2] = mono ? 0.f : 0.71f;
}

void Synth::render(float* L, float* R, int n) {
    for (int vi = 0; vi < 12; vi++) {
        SynthVoice& s = v[vi];
        if (!s.on) continue;
        const Preset& P = kP[s.inst];
        const float gl = P.glideMs > 0 ? 1.f - msCoef(P.glideMs * 0.4f) : 1.f;
        const float kd = std::exp(-1.f / (P.dec * kSR)), kf = std::exp(-1.f / (P.fdec * kSR)), kr = std::exp(-4.f / (P.rel * kSR));
        const float pan = s.mono ? 0.f : 0.12f * ((vi % 5) - 2);
        float cut = 0;
        for (int i = 0; i < n; i++) {
            if (s.left-- <= 0 && !s.released) { s.released = true; s.relv = 1; }
            s.freq += (s.tgt - s.freq) * gl;
            const float t = float(s.age) / kSR;
            // envelope: linear attack, exponential decay to sustain, exponential release
            if (t < P.att) s.env = t / P.att; else s.env = P.sus + (s.env - P.sus) * kd;
            s.fenv = s.age == 0 ? 1.f : s.fenv * kf;
            float a = s.env;
            if (s.released) { s.relv *= kr; a *= s.relv; if (s.relv < 0.0005f) { s.on = false; break; } }
            else if (P.sus <= 0 && t > P.att && s.env < 0.0005f) { s.on = false; break; }
            s.age++;
            float vib = 1.f;
            if (s.inst == I_GASBA || s.inst == I_RAI || s.inst == I_LEAD || s.inst == I_STRINGS) {
                adv(s.vib, 5.4f / kSR);
                vib = 1.f + (s.inst == I_RAI ? 0.009f : 0.005f) * std::min(1.f, t * 3.f) * std::sin(2 * kPi * s.vib);
            }
            const float f = s.freq * vib, dt = f / kSR;
            float y = 0;
            switch (s.inst) {
                case I_808: { const float pf = 1.f + 2.2f * s.fenv * s.fenv; adv(s.ph[0], dt * pf); y = std::tanh(2.4f * a * std::sin(2 * kPi * s.ph[0])) * 0.95f; a = 1; break; }
                case I_SUB: adv(s.ph[0], dt); y = std::sin(2 * kPi * s.ph[0]) + 0.12f * std::sin(4 * kPi * s.ph[0]); break;
                case I_REESE: y = 0.5f * (saw(adv(s.ph[0], dt * 1.006f), dt) + saw(adv(s.ph[1], dt * 0.994f), dt)); break;
                case I_PLUCKBASS: y = 0.6f * saw(adv(s.ph[0], dt), dt) + 0.5f * sq(adv(s.ph[1], dt), dt, 0.5f); break;
                case I_EPIANO: { adv(s.ph[0], dt); adv(s.ph[1], dt * 14.f); adv(s.ph[2], dt);
                    y = std::sin(2 * kPi * s.ph[0] + 0.35f * s.fenv * std::sin(2 * kPi * s.ph[1])) + 0.5f * std::sin(2 * kPi * s.ph[2] + (0.4f + 1.1f * s.vel * s.fenv) * std::sin(2 * kPi * s.ph[2])); break; }
                case I_BELL: { adv(s.ph[0], dt); adv(s.ph[1], dt * 3.51f); adv(s.ph[2], dt * 2.f);
                    y = std::sin(2 * kPi * s.ph[0] + 1.8f * s.fenv * std::sin(2 * kPi * s.ph[1])) + 0.3f * std::sin(2 * kPi * s.ph[2]); break; }
                case I_GASBA: { adv(s.ph[0], dt); const float w = 2 * kPi * s.ph[0];   // breathy reed flute
                    const float nz = s.rng.next(); const float bw = clampf(2.f * std::sin(kPi * std::min(2 * f, 9000.f) / kSR), 0.f, 0.9f);
                    s.lp[0] += bw * s.bp[0]; const float hpv = nz - s.lp[0] - 0.25f * s.bp[0]; s.bp[0] += bw * hpv;
                    y = std::sin(w) + 0.38f * std::sin(2 * w) + 0.22f * std::sin(3 * w) + 0.07f * std::sin(4 * w) + 0.22f * s.bp[0] * (0.7f + s.fenv); break; }
                case I_STRINGS: y = saw(adv(s.ph[0], dt), dt) + saw(adv(s.ph[1], dt * 1.005f), dt) + saw(adv(s.ph[2], dt * 0.995f), dt); break;
                case I_LEAD: y = saw(adv(s.ph[0], dt), dt) + 0.7f * saw(adv(s.ph[1], dt * 1.004f), dt); break;
                case I_GUITAR: y = 0.7f * sq(adv(s.ph[0], dt), dt, 0.22f) + 0.5f * saw(adv(s.ph[1], dt * 1.001f), dt); break;
                default: y = sq(adv(s.ph[0], dt), dt, 0.35f) + 0.4f * saw(adv(s.ph[1], dt * 1.003f), dt); break;
            }
            if (P.cutoff > 0) {
                if ((s.age & 15) == 1 || i == 0) {
                    const float fc = std::min(P.cutoff + P.fenvAmt * s.fenv * (0.5f + 0.5f * s.vel) + s.freq * 0.8f, 12000.f);
                    cut = 1.f - std::exp(-2 * kPi * fc / kSR);
                }
                s.lp[0] += cut * (y - s.lp[0]); s.lp[1] += cut * (s.lp[0] - s.lp[1]); y = s.lp[1];
            }
            y *= a * P.gain * s.vel;
            L[i] += y * (1 - pan); R[i] += y * (1 + pan);
        }
    }
}
}  // namespace sifox
