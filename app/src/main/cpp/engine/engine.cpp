#include "engine.h"
#include <chrono>

namespace sifox {
namespace {
constexpr int kCalClicks = 6, kCalGap = kSR / 2, kCalTotal = kCalClicks * kCalGap + kSR / 2;
inline float calClick(int k) { return k < 96 ? 0.8f * std::sin(2 * kPi * 2500.f * k / kSR) * (0.5f - 0.5f * std::cos(2 * kPi * k / 96.f)) : 0.f; }
}

Engine::Engine(bool realtime) : rt(realtime), cur(new Song()) {
    for (int i = 0; i < MP_COUNT; i++) master[i].store(kMasterParams[i].def);
    monChain.live = true;
    if (rt) { recRing.resize(RECN); calBuf.resize(kCalTotal); }
}
Engine::~Engine() { finishRecordFile(); }

// ------------------------------------------------------------------ control side
void Engine::command(const Cmd& c) {
    std::lock_guard<std::mutex> g(cmdMutex);
    const uint32_t w = qw.load(std::memory_order_relaxed);
    if (w - qr.load(std::memory_order_acquire) >= QN) return;   // device stalled: drop rather than block
    queue[w % QN] = c;
    qw.store(w + 1, std::memory_order_release);
}
void Engine::setSong(std::unique_ptr<Song> s) {
    std::unique_ptr<Song> old;
    std::lock_guard<std::mutex> g(songMutex);
    old = std::move(pending); pending = std::move(s); pendingNew = true;
}
std::shared_ptr<TrackState> Engine::track(int id) {
    std::lock_guard<std::mutex> g(trackMutex);
    auto& t = states[id];
    if (!t) t = std::make_shared<TrackState>();
    return t;
}
void Engine::removeTrack(int id) { std::lock_guard<std::mutex> g(trackMutex); states.erase(id); }
void Engine::play(int64_t from, bool record, int countIn) {
    recordedFrames = 0; droppedFrames = 0;
    playing = true; recording = record;
    command({Cmd::PLAY, record ? 1 : 0, float(countIn), from});
}
void Engine::stop() { playing = false; recording = false; command({Cmd::STOP}); }
void Engine::previewFile(std::shared_ptr<AudioFile> f) {
    std::shared_ptr<AudioFile> old;
    { std::lock_guard<std::mutex> g(prevMutex); old = std::move(prevPending); prevPending = std::move(f); prevNew = true; }
}
void Engine::previewSample(int kit, int pad) { drumSample(kit, pad); command({Cmd::SAMPLE, pad, 1.f, kit}); }
void Engine::setMonitor(int id, bool on, bool fx) {
    auto s = track(id);
    std::shared_ptr<TrackState> old;
    { std::lock_guard<std::mutex> g(monMutex); old = std::move(monPending); monPending = s; monNew = true; }
    monFx = fx; monOn = on;
}
bool Engine::startRecordFile(const std::string& path) {
    finishRecordFile();
    if (!rt || !recFile.open(path, 1, 32)) return false;
    rr = 0; rw = 0; writerRun = true;
    writer = std::thread([this] { writerLoop(); });
    return true;
}
void Engine::writerLoop() {
    std::vector<float> b(4096);
    while (true) {
        const bool last = !writerRun.load(std::memory_order_acquire);
        uint32_t r = rr.load(std::memory_order_relaxed), w = rw.load(std::memory_order_acquire);
        while (r != w) {
            const int n = int(std::min<uint32_t>(w - r, 4096));
            for (int i = 0; i < n; i++) b[i] = recRing[(r + i) & (RECN - 1)];
            recFile.write(b.data(), n);
            r += n; rr.store(r, std::memory_order_release);
        }
        if (last) return;
        std::this_thread::sleep_for(std::chrono::milliseconds(20));
    }
}
int64_t Engine::finishRecordFile() {
    if (!writer.joinable()) return 0;
    std::this_thread::sleep_for(std::chrono::milliseconds(10));   // let a callback in flight finish
    writerRun = false; writer.join();
    const int64_t n = recFile.frames;
    return recFile.close() ? n : -1;
}
void Engine::startCalibration() { calResult = -1; calReady = false; command({Cmd::CAL}); }
void Engine::finishCalibration() {
    // matched filter against the click, then the median of consistent delays
    std::vector<int> found;
    for (int c = 0; c < kCalClicks; c++) {
        const int s0 = c * kCalGap; float best = 0; int bi = -1; double en = 0; int cnt = 0;
        for (int d = 0; d < kCalGap - 200; d++) {
            float cc = 0, cs = 0;
            for (int k = 0; k < 96; k += 1) {
                const float w = 0.5f - 0.5f * std::cos(2 * kPi * k / 96.f), a = 2 * kPi * 2500.f * k / kSR, x = calBuf[s0 + d + k];
                cc += x * w * std::cos(a); cs += x * w * std::sin(a);
            }
            const float m = std::sqrt(cc * cc + cs * cs); en += m; cnt++;
            if (m > best) { best = m; bi = d; }
        }
        if (bi >= 0 && best > 8 * en / cnt && best > 0.01f) found.push_back(bi);
    }
    if (found.size() < 4) { calResult = -2; return; }
    std::sort(found.begin(), found.end());
    const int med = found[found.size() / 2]; int ok = 0;
    for (int f : found) if (std::abs(f - med) < 96) ok++;
    calResult = ok >= 4 ? med : -2;
}

// ------------------------------------------------------------------ audio side
void Engine::resetChains() {
    for (auto& t : cur->tracks) t.st->chain.reset();
    if (!rt) masterChain.reset();
}
void Engine::handle(const Cmd& c) {
    switch (c.t) {
        case Cmd::PLAY: {
            resetChains(); bass.allOff(); lead.allOff(); for (auto& v : dv) v.s.reset();
            prevPos = -1;
            int lat = 0;
            for (auto& t : cur->tracks) { float p[TP_COUNT]; for (int i = 0; i < TP_COUNT; i++) p[i] = t.st->p[i]; lat = std::max(lat, TrackChain::latency(p)); }
            muteUntil = c.b;                          // chains are primed (silently) before the start point
            pos = c.b - std::max<int64_t>(lat, int64_t(std::llround(c.f * cur->barLen())));
            recState = c.a; running = true; break;
        }
        case Cmd::STOP: bass.allOff(); lead.allOff(); recState = 0; running = false; break;
        case Cmd::SEEK: bass.allOff(); lead.allOff(); pos = muteUntil = c.b; break;
        case Cmd::LOOP: looping = c.a != 0 && c.c > c.b + kSR / 10; loopA = c.b; loopB = c.c; break;
        case Cmd::PAD: trigger(c.a, c.f); break;
        case Cmd::NOTE: {
            Synth& s = c.b == CH_BASS ? bass : lead; s.inst = c.b == CH_BASS ? cur->bassInst : cur->leadInst;
            if (c.f > 0) s.noteOn(c.a, c.f, kSR * 4); else s.noteOff(c.a); break;
        }
        case Cmd::SAMPLE: {
            for (auto& v : dv) if (!v.s) { v = DrumVoice(); v.s = drumSample(int(c.b), c.a); v.gl = v.gr = 0.8f; v.preview = true; break; }
            break;
        }
        case Cmd::STOP_PREVIEW: prevPos = -1; for (auto& v : dv) if (v.preview) v.s.reset(); break;
        case Cmd::CAL: calPos = 0; break;
    }
}
void Engine::trigger(int pad, float vel) {
    if (pad < 0 || pad >= kPads || !cur->pads[pad].sample) return;
    const PadDef& d = cur->pads[pad];
    // retrigger and hat choke: fade the previous voice out in ~3 ms
    for (auto& v : dv) if (v.s && (v.pad == pad || (pad == HAT && v.pad == OPENHAT))) v.fk = 0.97f;
    DrumVoice* s = &dv[0];
    for (auto& v : dv) { if (!v.s) { s = &v; break; } if (v.p > s->p) s = &v; }
    *s = DrumVoice(); s->s = d.sample; s->rate = d.pitch; s->pad = pad;
    s->gl = vel * d.gain * std::min(1.f, 1 - d.pan); s->gr = vel * d.gain * std::min(1.f, 1 + d.pan);
}
void Engine::renderInstruments(int a, int b) {
    if (b <= a) return;
    for (auto& v : dv) {
        if (!v.s) continue;
        const auto& s = *v.s; const int64_t n = int64_t(s.size());
        for (int i = a; i < b; i++) {
            const int64_t k = int64_t(v.p); const float f = float(v.p - k);
            if (k >= n || v.fade < 0.001f) { v.s.reset(); break; }
            const float y = (s[k] * (1 - f) + (k + 1 < n ? s[k + 1] : 0.f) * f) * v.fade;
            dl[i] += y * v.gl; dr[i] += y * v.gr; v.p += v.rate; v.fade *= v.fk;
        }
    }
    bass.render(bl + a, br + a, b - a);
    lead.render(ll + a, lr + a, b - a);
}
void Engine::sequence(int64_t p0, int n) {
    const Song& s = *cur;
    const double sps = s.samplesPerStep();
    const int steps = s.patternBars * 16;
    bass.inst = s.bassInst; lead.inst = s.leadInst;
    struct Ev { int at; int type; int a, b; float v; int64_t len; };
    Ev ev[96]; int ne = 0;
    const int slots = int(s.arrangement.size());
    if (slots > 0 && !s.patterns.empty()) {
        const double slotLen = sps * steps;
        auto add = [&](double t, int type, int a, float v, int64_t len) {
            const int64_t at = int64_t(std::llround(t)) - p0;
            if (at >= 0 && at < n && ne < 96) ev[ne++] = {int(at), type, a, 0, v, len};
        };
        const int64_t s0 = int64_t(std::floor((double(p0) - sps) / slotLen)), s1 = int64_t(std::floor(double(p0 + n) / slotLen));
        for (int64_t sl = std::max<int64_t>(s0, 0); sl <= s1; sl++) {
            if (!s.loopArrangement && sl >= slots) break;
            const int pi = s.arrangement[size_t(sl % slots)];
            if (pi < 0 || pi >= int(s.patterns.size())) continue;
            const Pattern& P = s.patterns[pi];
            const double base = sl * slotLen;
            const double lo = double(p0) - 1 - sps, hi = double(p0 + n);
            for (const Hit& h : P.hits) {
                if (h.step >= steps) continue;
                const double t = base + (h.step + ((h.step & 1) ? s.swing * 0.5 : 0.0)) * sps;
                if (t < lo || t > hi) continue;
                for (int r = 0; r < h.rolls; r++)
                    add(t + r * sps / h.rolls, 0, h.pad, h.vel / 127.f * (1.f - 0.18f * ((r + h.rolls) & 1 ? 0.f : 1.f)), 0);
            }
            for (int c = 0; c < 2; c++)
                for (const Note& k : c ? P.lead : P.bass) {
                    if (k.tick >= steps * 24) continue;
                    const bool odd = (k.tick / 24) & 1;
                    const double t = base + (k.tick / 24.0 + (odd ? s.swing * 0.5 : 0.0)) * sps;
                    if (t < lo || t > hi) continue;
                    add(t, 1 + c, k.note, k.vel / 127.f, int64_t(k.len / 24.0 * sps));
                }
        }
    }
    std::stable_sort(ev, ev + ne, [](const Ev& x, const Ev& y) { return x.at < y.at; });
    int at = 0;
    for (int i = 0; i < ne; i++) {
        renderInstruments(at, ev[i].at); at = std::max(at, ev[i].at);
        if (ev[i].type == 0) trigger(ev[i].a, ev[i].v);
        else (ev[i].type == 1 ? bass : lead).noteOn(ev[i].a, ev[i].v, ev[i].len);
    }
    renderInstruments(at, n);
}
void Engine::readTrack(const TrackDef& t, int64_t p, int lat, float* l, float* r, int n, bool& stereo) {
    std::memset(l, 0, n * sizeof(float)); std::memset(r, 0, n * sizeof(float));
    stereo = false;
    for (const Clip& c : t.clips) if (c.file && c.file->channels > 1) stereo = true;
    int i = 0;
    while (i < n) {   // run the look-ahead position through the loop point
        int64_t q = p + i + lat; int run = n - i;
        if (looping && p + i < loopB) {
            const int64_t len = loopB - loopA;
            if (q >= loopB) q = loopA + (q - loopB) % len;
            run = int(std::min<int64_t>(run, std::max<int64_t>(1, loopB - q)));
        }
        for (const Clip& c : t.clips) {
            if (!c.file || q + run <= c.start || q >= c.start + c.len) continue;
            const int a = int(std::max<int64_t>(0, c.start - q)), b = int(std::min<int64_t>(run, c.start + c.len - q));
            for (int k = a; k < b; k++) {
                const int64_t o = q + k - c.start; float g = c.gain;
                if (o < c.fadeIn) g *= float(o) / c.fadeIn;
                if (c.len - o <= c.fadeOut) g *= float(c.len - o) / c.fadeOut;
                l[i + k] += g * c.file->get(c.offset + o, 0);
                r[i + k] += g * c.file->get(c.offset + o, 1);
            }
        }
        i += run;
    }
}

void Engine::block(const float* in, float* L, float* R, int n) {
    std::memset(L, 0, n * sizeof(float)); std::memset(R, 0, n * sizeof(float));
    for (float* b : {dl, dr, bl, br, ll, lr}) std::memset(b, 0, n * sizeof(float));
    const Song& s = *cur;
    const bool run = running;
    const bool audible = run && pos >= muteUntil;
    if (audible) sequence(pos, n); else renderInstruments(0, n);

    bool anySolo = s.ch[0].solo || s.ch[1].solo || s.ch[2].solo;
    for (const auto& t : s.tracks) anySolo |= t.solo;
    float* cb[3][2] = {{dl, dr}, {bl, br}, {ll, lr}};
    for (int c = 0; c < 3; c++) {
        const Channel& ch = s.ch[c];
        const float g = run && (ch.mute || (anySolo && !ch.solo)) ? 0.f : ch.gain; float m = 0;
        for (int i = 0; i < n; i++) { const float a = cb[c][0][i] * g, b = cb[c][1][i] * g; L[i] += a; R[i] += b; m = std::max(m, std::max(std::fabs(a), std::fabs(b))); }
        chMeter[c].store(std::max(m, chMeter[c].load(std::memory_order_relaxed) * 0.93f), std::memory_order_relaxed);
    }
    for (const auto& t : s.tracks) {
        float m = 0;
        if (run) {
            float a[kBlock], b[kBlock], p[TP_COUNT]; bool st;
            for (int i = 0; i < TP_COUNT; i++) p[i] = t.st->p[i].load(std::memory_order_relaxed);
            readTrack(t, pos, TrackChain::latency(p), a, b, n, st);
            t.st->chain.process(a, b, n, p, s.bpm, st);
            if (audible && !t.mute && (!anySolo || t.solo))
                for (int i = 0; i < n; i++) { L[i] += a[i]; R[i] += b[i]; m = std::max(m, std::max(std::fabs(a[i]), std::fabs(b[i]))); }
        }
        t.st->meter.store(std::max(m, t.st->meter.load(std::memory_order_relaxed) * 0.93f), std::memory_order_relaxed);
    }

    if (in) {
        const float g = inputGain.load(std::memory_order_relaxed); float m = 0, x[kBlock], y[kBlock];
        for (int i = 0; i < n; i++) { x[i] = in[i] * g; m = std::max(m, std::fabs(x[i])); }
        inMeter.store(std::max(m, inMeter.load(std::memory_order_relaxed) * 0.93f), std::memory_order_relaxed);
        if (run && recState && pos >= muteUntil && writerRun.load(std::memory_order_acquire)) {
            const uint32_t w = rw.load(std::memory_order_relaxed);
            if (RECN - (w - rr.load(std::memory_order_acquire)) >= uint32_t(n)) {
                for (int i = 0; i < n; i++) recRing[(w + i) & (RECN - 1)] = x[i];
                rw.store(w + n, std::memory_order_release); recordedFrames += n;
            } else droppedFrames += n;
        }
        if (monNew.load() && monMutex.try_lock()) { std::swap(monState, monPending); monNew = false; monChain.reset(); monMutex.unlock(); }
        if (monOn.load(std::memory_order_relaxed) && monState) {
            float p[TP_COUNT];
            for (int i = 0; i < TP_COUNT; i++) p[i] = monState->p[i].load(std::memory_order_relaxed);
            if (!monFx.load(std::memory_order_relaxed)) for (int i : {AT_ON, PS_ON, DS_ON, EQ_ON, CP_ON, EN_ON, DT_ON, DB_ON, HM_ON, CH_ON, FL_ON, DL_ON, EC_ON, RV_ON}) p[i] = 0;
            std::memcpy(y, x, n * sizeof(float));
            monChain.process(x, y, n, p, s.bpm, false);
            for (int i = 0; i < n; i++) { L[i] += x[i]; R[i] += y[i]; }
        }
    }
    if (prevNew.load() && prevMutex.try_lock()) { std::swap(prevFile, prevPending); prevNew = false; prevPos = prevFile ? 0 : -1; prevMutex.unlock(); }
    if (prevPos >= 0 && prevFile) {
        for (int i = 0; i < n; i++) { L[i] += prevFile->get(prevPos + i, 0); R[i] += prevFile->get(prevPos + i, 1); }
        prevPos += n; if (prevPos >= prevFile->frames) prevPos = -1;
    }

    float mp[MP_COUNT]; for (int i = 0; i < MP_COUNT; i++) mp[i] = master[i].load(std::memory_order_relaxed);
    masterChain.process(L, R, n, mp);

    if (run && (metronome.load(std::memory_order_relaxed) || (recState && pos < muteUntil)) && rt) {
        const double beat = s.samplesPerStep() * 4;
        for (int i = 0; i < n; i++) {
            const int64_t q = pos + i; const int64_t k = int64_t(std::floor((q + 0.5) / beat));
            if (int64_t(std::llround(k * beat)) == q) { clickLeft = 1400; clickPh = 0; clickF = ((k % 4) + 4) % 4 == 0 ? 1760.f : 1175.f; }
            if (clickLeft > 0) { clickPh += clickF / kSR; const float c = 0.35f * std::sin(2 * kPi * clickPh) * std::exp(-(1400 - clickLeft) / 300.f); L[i] += c; R[i] += c; clickLeft--; }
        }
    }
    if (run) {
        pos += n;
        if (looping && !recState && pos >= loopB && pos - n < loopB) { pos = loopA + (pos - loopB); muteUntil = std::min(muteUntil, loopA); }
        position.store(recState ? pos : std::max(pos, muteUntil), std::memory_order_relaxed);
    }
}

void Engine::process(const float* in, float* out, int n) {
    if (songMutex.try_lock()) { if (pendingNew) { std::swap(cur, pending); pendingNew = false; } songMutex.unlock(); }
    uint32_t r = qr.load(std::memory_order_relaxed);
    while (r != qw.load(std::memory_order_acquire)) { handle(queue[r % QN]); qr.store(++r, std::memory_order_release); }
    if (calPos >= 0) {
        for (int i = 0; i < n; i++) {
            const int k = calPos + i;
            const float c = k < kCalClicks * kCalGap ? calClick(k % kCalGap) : 0.f;
            out[2 * i] = out[2 * i + 1] = c;
            if (k < kCalTotal) calBuf[k] = in ? in[i] : 0.f;
        }
        calPos += n;
        if (calPos >= kCalTotal) { calPos = -1; calReady = true; }
        return;
    }
    float L[kBlock], R[kBlock]; int i = 0; float ml = 0, mr = 0;
    while (i < n) {
        int k = std::min(kBlock, n - i);
        if (running) {   // split exactly at the start point and the loop end
            if (pos < muteUntil) k = int(std::min<int64_t>(k, muteUntil - pos));
            if (looping && !recState && pos < loopB) k = int(std::min<int64_t>(k, loopB - pos));
        }
        block(in ? in + i : nullptr, L, R, k);
        for (int j = 0; j < k; j++) { out[2 * (i + j)] = L[j]; out[2 * (i + j) + 1] = R[j]; ml = std::max(ml, std::fabs(L[j])); mr = std::max(mr, std::fabs(R[j])); }
        i += k;
    }
    outL.store(std::max(ml, outL.load() * 0.93f)); outR.store(std::max(mr, outR.load() * 0.93f));
}

bool Engine::render(int64_t from, int64_t to, const std::function<bool(const float*, int, float)>& sink, RenderStats* st) {
    float o[2 * kBlock];
    LoudnessMeter lm; Biquad a, b, c, d; a.lowpass(200); b.highpass(200); c.lowpass(3000); d.highpass(3000); double e[3] = {0, 0, 0};
    play(from, false, 0);
    process(nullptr, o, 0);
    // drop the priming section and the limiter look-ahead so the file starts exactly at `from`
    int64_t skip = muteUntil - pos + MasterChain::LATENCY - 1, left = to - from; const int64_t total = left;
    while (left > 0) {
        process(nullptr, o, kBlock);
        const int s = int(std::min<int64_t>(skip, kBlock)), n = int(std::min<int64_t>(kBlock - s, left)); skip -= s;
        if (n <= 0) continue;
        if (st) {
            float l[kBlock], r[kBlock];
            for (int i = 0; i < n; i++) { l[i] = o[2 * (s + i)]; r[i] = o[2 * (s + i) + 1]; const float m = 0.5f * (l[i] + r[i]);
                const float x = a.process(m), y = c.process(b.process(m)), z = d.process(m); e[0] += x * x; e[1] += y * y; e[2] += z * z; }
            lm.process(l, r, n);
        }
        left -= n;
        if (sink && !sink(o + 2 * s, n, float(total - left) / total)) { stop(); return false; }
    }
    if (st) { st->lufs = lm.integrated(); st->peak = lm.peak; st->low = float(e[0] / total); st->mid = float(e[1] / total); st->high = float(e[2] / total); }
    stop(); process(nullptr, o, 0);
    return true;
}
}  // namespace sifox
