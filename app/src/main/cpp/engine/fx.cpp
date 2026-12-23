#include "fx.h"

namespace sifox {
#define X(id, a, b, c) {#id, a, b, c},
const ParamInfo kTrackParams[TP_COUNT] = {SIFOX_TRACK_PARAMS(X)};
const ParamInfo kMasterParams[MP_COUNT] = {SIFOX_MASTER_PARAMS(X)};
#undef X

// ---------------------------------------------------------------- noise reduction
NoiseReducer::NoiseReducer() : win(N), in(N), acc(N), noise(BINS), minCur(BINS), minPrev(BINS), smooth(BINS), prevGain(BINS), prevPost(BINS), spec(N) {
    for (int i = 0; i < N; i++) win[i] = std::sqrt(0.5f - 0.5f * std::cos(2 * kPi * i / N));
    reset();
}
void NoiseReducer::reset() {
    for (auto* v : {&in, &acc, &noise, &smooth, &prevPost}) std::fill(v->begin(), v->end(), 0.f);
    std::fill(minCur.begin(), minCur.end(), 1e9f); std::fill(minPrev.begin(), minPrev.end(), 1e9f);
    std::fill(prevGain.begin(), prevGain.end(), 1.f);
    pos = frames = blockFrames = 0;
}
void NoiseReducer::process(float* x, int n) {
    for (int i = 0; i < n; i++) {
        const float y = acc[pos];
        acc[pos] = 0; in[pos] = x[i]; x[i] = y;
        pos = (pos + 1) & (N - 1);
        if ((pos & (HOP - 1)) == 0) frame();
    }
}
void NoiseReducer::frame() {
    float en = 0;
    for (int i = 0; i < N; i++) { const float s = in[(pos + i) & (N - 1)]; en += s * s; spec[i] = s * win[i]; }
    fft.run(spec.data(), false);
    const bool silent = en / N < 1e-11f;  // digital silence between clips must not be learnt as "noise"
    if (!silent) {
        frames++; blockFrames++;
        for (int k = 0; k < BINS; k++) {
            const float p = std::norm(spec[k]);
            smooth[k] = frames == 1 ? p : 0.8f * smooth[k] + 0.2f * p;
            if (frames > 4) minCur[k] = std::min(minCur[k], smooth[k]);
        }
        if (blockFrames >= 188) {  // 1 s blocks; the minimum covers the last 1-2 s
            blockFrames = 0;
            minPrev = minCur;
            std::fill(minCur.begin(), minCur.end(), 1e9f);
        }
        for (int k = 0; k < BINS; k++) {
            const float m = std::min(minCur[k], minPrev[k]);
            const float est = m < 1e8f ? m * 2.2f : 0.f;    // bias compensation of the minimum
            // a sustained note raises the minimum: only let the estimate rise slowly
            noise[k] = noise[k] <= 0 ? est : (est < noise[k] ? 0.7f * noise[k] + 0.3f * est : std::min(est, noise[k] * 1.004f));
        }
    }
    const float floorG = dbToGain(-36.f * amount), over = 1.f + 1.5f * amount;
    float g[BINS];
    for (int k = 0; k < BINS; k++) {
        const float nz = noise[k] * over + 1e-12f;
        const float post = std::norm(spec[k]) / nz;
        // decision-directed a-priori SNR (Ephraim-Malah) keeps musical noise down
        const float prio = 0.96f * prevGain[k] * prevGain[k] * prevPost[k] + 0.04f * std::max(post - 1.f, 0.f);
        const float wg = prio / (1.f + prio);
        g[k] = std::max(wg, floorG);
        prevGain[k] = wg; prevPost[k] = post;
    }
    for (int k = 0; k < BINS; k++) {
        const float s = k > 0 && k < BINS - 1 ? 0.25f * g[k - 1] + 0.5f * g[k] + 0.25f * g[k + 1] : g[k];
        spec[k] *= s;
        if (k > 0 && k < N / 2) spec[N - k] = std::conj(spec[k]);
    }
    fft.run(spec.data(), true);
    for (int i = 0; i < N; i++) acc[(pos + i) & (N - 1)] += spec[i].real() * win[i] * 0.5f;
}

// ---------------------------------------------------------------- dynamics
void DeEsser::process(float* l, float* r, int n, float f, float amt) {
    if (f != freq) {
        freq = f;
        lp1.design([&](Biquad& b) { b.lowpass(f); }); lp2.design([&](Biquad& b) { b.lowpass(f); });
        hp1.design([&](Biquad& b) { b.highpass(f); }); hp2.design([&](Biquad& b) { b.highpass(f); });
    }
    const float ca = msCoef(1.f), cr = msCoef(40.f), cl = msCoef(60.f);
    const float ratioThr = dbToGain(-6.f - 18.f * amt), maxCut = dbToGain(-4.f - 14.f * amt);
    for (int i = 0; i < n; i++) {
        float ll = l[i], lr = r[i], hl = l[i], hr = r[i];
        lp1.process(ll, lr); lp2.process(ll, lr); hp1.process(hl, hr); hp2.process(hl, hr);   // LR4 split
        const float h = std::max(std::fabs(hl), std::fabs(hr)), a = std::max(std::fabs(ll), std::fabs(lr));
        envH = h > envH ? h + (envH - h) * ca : h + (envH - h) * cr;
        envA = a + (envA - a) * cl;
        // sibilance: high band strong relative to the voice's running level
        const float lim = ratioThr * (envA + 0.02f);
        const float want = envH > lim ? std::max(lim / envH, maxCut) : 1.f;
        gr = want < gr ? want + (gr - want) * ca : want + (gr - want) * cr;
        l[i] = ll + hl * gr; r[i] = lr + hr * gr;
    }
}

void Compressor::process(float* l, float* r, int n, float thr, float ratio, float attMs, float relMs, float makeup, float knee) {
    const float ca = msCoef(attMs), cr = msCoef(relMs), sl = 1.f - 1.f / std::max(ratio, 1.f);
    float mx = 0;
    for (int i = 0; i < n; i++) {
        const float x = 20.f * std::log10(std::max(std::max(std::fabs(l[i]), std::fabs(r[i])), 1e-6f)) - thr;
        const float g = x <= -knee / 2 ? 0.f : (x >= knee / 2 ? sl * x : sl * (x + knee / 2) * (x + knee / 2) / (2 * knee));
        env = g > env ? g + (env - g) * ca : g + (env - g) * cr;
        const float k = dbToGain(makeup - env);
        l[i] *= k; r[i] *= k;
        mx = std::max(mx, env);
    }
    meter.store(mx, std::memory_order_relaxed);
}

void Limiter::reset() {
    b[0].reset(); b[1].reset(); for (auto& v : box) v = 1; sum = LA; i = 0; rel = 1; qh = qn = 0; t = 0;
}
void Limiter::process(float* l, float* r, int n, float ceil) {
    const float cr = msCoef(80.f);
    float mn = 1;
    for (int s = 0; s < n; s++) {
        const float p = std::max(std::fabs(l[s]), std::fabs(r[s]));
        const float need = p > ceil ? ceil / p : 1.f;
        while (qn > 0 && q[(qh + qn - 1) % (LA + 1)].v >= need) qn--;
        q[(qh + qn) % (LA + 1)] = {need, t}; qn++;
        while (q[qh].t <= t - LA) { qh = (qh + 1) % (LA + 1); qn--; }
        t++;
        const float m = q[qh].v;
        rel = m < rel ? m : std::min(m, m + (rel - m) * cr);   // instant attack, smooth release...
        sum += rel - box[i]; box[i] = rel; i = (i + 1) % LA;   // ...then a moving average rounds the attack
        const float g = std::min(float(sum / LA), 1.f);
        b[0].push(l[s]); b[1].push(r[s]);
        l[s] = clampf(b[0].at(LA) * g, -ceil, ceil); r[s] = clampf(b[1].at(LA) * g, -ceil, ceil);
        mn = std::min(mn, g);
    }
    meter.store(-gainToDb(mn), std::memory_order_relaxed);
}

LoudnessMeter::LoudnessMeter() {
    for (int c = 0; c < 2; c++) {
        k1[c].set(1.53512485958697, -2.69169618940638, 1.19839281085285, 1, -1.69065929318241, 0.73248077421585);
        k2[c].set(1, -2, 1, 1, -1.99004745483398, 0.99007225036621);
    }
}
void LoudnessMeter::process(const float* l, const float* r, int n) {
    for (int i = 0; i < n; i++) {
        peak = std::max(peak, std::max(std::fabs(l[i]), std::fabs(r[i])));
        const float a = k2[0].process(k1[0].process(l[i])), b = k2[1].process(k1[1].process(r[i]));
        acc += double(a) * a + double(b) * b;
        if (++cnt == kSR / 10) {
            q.push_back(acc / cnt); acc = 0; cnt = 0;
            const size_t k = q.size();
            if (k >= 4) blocks.push_back((q[k - 1] + q[k - 2] + q[k - 3] + q[k - 4]) / 4);
        }
    }
}
float LoudnessMeter::integrated() const {
    auto lk = [](double p) { return -0.691 + 10 * std::log10(std::max(p, 1e-12)); };
    double s = 0; int c = 0;
    for (double b : blocks) if (lk(b) > -70) { s += b; c++; }
    if (!c) return -70.f;
    const double gate = lk(s / c) - 10;
    s = 0; c = 0;
    for (double b : blocks) if (lk(b) > -70 && lk(b) > gate) { s += b; c++; }
    return c ? float(lk(s / c)) : -70.f;
}

// ---------------------------------------------------------------- tone
void Equalizer::process(float* l, float* r, int n, const float* p) {
    if (cur[0] != p[0]) { cur[0] = p[0]; hp.design([&](Biquad& q) { q.highpass(p[0]); }); }
    if (cur[1] != p[1]) { cur[1] = p[1]; b[0].design([&](Biquad& q) { q.lowShelf(140, p[1]); }); }
    static const float f[3] = {350, 1200, 3500};
    for (int k = 0; k < 3; k++)
        if (cur[2 + k] != p[2 + k]) { cur[2 + k] = p[2 + k]; b[1 + k].design([&](Biquad& q) { q.peak(f[k], 0.9f, p[2 + k]); }); }
    if (cur[5] != p[5]) { cur[5] = p[5]; b[4].design([&](Biquad& q) { q.highShelf(9000, p[5]); }); }
    for (int i = 0; i < n; i++) { hp.process(l[i], r[i]); for (auto& q : b) q.process(l[i], r[i]); }
}

void Enhancer::process(float* l, float* r, int n, float amt) {
    if (cur != amt) {
        if (cur < 0) { hp.design([](Biquad& q) { q.highpass(3000); }); lp.design([](Biquad& q) { q.lowpass(14000); }); }
        cur = amt; air.design([&](Biquad& q) { q.highShelf(7000, 4.f * amt); });
    }
    for (int i = 0; i < n; i++) {
        float a = l[i], b = r[i];
        hp.process(a, b);
        a = std::tanh(6.f * a) - 0.15f * std::tanh(6.f * a) * std::tanh(6.f * a);
        b = std::tanh(6.f * b) - 0.15f * std::tanh(6.f * b) * std::tanh(6.f * b);
        lp.process(a, b);
        l[i] += a * amt * 0.12f; r[i] += b * amt * 0.12f;
        air.process(l[i], r[i]);
    }
}

Distortion::Distortion() {
    for (int c = 0; c < 2; c++) for (auto* f : {&up[c][0], &dn[c][0]}) { f[0].lowpass(19000 / 4.f, 0.54f); f[1].lowpass(19000 / 4.f, 1.31f); }
}
void Distortion::reset() { for (int c = 0; c < 2; c++) { for (int k = 0; k < 2; k++) { up[c][k].reset(); dn[c][k].reset(); } dcx[c] = dcy[c] = 0; } tone.reset(); }
void Distortion::process(float* l, float* r, int n, float driveDb, float toneHz, float mix) {
    if (curTone != toneHz) { curTone = toneHz; tone.design([&](Biquad& q) { q.lowpass(toneHz); }); }
    const float g = dbToGain(driveDb), comp = 0.9f / std::pow(g, 0.55f), bias = 0.15f, tb = std::tanh(bias);
    for (int i = 0; i < n; i++) {
        float w[2] = {l[i], r[i]};
        for (int c = 0; c < 2; c++) {
            float y = 0;
            for (int o = 0; o < 4; o++) {
                float u = up[c][1].process(up[c][0].process(o == 0 ? w[c] * 4.f : 0.f));
                u = std::tanh(u * g + bias) - tb;
                y = dn[c][1].process(dn[c][0].process(u));
            }
            dcy[c] = y - dcx[c] + 0.9985f * dcy[c]; dcx[c] = y;
            w[c] = dcy[c] * comp;
        }
        tone.process(w[0], w[1]);
        l[i] += (w[0] - l[i]) * mix; r[i] += (w[1] - r[i]) * mix;
    }
}

// ---------------------------------------------------------------- modulation / time
void Doubler::process(float* l, float* r, int n, float cents, float spread, float mix) {
    float a[kBlock], b[kBlock];
    for (int i = 0; i < n; i++) a[i] = b[i] = 0.5f * (l[i] + r[i]);
    ph += 0.37f * n / kSR; if (ph > 1) ph -= 1;
    const float wob = 1.f + 0.25f * std::sin(2 * kPi * ph);     // slow drift like a real second take
    s[0].process(a, nullptr, n, std::pow(2.f, cents * wob / 1200.f));
    s[1].process(b, nullptr, n, std::pow(2.f, -cents * wob / 1200.f));
    const float near = 0.5f * (1 + spread), far = 0.5f * (1 - spread);
    for (int i = 0; i < n; i++) {
        d[1].push(b[i]); const float v2 = d[1].at(432);          // second double 9 ms later
        l[i] += mix * 1.2f * (a[i] * near + v2 * far);
        r[i] += mix * 1.2f * (a[i] * far + v2 * near);
    }
}

void Chorus::process(float* l, float* r, int n, float rate, float depth, float mix) {
    const float inc = rate / kSR, dep = 2.f + depth * 260.f;
    for (int i = 0; i < n; i++) {
        b[0].push(l[i]); b[1].push(r[i]);
        ph += inc; if (ph >= 1) ph -= 1;
        float wl = 0, wr = 0;
        for (int v = 0; v < 3; v++) {
            const float a = 2 * kPi * (ph + v / 3.f);
            wl += b[0].cubic(600.f + 150.f * v + dep * std::sin(a));
            wr += b[1].cubic(600.f + 150.f * v + dep * std::sin(a + kPi * 0.5f));
        }
        l[i] = l[i] * (1 - 0.5f * mix) + wl * mix * 0.5f; r[i] = r[i] * (1 - 0.5f * mix) + wr * mix * 0.5f;
    }
}

void Flanger::process(float* l, float* r, int n, float rate, float depth, float feedback, float mix) {
    const float inc = rate / kSR;
    for (int i = 0; i < n; i++) {
        ph += inc; if (ph >= 1) ph -= 1;
        float* io[2] = {&l[i], &r[i]};
        for (int c = 0; c < 2; c++) {
            b[c].push(*io[c] + fb[c] * feedback);
            const float d = 24.f + depth * 220.f * (1.f - std::cos(2 * kPi * (ph + 0.25f * c)));
            const float w = b[c].cubic(d);
            fb[c] = w;
            *io[c] = (*io[c] + mix * w) / (1.f + 0.4f * mix);
        }
    }
}

void SyncDelay::process(float* l, float* r, int n, float samples, float fb, bool ping, float mix) {
    samples = clampf(samples, 64, 131000);
    if (t <= 0 || std::fabs(t - samples) > 4800) t = samples;
    for (int i = 0; i < n; i++) {
        t += (samples - t) * 0.0005f;
        const float a = b[0].lerp(t), c = b[1].lerp(t);
        if (ping) { b[0].push(0.5f * (l[i] + r[i]) + c * fb); b[1].push(a * (fb > 0 ? std::max(fb, 0.3f) : 0.f)); }
        else { b[0].push(l[i] + a * fb); b[1].push(r[i] + c * fb); }
        l[i] += a * mix; r[i] += c * mix;
    }
}

void TapeEcho::process(float* l, float* r, int n, float ms, float fb, float tone, float mix) {
    const float tgt = ms * 0.001f * kSR; if (t <= 0) t = tgt;
    const float cl = 1.f - std::exp(-2 * kPi * tone / kSR), ch = 1.f - std::exp(-2 * kPi * 120.f / kSR);
    for (int i = 0; i < n; i++) {
        t += (tgt - t) * 0.0002f;
        ph += 0.6f / kSR; if (ph >= 1) ph -= 1;
        const float wow = 14.f * std::sin(2 * kPi * ph);
        float* io[2] = {&l[i], &r[i]};
        for (int c = 0; c < 2; c++) {
            const float w = b[c].cubic(std::max(4.f, t + (c ? -wow : wow)));
            lp[c] += cl * (w - lp[c]); hp[c] += ch * (lp[c] - hp[c]);
            const float y = lp[c] - hp[c];
            b[c].push(std::tanh(*io[c] + y * fb));
            *io[c] += y * mix;
        }
    }
}

void Reverb::reset() { for (auto& x : line) x.reset(); for (auto& x : ap) x.reset(); pre.reset(); for (auto& x : lp) x = 0; dc = 0; }
void Reverb::process(float* l, float* r, int n, float size, float damp, float preMs, float mix) {
    static const int base[8] = {1423, 1637, 1871, 2053, 2309, 2617, 2903, 3251};
    static const int apl[4] = {229, 173, 613, 443};
    const float sc = 0.6f + 1.0f * size, rt = 0.35f + 4.5f * size * size;
    float len[8], g[8];
    for (int k = 0; k < 8; k++) { len[k] = base[k] * sc; g[k] = std::pow(10.f, -3.f * len[k] / (rt * kSR)); }
    const float cd = 1.f - std::exp(-2 * kPi * (13000.f - 11000.f * damp) / kSR), pd = 1 + preMs * 0.001f * kSR;
    for (int i = 0; i < n; i++) {
        float in = 0.5f * (l[i] + r[i]);
        dc += 0.02f * (in - dc); in -= dc;                       // keep lows out of the tail
        pre.push(in);
        float x = pre.lerp(pd);
        for (int k = 0; k < 4; k++) { const float z = ap[k].at(apl[k]), v = x - 0.68f * z; ap[k].push(v); x = z + 0.68f * v; }
        ph += 0.5f / kSR; if (ph >= 1) ph -= 1;
        const float m = 8.f * std::sin(2 * kPi * ph);
        float d[8], s = 0;
        for (int k = 0; k < 8; k++) {
            const float v = line[k].lerp(len[k] + (k & 1 ? m : -m) + 10.f);
            lp[k] += cd * (v - lp[k]); d[k] = lp[k] * g[k]; s += d[k];
        }
        s *= 0.25f;                                              // Householder feedback matrix
        for (int k = 0; k < 8; k++) line[k].push(x * 0.35f + d[k] - s);
        l[i] += mix * (d[0] - d[2] + d[4] - d[6]) * 1.6f;
        r[i] += mix * (d[1] - d[3] + d[5] - d[7]) * 1.6f;
    }
}

// ---------------------------------------------------------------- chains
float TrackChain::divisionBeats(int i) {
    static const float b[7] = {0.25f, 1.f / 3.f, 0.5f, 0.75f, 1.f, 1.5f, 2.f};
    return b[std::min(std::max(i, 0), 6)];
}
// Runs on the audio thread when playback starts: effects clear their (large) buffers when they
// are next used, so tracks only pay for what is switched on.
void TrackChain::reset() { active = 0; psDry[0].reset(); psDry[1].reset(); gl = gr = -1; }
int TrackChain::latency(const float* p) {
    int l = 0;
    if (p[NR_ON] > 0.5f) l += NoiseReducer::LATENCY;
    if (p[AT_ON] > 0.5f) l += AutoTune::LATENCY;
    if (p[PS_ON] > 0.5f) l += SpliceShifter::LATENCY;
    if (p[HM_ON] > 0.5f) l += Harmony::LATENCY;
    return l;
}
void TrackChain::process(float* l, float* r, int n, const float* p, float bpm, bool stereo) {
    auto on = [&](int id, auto& fx) {
        const bool o = p[id] > 0.5f; const uint32_t bit = 1u << (id == NR_ON ? 0 : id == AT_ON ? 1 : id == PS_ON ? 2 : id == DS_ON ? 3 : id == EQ_ON ? 4
            : id == CP_ON ? 5 : id == EN_ON ? 6 : id == DT_ON ? 7 : id == DB_ON ? 8 : id == HM_ON ? 9 : id == CH_ON ? 10 : id == FL_ON ? 11 : id == DL_ON ? 12 : id == EC_ON ? 13 : 14);
        if (o && !(active & bit)) { fx.reset(); if (id == NR_ON) nr[1].reset(); active |= bit; }
        if (!o) active &= ~bit;
        return o;
    };
    if (!live && on(NR_ON, nr[0])) {
        nr[0].amount = nr[1].amount = p[NR_AMT];
        nr[0].process(l, n);
        if (stereo) nr[1].process(r, n); else std::memcpy(r, l, n * sizeof(float));
    }
    if (on(AT_ON, at)) {
        if (stereo) for (int i = 0; i < n; i++) l[i] = 0.5f * (l[i] + r[i]);
        at.key = int(p[AT_KEY]); at.scale = int(p[AT_SCALE]); at.speedMs = p[AT_SPEED]; at.amount = p[AT_AMT];
        at.v.formant = std::pow(2.f, p[AT_FORMANT] / 12.f);
        at.process(l, n);
        std::memcpy(r, l, n * sizeof(float));
    }
    if (on(PS_ON, ps)) {
        const float mix = p[PS_MIX];
        float a[kBlock], b[kBlock];
        std::memcpy(a, l, n * sizeof(float)); std::memcpy(b, r, n * sizeof(float));
        ps.process(a, b, n, std::pow(2.f, p[PS_SEMI] / 12.f));
        for (int i = 0; i < n; i++) {
            psDry[0].push(l[i]); psDry[1].push(r[i]);
            l[i] = psDry[0].at(SpliceShifter::LATENCY) * (1 - mix) + a[i] * mix;
            r[i] = psDry[1].at(SpliceShifter::LATENCY) * (1 - mix) + b[i] * mix;
        }
    }
    if (on(DS_ON, ds)) ds.process(l, r, n, p[DS_FREQ], p[DS_AMT]);
    if (on(EQ_ON, eq)) eq.process(l, r, n, p + EQ_HPF);
    if (on(CP_ON, cp)) cp.process(l, r, n, p[CP_THR], p[CP_RATIO], p[CP_ATT], p[CP_REL], p[CP_MAKEUP]);
    else cp.meter.store(0, std::memory_order_relaxed);
    if (on(EN_ON, en)) en.process(l, r, n, p[EN_AMT]);
    if (on(DT_ON, dt)) dt.process(l, r, n, p[DT_DRIVE], p[DT_TONE], p[DT_MIX]);
    if (on(DB_ON, db)) db.process(l, r, n, p[DB_DETUNE], p[DB_SPREAD], p[DB_MIX]);
    if (on(HM_ON, hm)) {
        hm.key = int(p[AT_KEY]); hm.scale = int(p[AT_SCALE]); hm.live = live;
        hm.deg[0] = int(std::lround(p[HM_V1])); hm.deg[1] = int(std::lround(p[HM_V2]));
        hm.process(l, r, n, p[HM_MIX]);
    }
    if (on(CH_ON, ch)) ch.process(l, r, n, p[CH_RATE], p[CH_DEPTH], p[CH_MIX]);
    if (on(FL_ON, fl)) fl.process(l, r, n, p[FL_RATE], p[FL_DEPTH], p[FL_FB], p[FL_MIX]);
    if (on(DL_ON, dl)) dl.process(l, r, n, divisionBeats(int(p[DL_DIV])) * 60.f / bpm * kSR, p[DL_FB], p[DL_PING] > 0.5f, p[DL_MIX]);
    if (on(EC_ON, ec)) ec.process(l, r, n, p[EC_TIME], p[EC_FB], p[EC_TONE], p[EC_MIX]);
    if (on(RV_ON, rv)) rv.process(l, r, n, p[RV_SIZE], p[RV_DAMP], p[RV_PRE], p[RV_MIX]);
    const float v = p[VOL] <= -59.5f ? 0.f : dbToGain(p[VOL]);
    // balance law for stereo material, constant power (0 dB centre) for mono
    const float th = (p[PAN] + 1) * kPi / 4, tl = v * std::min(1.f, std::cos(th) * 1.41421f), tr = v * std::min(1.f, std::sin(th) * 1.41421f);
    if (gl < 0) { gl = tl; gr = tr; }
    const float sl = (tl - gl) / n, sr = (tr - gr) / n;
    for (int i = 0; i < n; i++) { gl += sl; gr += sr; l[i] *= gl; r[i] *= gr; }
    gl = tl; gr = tr;
}

void MasterChain::reset() { bass.reset(); low.reset(); mid.reset(); high.reset(); sub.reset(); cp.reset(); lim.reset(); vol = drv = -1; }
void MasterChain::process(float* l, float* r, int n, const float* p) {
    if (cur[0] != p[M_BASS]) { cur[0] = p[M_BASS]; bass.design([&](Biquad& q) { q.lowShelf(90, 8.f * p[M_BASS]); }); sub.design([](Biquad& q) { q.lowpass(120); }); }
    if (cur[1] != p[M_LOW]) { cur[1] = p[M_LOW]; low.design([&](Biquad& q) { q.lowShelf(200, p[M_LOW]); }); }
    if (cur[2] != p[M_MID]) { cur[2] = p[M_MID]; mid.design([&](Biquad& q) { q.peak(1500, 0.6f, p[M_MID]); }); }
    if (cur[3] != p[M_HIGH]) { cur[3] = p[M_HIGH]; high.design([&](Biquad& q) { q.highShelf(6000, p[M_HIGH]); }); }
    const float w = p[M_WIDTH], ba = p[M_BASS];
    for (int i = 0; i < n; i++) {
        if (ba > 0) {
            bass.process(l[i], r[i]);
            // add harmonics of the sub so the bass is audible on phone speakers
            float a = l[i], b = r[i]; sub.process(a, b);
            const float s = 0.5f * (a + b), h = std::tanh(3.f * s); const float e = (h - 3.f * s / (1 + std::fabs(3.f * s))) * ba * 0.4f;
            l[i] += e; r[i] += e;
        }
        low.process(l[i], r[i]); mid.process(l[i], r[i]); high.process(l[i], r[i]);
        const float m = 0.5f * (l[i] + r[i]), sd = 0.5f * (l[i] - r[i]) * w;
        l[i] = m + sd; r[i] = m - sd;
    }
    if (p[M_COMP_ON] > 0.5f) cp.process(l, r, n, p[M_COMP_THR], p[M_COMP_RATIO], 20, 160, 0, 8);
    else cp.meter.store(0, std::memory_order_relaxed);
    const float d = dbToGain(p[M_DRIVE]); if (drv < 0) drv = d;
    for (int i = 0; i < n; i++) { const float g = drv + (d - drv) * i / n; l[i] *= g; r[i] *= g; }
    drv = d;
    // always run the limiter so latency stays constant; "off" only keeps it from exceeding full scale
    lim.process(l, r, n, p[M_LIM_ON] > 0.5f ? dbToGain(p[M_CEIL]) : 1.f);
    const float v = p[M_VOL] * p[M_VOL]; if (vol < 0) vol = v;
    for (int i = 0; i < n; i++) { const float g = vol + (v - vol) * i / n; l[i] *= g; r[i] *= g; }
    vol = v;
}
}  // namespace sifox
