#include "pitch.h"

namespace sifox {
const Scale kScales[] = {
    {"chromatic", 12, {0, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000, 1100}},
    {"minor", 7, {0, 200, 300, 500, 700, 800, 1000}},
    {"major", 7, {0, 200, 400, 500, 700, 900, 1100}},
    {"harmonic_minor", 7, {0, 200, 300, 500, 700, 800, 1100}},
    {"dorian", 7, {0, 200, 300, 500, 700, 900, 1000}},
    {"minor_pentatonic", 5, {0, 300, 500, 700, 1000}},
    {"blues", 6, {0, 300, 500, 600, 700, 1000}},
    {"hijaz", 7, {0, 100, 400, 500, 700, 800, 1000}},
    {"kurd", 7, {0, 100, 300, 500, 700, 800, 1000}},
    {"nikriz", 7, {0, 200, 300, 600, 700, 900, 1000}},
    {"rast", 7, {0, 200, 350, 500, 700, 900, 1050}},
    {"bayati", 7, {0, 150, 300, 500, 700, 800, 1000}},
    {"saba", 7, {0, 150, 300, 400, 700, 800, 1000}},
    {"sikah", 7, {0, 150, 350, 550, 700, 850, 1050}},
};
const int kNumScales = int(sizeof(kScales) / sizeof(kScales[0]));

static const Scale& scaleAt(int s) { return kScales[std::min(std::max(s, 0), kNumScales - 1)]; }

float snapToScale(float midi, int key, int scale, float prev) {
    const Scale& s = scaleAt(scale);
    float rel = midi - key;
    float oct = std::floor(rel / 12.f);
    float best = midi, bd = 1e9f;
    for (int o = -1; o <= 1; o++)
        for (int i = 0; i < s.n; i++) {
            float c = key + (oct + o) * 12.f + s.cents[i] * 0.01f, d = std::fabs(c - midi);
            if (prev > 0 && std::fabs(c - prev) < 0.01f) d -= 0.15f;
            if (d < bd) { bd = d; best = c; }
        }
    return best;
}

float shiftDegrees(float midi, int key, int scale, int degrees) {
    const Scale& s = scaleAt(scale);
    float rel = midi - key;
    int oct = int(std::floor(rel / 12.f + 1e-4f));
    float c = (rel - oct * 12.f) * 100.f;
    int idx = 0; float bd = 1e9f;
    for (int i = 0; i < s.n; i++) { float d = std::fabs(s.cents[i] - c); if (d < bd) { bd = d; idx = i; } }
    int k = idx + degrees, o = int(std::floor(float(k) / s.n));
    return key + (oct + o) * 12.f + s.cents[k - o * s.n] * 0.01f;
}

void PitchAnalysis::reset() {
    std::fill(x.begin(), x.end(), 0.f); std::fill(lo.begin(), lo.end(), 0.f);
    hops.fill(Hop()); lp1.reset(); lp2.reset(); w = 0; lastPeriod = 240;
}

void PitchAnalysis::analyse() {
    Hop h; h.period = lastPeriod;
    constexpr int LM = RB / 4 - 1, LW = W / 4, LT = MAXP / 4;
    const int64_t s = (w - W - MAXP) >> 2;
    float b[LW + LT + 2];
    float en = 0;
    for (int i = 0; i < LW + LT + 2; i++) { b[i] = (s + i) < 0 ? 0.f : lo[(s + i) & LM]; if (i < LW + LT) en += b[i] * b[i]; }
    if (en / (LW + LT) > 1e-6f) {  // -60 dBFS
        float dn[LT + 2]; dn[0] = 1; float sum = 0;
        for (int t = 1; t <= LT + 1; t++) {
            float d = 0;
            for (int j = 0; j < LW; j++) { float e = b[j] - b[j + t]; d += e * e; }
            sum += d;
            dn[t] = sum > 0 ? d * t / sum : 1.f;
        }
        int best = 0;
        float thr = 0.12f;
        for (int pass = 0; pass < 2 && !best; pass++, thr = 0.25f)
            for (int t = MINP / 4; t <= LT; t++)
                if (dn[t] < thr) { while (t < LT && dn[t + 1] < dn[t]) t++; best = t; break; }
        if (best) {
            // refine at the full rate
            const int64_t s0 = w - W - MAXP - 8;
            const int c = best * 4, R = 6;
            float d[2 * R + 1];
            int bi = 0;
            for (int k = -R; k <= R; k++) {
                float a = 0; int t = c + k;
                for (int j = 0; j < W; j++) { float e = x[(s0 + j) & M] - x[(s0 + j + t) & M]; a += e * e; }
                d[k + R] = a;
                if (a < d[bi]) bi = k + R;
            }
            float p = float(c + bi - R);
            if (bi > 0 && bi < 2 * R) {
                float q = d[bi - 1] - 2 * d[bi] + d[bi + 1];
                if (q > 0) p += clampf(0.5f * (d[bi - 1] - d[bi + 1]) / q, -0.5f, 0.5f);
            }
            if (p >= MINP && p <= MAXP) { h.period = p; h.f0 = kSR / p; h.voiced = true; lastPeriod = p; }
        }
    }
    hops[hopIndex() & (NH - 1)] = h;
}

void PsolaVoice::reset() {
    std::fill(out.begin(), out.end(), 0.f); std::fill(ws.begin(), ws.end(), 0.f);
    ratio.fill(1.f); ts = 0; ta = -1;
}

void PsolaVoice::synth(const PitchAnalysis& a) {
    constexpr int M = PitchAnalysis::M;
    while (true) {
        const int64_t t0 = int64_t(std::llround(ts));
        const int64_t k = PitchAnalysis::hopFor(t0);
        if (t0 + 975 > a.w || k > a.hopIndex()) return;
        const auto& h = a.hop(k);
        float half, step, fr = 1.f;
        double src;
        if (h.voiced) {
            const float p = h.period, r = clampf(ratio[k & (PitchAnalysis::NH - 1)], 0.4f, 2.5f);
            if (ta < 0 || ta < ts - 2 * p) {
                // first voiced grain: move onto the largest sample of the coming period, so that
                // synthesis marks coincide with analysis marks and ratio 1 is transparent
                int64_t bi = t0; float bv = -1;
                for (int64_t i = t0; i < t0 + int64_t(p); i++) {
                    float v = std::fabs(a.x[i & M]); if (v > bv) { bv = v; bi = i; }
                }
                ta = ts = double(bi);
                continue;
            } else {
                while (ta + p * 0.5 < ts) {
                    // next mark: one period on, nudged to best match the previous grain
                    const int c = int(std::lround(ta)), sr = std::max(2, int(p * 0.06f)), hw = int(p * 0.5f);
                    float bc = -1e30f; int bk = 0;
                    const int pi = int(std::lround(p));
                    for (int s = -sr; s <= sr; s++) {
                        float cc = 0, e = 1e-9f;
                        for (int j = -hw; j <= hw; j += 3) {
                            float u = a.x[(c + j) & M], v = a.x[(c + pi + s + j) & M];
                            cc += u * v; e += v * v;
                        }
                        cc /= std::sqrt(e);
                        cc *= 1.f - 0.02f * std::abs(s) / sr;
                        if (cc > bc) { bc = cc; bk = s; }
                    }
                    ta += (std::abs(bk) <= 1) ? double(p) : double(pi + bk);
                }
            }
            src = ta;
            fr = formant;
            half = fr > 1.f ? p / fr : p;
            step = p / r;
        } else {
            half = step = 240; src = double(t0); ta = -1;
        }
        const int H = int(half);
        const float cs = kPi / half;
        const double frac = h.voiced ? (double(t0) - ts) : 0.0;   // sub-sample grain placement
        for (int i = -H; i <= H; i++) {
            const int64_t o = t0 + i;
            if (o < 0) continue;
            const float g = 0.5f + 0.5f * std::cos(cs * i);
            out[o & M] += g * (h.voiced ? a.read(src + (i + frac) * fr) : a.x[o & M]);
            ws[o & M] += g;
        }
        ts += step;
    }
}

void AutoTune::process(float* x, int n) {
    const float hopMs = 1000.f * PitchAnalysis::HOP / kSR;
    for (int i = 0; i < n; i++) {
        if (an.push(x[i])) {
            const auto& h = an.hop(an.hopIndex());
            float r = 1.f;
            if (h.voiced) {
                const float m = hzToMidi(h.f0);
                target = snapToScale(m, key, scale, wasVoiced ? target : -1.f);
                const float want = (target - m) * amount;
                if (!wasVoiced) corr = speedMs <= 1.f ? want : 0.f;
                corr += (want - corr) * (speedMs <= 1.f ? 1.f : 1.f - std::exp(-hopMs / speedMs));
                r = std::pow(2.f, corr / 12.f);
                detected.store(m, std::memory_order_relaxed);
                tuned.store(m + corr, std::memory_order_relaxed);
            } else {
                detected.store(0, std::memory_order_relaxed);
            }
            wasVoiced = h.voiced;
            v.setRatio(an.hopIndex(), r);
        }
        if ((an.w & 63) == 0) v.synth(an);
        x[i] = v.pop(an.w - 1 - LATENCY);
    }
}

void Harmony::process(float* l, float* r, int n, float mix) {
    for (int i = 0; i < n; i++) {
        const float in = 0.5f * (l[i] + r[i]);
        if (an.push(in)) {
            const auto& h = an.hop(an.hopIndex());
            if (h.voiced) {
                const float m = hzToMidi(h.f0);
                target = snapToScale(m, key, scale, target);
                for (int k = 0; k < 2; k++)
                    v[k].setRatio(an.hopIndex(), std::pow(2.f, (shiftDegrees(target, key, scale, deg[k]) - m) / 12.f));
            } else { target = -1; v[0].setRatio(an.hopIndex(), 1.f); v[1].setRatio(an.hopIndex(), 1.f); }
        }
        if ((an.w & 63) == 0) { v[0].synth(an); v[1].synth(an); }
        const int64_t t = an.w - 1 - LATENCY;
        const float a = deg[0] ? v[0].pop(t) : (v[0].pop(t), 0.f), b = deg[1] ? v[1].pop(t) : (v[1].pop(t), 0.f);
        dry.push(l[i]);
        const float dl = live ? l[i] : dry.at(LATENCY + 1);
        dryR.push(r[i]);
        const float dr = live ? r[i] : dryR.at(LATENCY + 1);
        l[i] = dl + mix * (0.85f * a + 0.35f * b);
        r[i] = dr + mix * (0.35f * a + 0.85f * b);
    }
}

int SpliceShifter::bestJump(int dir, bool st) {
    // dir=+1: move the head further back in time, -1: closer to now
    const int base = int(d);
    auto s = [&](int dl) { return st ? b[0].at(dl) + b[1].at(dl) : b[0].at(dl); };
    int best = JMIN; float bc = -1e30f;
    float ref[128];
    for (int j = 0; j < 128; j++) ref[j] = s(base + j * 4);
    auto score = [&](int J, int stp, int cnt) {
        float c = 0, e = 1e-9f;
        for (int j = 0; j < cnt; j++) { float v = s(base + dir * J + j * stp); c += (stp == 4 ? ref[j] : s(base + j * stp)) * v; e += v * v; }
        return c / std::sqrt(e);
    };
    const int jmax = dir > 0 ? JMAX : std::min(JMAX, base - DMIN);
    for (int J = JMIN; J <= jmax; J += 4) { float c = score(J, 4, 128); if (c > bc) { bc = c; best = J; } }
    int c0 = best; bc = -1e30f;
    for (int J = c0 - 4; J <= c0 + 4; J++) { float c = score(J, 2, 256); if (c > bc) { bc = c; best = J; } }
    return best;
}

void SpliceShifter::process(float* l, float* r, int n, float ratio) {
    const float inc = 1.f - ratio;
    for (int i = 0; i < n; i++) {
        b[0].push(l[i]); if (r) b[1].push(r[i]);
        d += inc;
        if (xf > 0) dOld += inc;
        else if (ratio > 1.f && d < DMIN) { dOld = d; d += bestJump(+1, r != nullptr); xf = XF; }
        else if (ratio < 1.f && d > DMIN + JMAX) { dOld = d; d -= bestJump(-1, r != nullptr); xf = XF; }
        float a = b[0].cubic(d), c = r ? b[1].cubic(d) : 0.f;
        if (xf > 0) {
            const float g = float(xf) / XF, od = std::max(dOld, 2.f);
            a = a * (1 - g) + b[0].cubic(od) * g;
            if (r) c = c * (1 - g) + b[1].cubic(od) * g;
            xf--;
        }
        l[i] = a; if (r) r[i] = c;
    }
}
}  // namespace sifox
