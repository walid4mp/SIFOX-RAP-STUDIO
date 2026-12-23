// Measures what every processor actually does to the signal.
#include <unistd.h>
#include <chrono>
#include <cstdio>
#include "tools.h"
using namespace sifox;

static int fails = 0, checks = 0;
#define CHECK(c, ...) do { checks++; const bool ok_ = (c); if (!ok_) fails++; std::printf("  %s  ", ok_ ? "ok  " : "FAIL"); std::printf(__VA_ARGS__); std::printf("\n"); } while (0)
using V = std::vector<float>;
static std::string dir;

static V voice(float sec, std::function<float(float)> midi, float amp = 0.3f) {  // glottal-like source with formants
    V o(size_t(sec * kSR)); double ph = 0; Biquad f1, f2, f3; f1.bandpass(650, 5); f2.bandpass(1200, 7); f3.bandpass(2600, 8);
    for (size_t i = 0; i < o.size(); i++) { const float f = midiToHz(midi(float(i) / kSR)); ph += f / kSR; if (ph >= 1) ph -= 1;
        const float s = float(std::pow(1 - ph, 3)) - 0.25f; o[i] = amp * (0.4f * s + 2.f * f1.process(s) + 1.2f * f2.process(s) + 0.7f * f3.process(s)); }
    return o;
}
static float rmsOf(const V& x, size_t a, size_t b) { double s = 0; for (size_t i = a; i < b && i < x.size(); i++) s += x[i] * x[i]; return float(std::sqrt(s / (b - a))); }
static float toneDb(const V& x, float f, size_t a, size_t b) { double c = 0, s = 0; for (size_t i = a; i < b; i++) { const double w = 0.5 - 0.5 * std::cos(2 * M_PI * (i - a) / (b - a)); c += w * x[i] * std::cos(2 * M_PI * f * i / kSR); s += w * x[i] * std::sin(2 * M_PI * f * i / kSR); } return 10 * std::log10((c * c + s * s) * 16 / double(b - a) / double(b - a) + 1e-20); }
static V pitchTrack(const V& x) { PitchAnalysis a; V m; for (float s : x) if (a.push(s)) { auto& h = a.hop(a.hopIndex()); m.push_back(h.voiced ? hzToMidi(h.f0) : 0); } return m; }
static float medianMidi(const V& x, float t0, float t1) { V m = pitchTrack(x), v; for (size_t i = size_t(t0 * kSR / 256); i < size_t(t1 * kSR / 256) && i < m.size(); i++) if (m[i] > 0) v.push_back(m[i]); if (v.empty()) return 0; std::sort(v.begin(), v.end()); return v[v.size() / 2]; }
static std::shared_ptr<AudioFile> file(const V& x, const char* n, int ch = 1) { const std::string p = dir + "/" + n; WavWriter w; w.open(p, ch, 32); w.write(x.data(), int(x.size()) / ch); w.close(); return AudioFile::open(p); }
struct P { float v[TP_COUNT]; P() { for (int i = 0; i < TP_COUNT; i++) v[i] = kTrackParams[i].def; } };
static void run(TrackChain& c, const P& p, V& l, V& r, float bpm = 120, bool st = false) { for (size_t i = 0; i < l.size(); i += kBlock) c.process(&l[i], &r[i], int(std::min<size_t>(kBlock, l.size() - i)), p.v, bpm, st); }
static bool finite(const V& x) { for (float s : x) if (!std::isfinite(s) || std::fabs(s) > 20) return false; return true; }

static void testPitch() {
    std::puts("pitch detection / Auto-Tune");
    for (float m : {42.f, 50.3f, 57.f, 69.4f, 76.f}) { V x = voice(1, [&](float) { return m; }); const float d = medianMidi(x, .3f, .9f); CHECK(std::fabs(d - m) < 0.05f, "YIN %.2f -> %.3f (midi)", m, d); }
    // 45 cents flat singer, hard tune to A minor
    V x = voice(2, [](float t) { return t < 1 ? 56.6f : 60.35f; }); AutoTune at; at.key = 9; at.scale = 1; at.speedMs = 0;
    V y = x; for (size_t i = 0; i < y.size(); i += 256) at.process(&y[i], int(std::min<size_t>(256, y.size() - i)));
    float a = medianMidi(y, .3f, .9f), b = medianMidi(y, 1.3f, 1.9f);
    CHECK(std::fabs(a - 57) < 0.06f && std::fabs(b - 60) < 0.06f, "hard tune 56.60->%.2f, 60.35->%.2f (want 57, 60)", a, b);
    CHECK(std::fabs(gainToDb(rmsOf(y, 30000, 45000) / rmsOf(x, 30000, 45000))) < 1.5f, "level change %.2f dB", gainToDb(rmsOf(y, 30000, 45000) / rmsOf(x, 30000, 45000)));
    // vibrato is flattened by fast speed and kept by slow speed
    auto spread = [](const V& z) { V m = pitchTrack(z); float lo = 1e9, hi = 0; for (size_t i = 100; i < m.size() - 20; i++) if (m[i] > 0) { lo = std::min(lo, m[i]); hi = std::max(hi, m[i]); } return hi - lo; };
    V vb = voice(2, [](float t) { return 57 + 0.4f * std::sin(2 * kPi * 5.5f * t); }); float sp[2];
    for (int k = 0; k < 2; k++) { AutoTune q; q.key = 9; q.scale = 1; q.speedMs = k ? 300.f : 0.f; V z = vb; for (size_t i = 0; i < z.size(); i += 256) q.process(&z[i], int(std::min<size_t>(256, z.size() - i))); sp[k] = spread(z); }
    CHECK(sp[0] < 0.25f && sp[1] > 0.6f, "vibrato range: in %.2f, speed 0 ms %.2f, speed 300 ms %.2f st", spread(vb), sp[0], sp[1]);
    CHECK(std::fabs(snapToScale(61.4f, 0, 11, -1) - 61.5f) < 0.01f, "bayati has its quarter tone (%.2f)", snapToScale(61.4f, 0, 11, -1));
    CHECK(std::fabs(shiftDegrees(57, 9, 1, 2) - 60) < .01f && std::fabs(shiftDegrees(57, 9, 1, -1) - 55) < .01f, "scale degrees");
    // unvoiced material passes through unchanged
    Rng g; V n(48000), o; for (auto& s : n) s = 0.1f * g.next(); o = n; AutoTune q; for (size_t i = 0; i < o.size(); i += 256) q.process(&o[i], int(std::min<size_t>(256, o.size() - i)));
    double e = 0, s0 = 0; for (size_t i = 8000; i < 47000; i++) { const float d = o[i] - n[i - AutoTune::LATENCY]; e += d * d; s0 += n[i] * n[i]; } CHECK(e / s0 < 0.02, "noise passes through, latency exact (err %.4f)", e / s0);
}

static void testChainLatency() {
    std::puts("latency reported == latency measured");
    V x = voice(1.5f, [](float t) { return 57 + 0.0f * t; }); for (size_t i = 0; i < x.size(); i++) x[i] *= (i / 9000) % 2 ? 1.f : 0.05f;
    struct C { const char* n; int id; }; for (C c : {C{"noise reduction", NR_ON}, C{"auto-tune", AT_ON}, C{"harmony", HM_ON}}) {
        P p; p.v[c.id] = 1; p.v[NR_AMT] = 0; p.v[AT_AMT] = 0; p.v[HM_MIX] = 0; TrackChain ch; V l = x, r = x; run(ch, p, l, r); const int L = TrackChain::latency(p.v);
        double e = 0, s = 0; for (size_t i = 12000; i < x.size(); i++) { const float d = l[i] - x[i - L]; e += d * d; s += x[i] * x[i]; } CHECK(e / s < 0.03, "%s: %d samples, residual %.4f", c.n, L, e / s); }
}

static void testFx() {
    std::puts("effects");
    const V v = voice(2, [](float) { return 50.f; }); V l, r;
    {   Rng g; V x(kSR * 4); V clean = voice(4, [](float) { return 50.f; }); for (size_t i = 0; i < x.size(); i++) { const bool on = (i / 24000) % 2; if (!on) clean[i] = 0; x[i] = clean[i] + 0.01f * g.next(); }
        P p; p.v[NR_ON] = 1; p.v[NR_AMT] = 0.8f; TrackChain c; l = x; r = x; run(c, p, l, r); const int L = NoiseReducer::LATENCY;
        const float n0 = gainToDb(rmsOf(x, 100000, 118000)), n1 = gainToDb(rmsOf(l, 100000 + L, 118000 + L)), s0 = gainToDb(rmsOf(x, 124000, 140000)), s1 = gainToDb(rmsOf(l, 124000 + L, 140000 + L));
        CHECK(n0 - n1 > 15 && std::fabs(s0 - s1) < 1.5f, "noise reduction: noise %.1f -> %.1f dB, voice %.1f -> %.1f dB", n0, n1, s0, s1); }
    for (float st : {-12.f, -5.f, 4.f, 7.f, 12.f}) { const V v = voice(2, [](float) { return 57.f; }); P p; p.v[PS_ON] = 1; p.v[PS_SEMI] = st; TrackChain c; l = r = v; run(c, p, l, r); const float m = medianMidi(l, .5f, 1.8f); CHECK(std::fabs(m - 57 - st) < 0.1f, "pitch shift %+.0f st -> %+.2f", st, m - 57); }
    {   V s(kSR * 2); Rng g; Biquad hp; hp.highpass(6500); for (size_t i = 0; i < s.size(); i++) { const bool ess = (i / 12000) % 2; s[i] = ess ? 0.35f * hp.process(g.next()) : v[i] * 0.7f; }
        P p; p.v[DS_ON] = 1; p.v[DS_AMT] = 0.7f; TrackChain c; l = r = s; run(c, p, l, r);
        const float de = gainToDb(rmsOf(l, 64000, 71000) / rmsOf(s, 64000, 71000)), dv = gainToDb(rmsOf(l, 50000, 59000) / rmsOf(s, 50000, 59000)); CHECK(de < -5 && dv > -1.f, "de-esser: sibilant %.1f dB, vowel %.1f dB", de, dv); }
    {   P p; p.v[EQ_ON] = 1; p.v[EQ_HPF] = 100; p.v[EQ_MID] = 9; TrackChain c; V t(kSR); for (size_t i = 0; i < t.size(); i++) t[i] = 0.1f * (std::sin(2 * kPi * 40 * i / kSR) + std::sin(2 * kPi * 1200 * i / kSR)); l = r = t; run(c, p, l, r);
        const float a = toneDb(l, 40, 20000, 44000) - toneDb(t, 40, 20000, 44000), b = toneDb(l, 1200, 20000, 44000) - toneDb(t, 1200, 20000, 44000); CHECK(a < -12 && std::fabs(b - 9) < 0.7f, "equalizer: 40 Hz %.1f dB (HPF 100), 1.2 kHz %+.1f dB (want +9)", a, b); }
    {   auto lvl = [](float in) { P p; p.v[CP_ON] = 1; p.v[CP_THR] = -20; p.v[CP_RATIO] = 4; p.v[CP_MAKEUP] = 0; TrackChain c; V t(kSR); for (size_t i = 0; i < t.size(); i++) t[i] = in * std::sin(2 * kPi * 500 * i / kSR); V u = t; run(c, p, t, u); return gainToDb(rmsOf(t, 30000, 46000)); };
        const float d = lvl(1.f) - lvl(dbToGain(-12)); CHECK(d > 2 && d < 4.2f, "compressor 4:1: 12 dB in -> %.1f dB out", d); }
    {   V t(kSR); for (size_t i = 0; i < t.size(); i++) t[i] = 0.4f * std::sin(2 * kPi * 440 * i / kSR);
        P p; p.v[DT_ON] = 1; p.v[DT_MIX] = 1; p.v[DT_DRIVE] = 24; p.v[DT_TONE] = 16000; TrackChain c; l = r = t; run(c, p, l, r); CHECK(toneDb(l, 1320, 20000, 44000) > -30 && toneDb(t, 1320, 20000, 44000) < -80, "distortion: 3rd harmonic %.1f dB", toneDb(l, 1320, 20000, 44000));
        P q; q.v[EN_ON] = 1; q.v[EN_AMT] = 1; for (size_t i = 0; i < t.size(); i++) t[i] = 0.2f * std::sin(2 * kPi * 4000 * i / kSR); TrackChain d; l = r = t; run(d, q, l, r); CHECK(toneDb(l, 12000, 20000, 44000) > -60, "vocal enhancer adds air harmonics (%.1f dB at 12 kHz)", toneDb(l, 12000, 20000, 44000)); }
    {   P p; p.v[HM_ON] = 1; p.v[HM_MIX] = 1; p.v[HM_V1] = 2; p.v[HM_V2] = 4; p.v[AT_KEY] = 9; p.v[AT_SCALE] = 1; const V a = voice(2, [](float) { return 57.f; }); TrackChain c; l = r = a; run(c, p, l, r);
        const float t3 = toneDb(l, midiToHz(60), 40000, 90000) - toneDb(a, midiToHz(60), 40000, 90000), t5 = toneDb(r, midiToHz(64), 40000, 90000) - toneDb(a, midiToHz(64), 40000, 90000); CHECK(t3 > 30 && t5 > 30, "harmony: C +%.0f dB and E +%.0f dB appear over a sung A", t3, t5); }
    auto impulse = [&](P p, float bpm) { l.assign(kSR * 3, 0); l[0] = 1; r = l; TrackChain c; run(c, p, l, r, bpm); };
    {   P p; p.v[DL_ON] = 1; p.v[DL_DIV] = 4; p.v[DL_MIX] = 0.5f; impulse(p, 120); CHECK(std::fabs(l[24000]) + std::fabs(l[23999]) + std::fabs(l[24001]) > 0.2f && std::fabs(r[48000]) + std::fabs(r[47999]) + std::fabs(r[48001]) > 0.05f, "delay: 1/4 at 120 bpm lands on 500 ms, ping-pongs to the right at 1 s"); }
    {   P p; p.v[EC_ON] = 1; p.v[EC_TIME] = 300; p.v[EC_MIX] = 0.6f; impulse(p, 120); CHECK(rmsOf(l, 14200, 14800) > 5 * rmsOf(l, 8000, 13000) + 1e-5f && rmsOf(l, 28600, 29400) > 1e-4f && rmsOf(l, 28600, 29400) < rmsOf(l, 14200, 14800), "echo: repeats at 300/600 ms and decays"); }
    {   float t60[2]; for (int k = 0; k < 2; k++) { P p; p.v[RV_ON] = 1; p.v[RV_MIX] = 1; p.v[RV_SIZE] = k ? 0.8f : 0.2f; impulse(p, 120); t60[k] = gainToDb(rmsOf(l, 48000, 60000)) ; if (k) CHECK(finite(l), "reverb stable"); } CHECK(t60[1] - t60[0] > 25, "reverb: tail at 1 s, small %.0f dB, large %.0f dB", t60[0], t60[1]); }
    for (int id : {CH_ON, FL_ON, DB_ON}) { P p; p.v[id] = 1; TrackChain c; l = r = v; run(c, p, l, r); double d = 0, w = 0; for (size_t i = 20000; i < l.size(); i++) { d += std::fabs(l[i] - v[i]); w += std::fabs(l[i] - r[i]); } CHECK(finite(l) && d / l.size() > 0.005 && w / l.size() > 0.001, "%s: changes the signal and widens it", kTrackParams[id].name); }
    {   P p; for (int i = 0; i < TP_COUNT; i++) { const std::string n = kTrackParams[i].name; if (n.size() == 5 && n.substr(2) == "_ON") p.v[i] = 1; } TrackChain c; l = r = voice(10, [](float t) { return 50 + 5 * std::sin(t); }); auto t0 = std::chrono::steady_clock::now(); run(c, p, l, r);
        const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count(); CHECK(finite(l), "all effects together stable; %.1f%% of one core", ms / 100); 
        for (int i = 0; i < TP_COUNT; i++) { for (float e : {kTrackParams[i].lo, kTrackParams[i].hi}) { P q = p; q.v[i] = e; TrackChain cc; V a = voice(1, [](float) { return 50.f; }), b = a; run(cc, q, a, b); if (!finite(a)) CHECK(false, "unstable at %s=%f", kTrackParams[i].name, e); } } }
}

static void testMaster() {
    std::puts("mastering");
    MasterChain m; float p[MP_COUNT]; for (int i = 0; i < MP_COUNT; i++) p[i] = kMasterParams[i].def; p[M_DRIVE] = 18; V l = voice(3, [](float) { return 50.f; }), r = l; for (size_t i = 0; i < l.size(); i += 5000) l[i] = 1.f;
    for (size_t i = 0; i < l.size(); i += 256) m.process(&l[i], &r[i], int(std::min<size_t>(256, l.size() - i)), p); float pk = 0; for (float s : l) pk = std::max(pk, std::fabs(s)); CHECK(pk <= dbToGain(-1) * 1.0001f && pk > 0.8f, "limiter ceiling -1 dB: peak %.2f dB with +18 dB drive", gainToDb(pk));
    LoudnessMeter lm; V s(kSR * 5); for (size_t i = 0; i < s.size(); i++) s[i] = dbToGain(-23) * std::sin(2 * kPi * 1000 * i / kSR); lm.process(s.data(), s.data(), int(s.size())); CHECK(std::fabs(lm.integrated() + 23) < 0.1f, "BS.1770: 1 kHz at -23 dBFS stereo = %.2f LUFS", lm.integrated());
    auto bass = [&](float b) { MasterChain c; p[M_DRIVE] = 0; p[M_BASS] = b; V x(kSR), y; for (size_t i = 0; i < x.size(); i++) x[i] = 0.1f * std::sin(2 * kPi * 50 * i / kSR); y = x; for (size_t i = 0; i < x.size(); i += 256) c.process(&x[i], &y[i], int(std::min<size_t>(256, x.size() - i)), p); return toneDb(x, 50, 20000, 44000); }; const float d = bass(1) - bass(0); CHECK(d > 6 && d < 10, "bass boost: +%.1f dB at 50 Hz", d);
}

static std::unique_ptr<Song> beat() {
    auto s = std::make_unique<Song>(); s->bpm = 120; s->patternBars = 1; s->patterns.resize(1); s->arrangement = {0};
    for (int i = 0; i < 4; i++) s->patterns[0].hits.push_back({i * 4, KICK, 127, 1}); for (int k = 0; k < kPads; k++) s->pads[k].sample = drumSample(0, k); return s;
}
static void testEngine() {
    std::puts("sequencer / mixer / recorder");
    {   Engine e(false); e.setSong(beat()); V o; e.render(0, 96000, [&](const float* x, int n, float) { for (int i = 0; i < n; i++) o.push_back(x[2 * i]); return true; }, nullptr); bool ok = o.size() == 96000; for (int b = 0; b < 4; b++) { size_t i = size_t(b) * 24000; size_t a = i ? i - 200 : 0; float before = 0; for (size_t k = a; k < i; k++) before = std::max(before, std::fabs(o[k])); float after = rmsOf(o, i, i + 200); ok &= after > 0.05f && before < after; } CHECK(ok, "kicks land sample-accurately on every beat at 120 bpm"); }
    {   // a click clip with every latent effect on still lines up with the grid
        V c(48000, 0.f); for (int k = 0; k < 200; k++) c[12000 + k] = 0.5f * std::sin(2 * kPi * 1000 * k / kSR); auto f = file(c, "click.wav"); Engine e(false); auto s = std::make_unique<Song>(); s->bpm = 120; TrackDef t; t.id = 1; t.st = e.track(1); t.st->p[AT_ON] = 1; t.st->p[NR_ON] = 1; t.st->p[NR_AMT] = 0; Clip k; k.file = f; k.start = 24000; k.len = 48000; t.clips.push_back(k); s->tracks.push_back(t); e.setSong(std::move(s));
        V o; e.render(0, 96000, [&](const float* x, int n, float) { for (int i = 0; i < n; i++) o.push_back(x[2 * i]); return true; }, nullptr); size_t pk = 0; for (size_t i = 0; i < o.size(); i++) if (std::fabs(o[i]) > std::fabs(o[pk])) pk = i; CHECK(std::labs(long(pk) - 36100) < 120, "latency compensation: click expected near 36100, found %zu", pk); }
    {   Engine e(true); e.setSong(beat()); e.startRecordFile(dir + "/rec.wav"); float out[512], in[256]; long total = 0; e.play(24000, true, 1); long first = -1; 
        for (int b = 0; b < 800; b++) { for (int i = 0; i < 256; i++) in[i] = 0.25f * std::sin(2 * kPi * 300 * (total + i) / kSR); e.process(in, out, 256); if (first < 0 && e.recordedFrames > 0) first = total; total += 256; if (b % 50 == 0) usleep(1000); }
        e.stop(); const int64_t n = e.finishRecordFile(); auto f = AudioFile::open(dir + "/rec.wav"); CHECK(f && f->frames == n && n == total - 96000, "record after a 1-bar count-in: %lld frames, expected %ld", (long long)n, total - 96000); bool same = f != nullptr; for (int i = 0; same && i < 1000; i++) same = std::fabs(f->get(i, 0) - 0.25f * std::sin(2 * kPi * 300 * (96000 + i) / kSR)) < 1e-4f; CHECK(same, "recorded audio is bit-true and starts at the right sample"); }
    {   Engine e(true); e.setSong(beat()); float out[2 * 256]; V loop(3 * kSR, 0.f); const int D = 2345; e.startCalibration(); for (size_t p = 0; p + 256 + D < 48000 * 5; p += 256) { float in[256]; loop.resize(p + 256 + D + 1, 0.f); for (int i = 0; i < 256; i++) in[i] = loop[p + i]; e.process(in, out, 256); for (int i = 0; i < 256; i++) if (p + i + D < loop.size()) loop[p + i + D] += 0.1f * out[2 * i]; e.pollCalibration(); } CHECK(std::abs(e.calibrationResult() - D) < 6, "latency calibration: %d, true %d", e.calibrationResult(), D); }
    {   bool ok = true; for (int k = 0; k < kKits; k++) for (int p = 0; p < kPads; p++) { auto s = drumSample(k, p); float m = 0; for (float x : *s) { m = std::max(m, std::fabs(x)); ok &= std::isfinite(x); } ok &= m > 0.4f && m < 1; } CHECK(ok, "72 drum one-shots render"); }
    for (int i = 0; i < I_COUNT; i++) { Synth s; s.inst = i; const int note = i <= I_PLUCKBASS ? 36 : 60; V l(kSR, 0.f), r = l; s.noteOn(note, 0.8f, 40000); for (size_t k = 0; k < l.size(); k += 256) s.render(&l[k], &r[k], int(std::min<size_t>(256, l.size() - k))); float m = 0; for (float x : l) m = std::max(m, std::fabs(x)); const float f = midiToHz(float(note)); const float in = toneDb(l, f, 6000, 38000), off = toneDb(l, f * 1.06f, 6000, 38000); CHECK(finite(l) && m > 0.05f && m < 1.2f && in > off + 15, "instrument %d in tune, peak %.2f", i, m); }
}

static void testTools() {
    std::puts("editing tools / export");
    auto f = file(voice(2, [](float t) { return t < 1 ? 56.7f : 60.3f; }), "v.wav"); auto r = analysePitch(*f, 0, f->frames);
    CHECK(r.notes.size() == 2 && std::fabs(r.notes[0].midi - 56.7f) < 0.05f && std::fabs(r.notes[1].midi - 60.3f) < 0.05f, "note segmentation: %zu notes", r.notes.size());
    if (r.notes.size() == 2) { renderPitchEdit(*f, 0, f->frames, {{r.notes[0].start, r.notes[0].end, 56.7f, 0.3f, 1}, {r.notes[1].start, r.notes[1].end, 60.3f, 1.7f, 1}}, dir + "/pe.wav"); auto g = AudioFile::open(dir + "/pe.wav"); V x; for (int64_t i = 0; i < g->frames; i++) x.push_back(g->get(i, 0)); CHECK(g->frames == f->frames && std::fabs(medianMidi(x, .3f, .9f) - 57) < 0.06f && std::fabs(medianMidi(x, 1.3f, 1.9f) - 62) < 0.06f, "manual note edit -> %.2f, %.2f (want 57, 62)", medianMidi(x, .3f, .9f), medianMidi(x, 1.3f, 1.9f)); }
    for (float bpm : {87.f, 93.f, 142.f}) { Engine e(false); auto s = beat(); s->bpm = bpm; for (int i = 0; i < 16; i += 2) s->patterns[0].hits.push_back({i, HAT, 80, 1}); s->patterns[0].hits.push_back({4, SNARE, 120, 1}); s->patterns[0].hits.push_back({12, SNARE, 120, 1}); e.setSong(std::move(s)); exportMix(e, 0, kSR * 20, dir + "/b.wav", WAV24, 0, "", "", nullptr, nullptr); auto g = AudioFile::open(dir + "/b.wav"); const float d = detectBpm(*g, 0, g->frames); CHECK(std::fabs(d - bpm) < 0.3f || std::fabs(2 * d - bpm) < 0.3f, "tempo detection %.0f -> %.2f (half-time reading allowed)", bpm, d);
        if (bpm == 93.f) { timeStretch(*g, 0, g->frames, 100 / 93.0, dir + "/s.wav"); auto h = AudioFile::open(dir + "/s.wav"); CHECK(std::fabs(detectBpm(*h, 0, h->frames) - 100) < 0.4f, "time-stretch 93 -> 100 bpm: %.2f", detectBpm(*h, 0, h->frames));
            const int64_t a = alignToGrid(*g, 0, g->frames, 1700, 93); CHECK(std::labs(a + 1700) < 400, "align to beat: clip 1700 late, moved by %lld", (long long)a); } }
    {   auto h = file(voice(2, [](float) { return 55.f; }), "st.wav"); timeStretch(*h, 0, h->frames, 0.8, dir + "/s2.wav"); auto g = AudioFile::open(dir + "/s2.wav"); V x; for (int64_t i = 0; i < g->frames; i++) x.push_back(g->get(i, 0)); CHECK(std::fabs(medianMidi(x, .5f, 2) - 55) < 0.05f && std::labs(g->frames - 120000) < 2, "time-stretch keeps pitch (%.2f)", medianMidi(x, .5f, 2)); }
    {   std::vector<int16_t> pcm(44100 * 2); for (int i = 0; i < 44100; i++) pcm[size_t(2 * i)] = pcm[size_t(2 * i + 1)] = int16_t(16000 * std::sin(2 * M_PI * 1000 * i / 44100)); FILE* p = std::fopen((dir + "/r.pcm").c_str(), "wb"); std::fwrite(pcm.data(), 4, 44100, p); std::fclose(p); convertPcm(dir + "/r.pcm", 44100, 2, false, dir + "/c.wav"); auto g = AudioFile::open(dir + "/c.wav"); V x; for (int64_t i = 0; i < g->frames; i++) x.push_back(g->get(i, 1)); const float a = toneDb(x, 1000, 5000, 43000); V n = x; double res = 0; double c = 0, s = 0; for (size_t i = 5000; i < 43000; i++) { c += x[i] * std::cos(2 * M_PI * 1000 * i / kSR); s += x[i] * std::sin(2 * M_PI * 1000 * i / kSR); } c *= 2 / 38000.0; s *= 2 / 38000.0; for (size_t i = 5000; i < 43000; i++) { const double d = x[i] - c * std::cos(2 * M_PI * 1000 * i / kSR) - s * std::sin(2 * M_PI * 1000 * i / kSR); res += d * d; } CHECK(std::labs(g->frames - 48000) < 3 && 10 * std::log10(res / 38000) < -75, "resample 44.1 -> 48 kHz: tone %.1f dB, residual %.0f dB", a, 10 * std::log10(res / 38000)); }
    {   Rng g; V x = voice(3, [](float) { return 48.f; }); for (size_t i = 0; i < x.size(); i++) { if ((i / 24000) % 2 == 0) x[i] = 0; x[i] += 0.003f * g.next(); } auto h = file(x, "an.wav"); auto s = analyseVocal(*h, 0, h->frames); CHECK(s.noiseDb < -50 && s.noiseDb > -60 && s.voiceDb > -25 && std::fabs(hzToMidi(s.medianHz) - 48) < 0.2f, "vocal analysis: noise %.0f, voice %.0f, sibilance %.0f, mud %.0f dB, %.0f Hz", s.noiseDb, s.voiceDb, s.sibilanceDb, s.mudDb, s.medianHz); }
    Engine e(false); e.setSong(beat()); RenderStats st; const bool ok = exportMix(e, 0, kSR * 10, dir + "/m.mp3", MP3, 320, "\u0631\u0627\u0628", "SIFOX", nullptr, &st); CHECK(ok && st.lufs > -40 && st.peak > 0.1f, "MP3 export: %.1f LUFS, peak %.2f", st.lufs, st.peak);
}

int main() {
    char t[] = "/tmp/sifoxXXXXXX"; dir = mkdtemp(t);
    testPitch(); testChainLatency(); testFx(); testMaster(); testEngine(); testTools();
    std::printf("\n%d checks, %d failed (files in %s)\n", checks, fails, dir.c_str());
    return fails != 0;
}
