#include "tools.h"
#include <lame.h>

namespace sifox {
static inline float mono(const AudioFile& f, int64_t i) { return f.channels > 1 ? 0.5f * (f.get(i, 0) + f.get(i, 1)) : f.get(i, 0); }

std::vector<float> computePeaks(const AudioFile& f, int spp) {
    std::vector<float> o; o.reserve(size_t(f.frames / spp + 1));
    for (int64_t i = 0; i < f.frames; i += spp) {
        float m = 0; const int64_t e = std::min(f.frames, i + spp);
        for (int64_t k = i; k < e; k++) m = std::max(m, std::fabs(f.get(k, 0)));
        o.push_back(m);
    }
    return o;
}

VocalStats analyseVocal(const AudioFile& f, int64_t off, int64_t len) {
    VocalStats s{-90, -90, -90, -40, -10, -40, -40, 0, 0};
    const int F = 2400; const int64_t nf = len / F;
    if (nf < 4) return s;
    std::vector<float> e; float pk = 0;
    for (int64_t k = 0; k < nf; k++) { double a = 0; for (int i = 0; i < F; i++) { const float x = mono(f, off + k * F + i); a += x * x; pk = std::max(pk, std::fabs(x)); } e.push_back(float(a / F)); }
    std::vector<float> so = e; std::sort(so.begin(), so.end());
    auto db = [](double p) { return float(10 * std::log10(std::max(p, 1e-12))); };
    s.noiseDb = db(so[so.size() / 10]); s.voiceDb = db(so[so.size() * 85 / 100]); s.peakDb = db(double(pk) * pk);
    const float gate = so[so.size() * 85 / 100] * 0.03f;
    Biquad rum, mudH, mudL, sibH, sibL, air; rum.lowpass(80); mudH.highpass(200); mudL.lowpass(450); sibH.highpass(5000); sibL.lowpass(10000); air.highpass(10000);
    double pr = 0, pm = 0, pa = 0, pt = 0, sibMax = 0; std::vector<double> sib;
    PitchAnalysis an; std::vector<float> f0; int hops = 0;
    for (int64_t k = 0; k < nf; k++) {
        double r = 0, m = 0, h = 0, a = 0; 
        for (int i = 0; i < F; i++) {
            const float x = mono(f, off + k * F + i); float y;
            y = rum.process(x); r += y * y; y = mudL.process(mudH.process(x)); m += y * y; y = sibL.process(sibH.process(x)); h += y * y; y = air.process(x); a += y * y;
            if (an.push(x) && e[size_t(k)] > gate) { hops++; const auto& q = an.hop(an.hopIndex()); if (q.voiced) f0.push_back(q.f0); }
        }
        if (e[size_t(k)] > gate) { pr += r; pm += m; pa += a; pt += double(e[size_t(k)]) * F; sib.push_back(h / F); }
    }
    if (pt > 0) {
        std::sort(sib.begin(), sib.end()); sibMax = sib[sib.size() * 95 / 100];
        s.rumbleDb = db(pr / pt); s.mudDb = db(pm / pt); s.airDb = db(pa / pt);
        s.sibilanceDb = db(sibMax) - s.voiceDb;
    }
    if (!f0.empty()) { std::nth_element(f0.begin(), f0.begin() + f0.size() / 2, f0.end()); s.medianHz = f0[f0.size() / 2]; s.voiced = hops ? float(f0.size()) / hops : 0; }
    return s;
}

PitchReport analysePitch(const AudioFile& f, int64_t off, int64_t len) {
    PitchReport r; PitchAnalysis an;
    const int H = PitchAnalysis::HOP;
    r.contour.assign(size_t(len / H + 1), 0.f);
    const int64_t total = len + PitchAnalysis::CENTER + 2 * H;
    for (int64_t i = 0; i < total; i++)
        if (an.push(i < len ? mono(f, off + i) : 0.f)) {
            const int64_t t = (an.w - PitchAnalysis::CENTER) / H;      // time this estimate describes
            if (t >= 0 && t < int64_t(r.contour.size())) { const auto& h = an.hop(an.hopIndex()); r.contour[size_t(t)] = h.voiced ? hzToMidi(h.f0) : 0.f; }
        }
    // median of 5 removes octave glitches and one-frame dropouts
    std::vector<float> c = r.contour;
    for (size_t i = 2; i + 2 < c.size(); i++) { float w[5]; for (int k = 0; k < 5; k++) w[k] = r.contour[i + k - 2]; std::nth_element(w, w + 2, w + 5); c[i] = w[2]; }
    r.contour = c;
    size_t i = 0;
    while (i < c.size()) {
        if (c[i] <= 0) { i++; continue; }
        size_t j = i + 1, away = 0; double sum = c[i]; int n = 1;
        while (j < c.size() && c[j] > 0) {
            const float mean = float(sum / n);
            if (std::fabs(c[j] - mean) > 0.65f) { if (++away >= 9) { j -= 8; break; } }
            else { away = 0; sum += c[j]; n++; }
            j++;
        }
        if (j - i >= 11) {   // ~60 ms
            std::vector<float> v(c.begin() + long(i), c.begin() + long(j)); std::nth_element(v.begin(), v.begin() + long(v.size() / 2), v.end());
            r.notes.push_back({int64_t(i) * H, std::min<int64_t>(int64_t(j) * H, len), v[v.size() / 2]});
        }
        i = std::max(j, i + 1);
    }
    return r;
}

bool renderPitchEdit(const AudioFile& f, int64_t off, int64_t len, const std::vector<PitchEdit>& ed, const std::string& out) {
    WavWriter w; if (!w.open(out, 1, 32)) return false;
    PitchAnalysis an; PsolaVoice v; float buf[512]; int bn = 0; float corr = 0;
    const int64_t total = len + PsolaVoice::LATENCY;
    for (int64_t i = 0; i < total; i++) {
        if (an.push(i < len ? mono(f, off + i) : 0.f)) {
            const auto& h = an.hop(an.hopIndex()); const int64_t t = an.w - PitchAnalysis::CENTER; float want = 0;
            if (h.voiced) for (const auto& e : ed) if (t >= e.start - 128 && t < e.end + 128) { 
                const float d = clampf(e.midi - hzToMidi(h.f0), -3.f, 3.f); want = e.shift + e.flatten * d; break; }
            corr += (want - corr) * 0.6f;     // ~10 ms glide between notes
            v.setRatio(an.hopIndex(), std::pow(2.f, corr / 12.f));
        }
        if ((an.w & 63) == 0) v.synth(an);
        const float y = v.pop(an.w - PsolaVoice::LATENCY);
        if (an.w - PsolaVoice::LATENCY >= 0 && w.frames + bn < len) { buf[bn++] = y; if (bn == 512) { w.write(buf, bn); bn = 0; } }
    }
    if (bn) w.write(buf, bn);
    return w.close();
}

bool renderClips(const std::vector<Clip>& clips, int64_t from, int64_t to, const std::string& out) {
    int ch = 1; for (auto& c : clips) if (c.file && c.file->channels > 1) ch = 2;
    WavWriter w; if (!w.open(out, ch, 32)) return false;
    std::vector<float> b(4096 * size_t(ch));
    for (int64_t p = from; p < to; p += 4096) {
        const int n = int(std::min<int64_t>(4096, to - p)); std::fill(b.begin(), b.end(), 0.f);
        for (auto& c : clips) { if (!c.file) continue;
            for (int i = 0; i < n; i++) {
                const int64_t o = p + i - c.start; if (o < 0 || o >= c.len) continue;
                float g = c.gain; if (o < c.fadeIn) g *= float(o) / c.fadeIn; if (c.len - o <= c.fadeOut) g *= float(c.len - o) / c.fadeOut;
                for (int k = 0; k < ch; k++) b[size_t(i * ch + k)] += g * c.file->get(c.offset + o, k);
            } }
        if (!w.write(b.data(), n)) return false;
    }
    return w.close();
}

static std::vector<float> onsetEnvelope(const AudioFile& f, int64_t off, int64_t len, int H) {
    // log-energy flux in three bands
    Biquad lo, mi, hi; lo.lowpass(200); mi.bandpass(1200, 0.5f); hi.highpass(3500);
    std::vector<float> o; float prev[3] = {-9, -9, -9};
    for (int64_t p = 0; p + H <= len; p += H) {
        float e[3] = {0, 0, 0};
        for (int i = 0; i < H; i++) { const float x = mono(f, off + p + i); const float a = lo.process(x), b = mi.process(x), c = hi.process(x); e[0] += a * a; e[1] += b * b; e[2] += c * c; }
        float s = 0; for (int k = 0; k < 3; k++) { const float l = std::log10(e[k] / H + 1e-5f); s += std::max(0.f, l - prev[k]); prev[k] = std::max(l, prev[k] - 0.15f); }
        o.push_back(p == 0 ? 0.f : s);
    }
    return o;
}

float detectBpm(const AudioFile& f, int64_t off, int64_t len) {
    const int H = 240; len = std::min<int64_t>(len, kSR * 90);
    auto e = onsetEnvelope(f, off, len, H); const int n = int(e.size());
    if (n < 800) return 0;
    double m = 0; for (float x : e) m += x; m /= n; for (auto& x : e) x -= float(m);
    const double fr = double(kSR) / H;
    auto ac = [&](double lag) { const int l = int(lag); const double fx = lag - l; double a = 0; for (int i = 0; i + l + 1 < n; i++) a += e[i] * (e[i + l] * (1 - fx) + e[i + l + 1] * fx); return a / std::max(1, n - l); };
    const double z = ac(0) + 1e-12; double best = 0, bb = 0;
    for (double bpm = 60; bpm <= 185; bpm += 0.25) {
        const double T = 60 * fr / bpm; double s = ac(T) + 0.8 * ac(2 * T) + 0.6 * ac(4 * T) + 0.4 * ac(8 * T);
        const double lp = std::log2(bpm / 110.0); s *= std::exp(-0.35 * lp * lp);
        if (s > best) { best = s; bb = bpm; }
    }
    if (best / z < 0.25) return 0;
    double fine = bb, fb = -1e9;                 // long lags pin the tempo down
    for (double bpm = bb - 1; bpm <= bb + 1; bpm += 0.02) { const double T = 60 * fr / bpm; double s = 0; for (int k = 4; k <= 32 && k * T < n * 0.6; k += 4) s += ac(k * T); if (s > fb) { fb = s; fine = bpm; } }
    if (std::fabs(fine - std::round(fine)) < 0.12) fine = std::round(fine);
    return float(fine);
}

int64_t alignToGrid(const AudioFile& f, int64_t off, int64_t len, int64_t start, float bpm) {
    const int H = 96; auto e = onsetEnvelope(f, off, std::min<int64_t>(len, int64_t(kSR) * 240), H);
    // keep only clear attacks
    float mx = 0; for (float x : e) mx = std::max(mx, x); if (mx <= 0) return 0;
    std::vector<std::pair<int64_t, float>> on;
    for (size_t i = 1; i + 1 < e.size(); i++) if (e[i] > 0.25f * mx && e[i] >= e[i - 1] && e[i] > e[i + 1]) on.push_back({int64_t(i) * H, e[i]});
    if (on.empty()) return 0;
    const double step = kSR * 60.0 / bpm / 4; const int half = int(step / 2); double best = -1e18; int bs = 0;
    for (int d = -half; d < half; d += 24) {
        double s = 0;
        for (auto& o : on) {
            const double g = (double(start + o.first + d)) / step, k = std::round(g), err = (g - k) * step / kSR * 1000;  // ms
            const int64_t ki = int64_t(k); const double wt = (ki & 3) == 0 ? 1.4 : (ki & 1) == 0 ? 1.15 : 1.0;
            s += o.second * wt * std::exp(-err * err / (2 * 12.0 * 12.0));
        }
        s *= 1 - 0.1 * std::abs(d) / half;       // prefer the smallest move
        if (s > best) { best = s; bs = d; }
    }
    return bs;
}

bool timeStretch(const AudioFile& f, int64_t off, int64_t len, double speed, const std::string& out) {
    if (speed < 0.25 || speed > 4) return false;
    const int ch = std::min(f.channels, 2), N = 2048, S = N / 2, R = 480;     // WSOLA
    WavWriter w; if (!w.open(out, ch, 32)) return false;
    const int64_t total = int64_t(len / speed);
    auto rd = [&](int64_t i, int c) { return i < 0 || i >= len ? 0.f : f.get(off + i, c); };
    std::vector<float> ov(size_t(S * ch)), o(size_t(S * ch)), t(S / 4), win(N), region(size_t(2 * R + S) + 8);
    for (int i = 0; i < N; i++) win[size_t(i)] = 0.5f - 0.5f * std::cos(2 * kPi * i / N);
    for (int i = 0; i < S; i++) for (int c = 0; c < ch; c++) ov[size_t(i * ch + c)] = rd(i, c) * win[size_t(i + S)];
    int64_t prev = 0;
    for (int64_t k = 1; w.frames < total; k++) {
        const int64_t nat = prev + S, ideal = int64_t(k * S * speed); int64_t best = ideal; float bc = -1e30f;
        for (int j = 0; j < S / 4; j++) t[size_t(j)] = rd(nat + j * 4, 0) + (ch > 1 ? rd(nat + j * 4, 1) : 0.f);
        for (size_t j = 0; j < region.size(); j++) { const int64_t q = ideal - R + int64_t(j); region[j] = rd(q, 0) + (ch > 1 ? rd(q, 1) : 0.f); }
        for (int d = -R; d <= R; d += 2) {
            float c = 0, e = 1e-6f; for (int j = 0; j < S / 4; j++) { const float v = region[size_t(R + d + j * 4)]; c += t[size_t(j)] * v; e += v * v; }
            c /= std::sqrt(e); if (c > bc) { bc = c; best = ideal + d; }
        }
        for (int i = 0; i < S; i++) for (int c = 0; c < ch; c++) { o[size_t(i * ch + c)] = ov[size_t(i * ch + c)] + rd(best + i, c) * win[size_t(i)]; ov[size_t(i * ch + c)] = rd(best + S + i, c) * win[size_t(i + S)]; }
        if (!w.write(o.data(), int(std::min<int64_t>(S, total - w.frames)))) return false;
        prev = best;
    }
    return w.close();
}

bool convertPcm(const std::string& raw, int rate, int ch, bool flt, const std::string& out) {
    if (rate < 4000 || ch < 1) return false;
    FILE* in = std::fopen(raw.c_str(), "rb"); if (!in) return false;
    const int oc = std::min(ch, 2), T = 32;
    WavWriter w; if (!w.open(out, oc, 32)) { std::fclose(in); return false; }
    const double step = double(rate) / kSR, fc = std::min(1.0, 1.0 / step) * 0.97; const int half = int(std::ceil(T / fc));
    // windowed-sinc table, 512 phases
    const int P = 512; std::vector<float> tab(size_t((P + 1) * 2 * half));
    for (int p = 0; p <= P; p++) { double s = 0; float* r = &tab[size_t(p * 2 * half)];
        for (int k = 0; k < 2 * half; k++) { const double x = k - half + 1 - double(p) / P, a = M_PI * x * fc, u = x / half;
            const double win = std::fabs(u) >= 1 ? 0 : 0.42 + 0.5 * std::cos(M_PI * u) + 0.08 * std::cos(2 * M_PI * u); r[k] = float((std::fabs(a) < 1e-9 ? 1 : std::sin(a) / a) * win); s += r[k]; }
        for (int k = 0; k < 2 * half; k++) r[k] = float(r[k] / s); }
    const int bs = flt ? 4 : 2, CH = 8192; std::vector<uint8_t> b(size_t(CH * ch * bs));
    std::vector<std::vector<float>> q(size_t(oc), std::vector<float>(size_t(half), 0.f)); int64_t base = -half, inFrames = 0; double t = 0; bool eof = false; std::vector<float> o;
    while (true) {
        if (!eof) {
            const size_t n = std::fread(b.data(), size_t(ch * bs), CH, in);
            for (size_t i = 0; i < n; i++) for (int c = 0; c < oc; c++) { const uint8_t* p = &b[(i * ch + c) * bs]; float v; if (flt) std::memcpy(&v, p, 4); else { int16_t s; std::memcpy(&s, p, 2); v = s / 32768.f; } q[size_t(c)].push_back(v); }
            inFrames += int64_t(n);
            if (n < size_t(CH)) { eof = true; for (auto& v : q) v.insert(v.end(), size_t(2 * half), 0.f); }
        }
        o.clear(); const int64_t avail = base + int64_t(q[0].size());
        while (int64_t(t) + half + 1 < avail && t < inFrames) {
            const int64_t i = int64_t(t); const double fr = t - i; const int p = int(fr * P); const float pf = float(fr * P - p);
            const float *a = &tab[size_t(p * 2 * half)], *a2 = a + 2 * half;
            for (auto& v : q) { const float* x = &v[size_t(i - half + 1 - base)]; float y = 0; for (int k = 0; k < 2 * half; k++) y += x[k] * (a[k] + (a2[k] - a[k]) * pf); o.push_back(y); }
            t += step;
        }
        if (!o.empty() && !w.write(o.data(), int(o.size()) / oc)) { std::fclose(in); return false; }
        if (eof) break;
        const int64_t drop = int64_t(t) - half - base; if (drop > 0) { for (auto& v : q) v.erase(v.begin(), v.begin() + long(drop)); base += drop; }
    }
    std::fclose(in);
    return w.close() && w.frames > 0;
}

bool exportMix(Engine& e, int64_t from, int64_t to, const std::string& path, Format fmt, int kbps, const std::string& title, const std::string& artist,
               const std::function<bool(float)>& progress, RenderStats* st) {
    if (to <= from) return false;
    int cnt = 0; auto tick = [&](float p) { return (++cnt & 63) || !progress || progress(p); };
    if (fmt != MP3) {
        WavWriter w; if (!w.open(path, 2, fmt == WAV16 ? 16 : fmt == WAV24 ? 24 : 32)) return false;
        const bool ok = e.render(from, to, [&](const float* x, int n, float p) { return w.write(x, n) && tick(p); }, st);
        return w.close() && ok;
    }
    FILE* f = std::fopen(path.c_str(), "wb+"); if (!f) return false;
    lame_t g = lame_init();
    lame_set_in_samplerate(g, kSR); lame_set_num_channels(g, 2); lame_set_out_samplerate(g, kSR); lame_set_mode(g, JOINT_STEREO);
    lame_set_brate(g, kbps); lame_set_quality(g, 3); lame_set_bWriteVbrTag(g, 1);
    id3tag_init(g); id3tag_v2_only(g);
    auto utf16 = [](const std::string& s) { std::vector<unsigned short> o{0xFEFF}; for (size_t i = 0; i < s.size();) { const unsigned char c = (unsigned char)s[i]; uint32_t cp; int n;
        if (c < 0x80) { cp = c; n = 1; } else if (c < 0xE0) { cp = c & 31; n = 2; } else if (c < 0xF0) { cp = c & 15; n = 3; } else { cp = c & 7; n = 4; }
        for (int k = 1; k < n && i + k < s.size(); k++) cp = cp << 6 | (s[i + k] & 63); i += size_t(n);
        if (cp >= 0x10000) { cp -= 0x10000; o.push_back((unsigned short)(0xD800 + (cp >> 10))); o.push_back((unsigned short)(0xDC00 + (cp & 1023))); } else o.push_back((unsigned short)cp); } o.push_back(0); return o; };
    const auto ti = utf16(title), ar = utf16(artist);
    id3tag_set_textinfo_utf16(g, "TIT2", ti.data()); id3tag_set_textinfo_utf16(g, "TPE1", ar.data());
    bool ok = lame_init_params(g) >= 0; std::vector<uint8_t> mp3(16384);
    if (ok) ok = e.render(from, to, [&](const float* x, int n, float p) {
        const int k = lame_encode_buffer_interleaved_ieee_float(g, x, n, mp3.data(), int(mp3.size()));
        return k >= 0 && std::fwrite(mp3.data(), 1, size_t(k), f) == size_t(k) && tick(p); }, st);
    if (ok) { const int k = lame_encode_flush(g, mp3.data(), int(mp3.size())); ok = k >= 0 && std::fwrite(mp3.data(), 1, size_t(k), f) == size_t(k); if (ok) lame_mp3_tags_fid(g, f); }
    lame_close(g);
    if (std::fclose(f) != 0) ok = false;
    return ok;
}
}  // namespace sifox
