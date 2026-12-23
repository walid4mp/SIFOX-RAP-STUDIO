// JNI bridge. Mirrors com.sifox.rapstudio.audio.Native.
#include <jni.h>
#include "device.h"
#include "tools.h"

using namespace sifox;
namespace {
struct Handle { Engine eng; std::unique_ptr<AudioDevice> dev; std::map<std::string, std::weak_ptr<AudioFile>> files; std::mutex m; std::atomic<float> progress{0}; std::atomic<bool> cancel{false};
    std::unique_ptr<Song> building; explicit Handle(bool rt) : eng(rt) {} };
Handle& H(jlong h) { return *reinterpret_cast<Handle*>(h); }
std::string str(JNIEnv* e, jstring s) {   // real UTF-8 (GetStringUTFChars gives modified UTF-8)
    const jsize n = e->GetStringLength(s); const jchar* c = e->GetStringChars(s, nullptr); std::string o;
    for (jsize i = 0; i < n; i++) { uint32_t u = c[i]; if (u >= 0xD800 && u < 0xDC00 && i + 1 < n) u = 0x10000 + ((u - 0xD800) << 10) + (c[++i] - 0xDC00);
        if (u < 0x80) o += char(u); else if (u < 0x800) { o += char(0xC0 | u >> 6); o += char(0x80 | (u & 63)); }
        else if (u < 0x10000) { o += char(0xE0 | u >> 12); o += char(0x80 | (u >> 6 & 63)); o += char(0x80 | (u & 63)); }
        else { o += char(0xF0 | u >> 18); o += char(0x80 | (u >> 12 & 63)); o += char(0x80 | (u >> 6 & 63)); o += char(0x80 | (u & 63)); } }
    e->ReleaseStringChars(s, c); return o;
}
std::vector<jint> ints(JNIEnv* e, jintArray a) { std::vector<jint> v(size_t(e->GetArrayLength(a))); if (!v.empty()) e->GetIntArrayRegion(a, 0, jsize(v.size()), v.data()); return v; }
std::vector<jlong> longs(JNIEnv* e, jlongArray a) { std::vector<jlong> v(size_t(e->GetArrayLength(a))); if (!v.empty()) e->GetLongArrayRegion(a, 0, jsize(v.size()), v.data()); return v; }
std::vector<float> floats(JNIEnv* e, jfloatArray a) { std::vector<float> v(size_t(e->GetArrayLength(a))); if (!v.empty()) e->GetFloatArrayRegion(a, 0, jsize(v.size()), v.data()); return v; }
jfloatArray fa(JNIEnv* e, const std::vector<float>& v) { jfloatArray a = e->NewFloatArray(jsize(v.size())); if (a) e->SetFloatArrayRegion(a, 0, jsize(v.size()), v.data()); return a; }
std::shared_ptr<AudioFile> openFile(Handle& h, const std::string& p) {
    std::lock_guard<std::mutex> g(h.m);
    auto& w = h.files[p]; auto f = w.lock();
    if (!f) { f = AudioFile::open(p); w = f; }
    return f;
}
std::vector<Clip> clips(JNIEnv* e, Handle& h, jobjectArray paths, jlongArray geo, jfloatArray gains) {
    std::vector<Clip> o; const auto g = longs(e, geo); const auto f = floats(e, gains); const jsize n = e->GetArrayLength(paths);
    for (jsize i = 0; i < n; i++) { auto s = jstring(e->GetObjectArrayElement(paths, i)); Clip c; c.file = openFile(h, str(e, s)); e->DeleteLocalRef(s);
        const jlong* q = &g[size_t(i) * 5]; c.start = q[0]; c.offset = q[1]; c.len = q[2]; c.fadeIn = q[3]; c.fadeOut = q[4]; c.gain = f[size_t(i)]; o.push_back(std::move(c)); }
    return o;
}
}  // namespace

#define FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_sifox_rapstudio_audio_Native_##name
#define A JNIEnv *e, jobject
#define NOENV JNIEnv*, jobject

FN(jlong, create)(NOENV, jboolean rt) { return reinterpret_cast<jlong>(new Handle(rt)); }
FN(void, destroy)(NOENV, jlong h) { auto* p = &H(h); if (p->dev) p->dev->stop(); delete p; }
FN(jboolean, startDevice)(NOENV, jlong h, jboolean in) { auto& x = H(h); if (!x.dev) x.dev = AudioDevice::create(); return x.dev->start(&x.eng, in); }
FN(void, stopDevice)(NOENV, jlong h) { if (H(h).dev) H(h).dev->stop(); }
FN(jboolean, deviceRunning)(NOENV, jlong h) { return H(h).dev && H(h).dev->running(); }
FN(jboolean, deviceHasInput)(NOENV, jlong h) { return H(h).dev && H(h).dev->hasInput(); }
FN(jint, roundTrip)(NOENV, jlong h) { return H(h).dev ? H(h).dev->roundTripFrames() : 0; }
FN(jint, xruns)(NOENV, jlong h) { return H(h).dev ? H(h).dev->xruns() : 0; }

FN(jobjectArray, paramNames)(A, jboolean master) {
    const int n = master ? int(MP_COUNT) : int(TP_COUNT); auto* t = master ? kMasterParams : kTrackParams;
    jobjectArray a = e->NewObjectArray(n, e->FindClass("java/lang/String"), nullptr);
    for (int i = 0; i < n; i++) { jstring s = e->NewStringUTF(t[i].name); e->SetObjectArrayElement(a, i, s); e->DeleteLocalRef(s); }
    return a;
}
FN(jfloatArray, paramRanges)(A, jboolean master) { std::vector<float> v; const int n = master ? int(MP_COUNT) : int(TP_COUNT); auto* t = master ? kMasterParams : kTrackParams; for (int i = 0; i < n; i++) { v.push_back(t[i].lo); v.push_back(t[i].hi); v.push_back(t[i].def); } return fa(e, v); }
FN(jobjectArray, scaleNames)(A) { jobjectArray a = e->NewObjectArray(kNumScales, e->FindClass("java/lang/String"), nullptr); for (int i = 0; i < kNumScales; i++) { jstring s = e->NewStringUTF(kScales[i].id); e->SetObjectArrayElement(a, i, s); e->DeleteLocalRef(s); } return a; }
FN(jfloat, snap)(NOENV, jfloat midi, jint key, jint scale) { return snapToScale(midi, key, scale, -1); }

FN(void, setTrackParam)(NOENV, jlong h, jint id, jint p, jfloat v) { if (p >= 0 && p < TP_COUNT) H(h).eng.track(id)->p[p].store(clampf(v, kTrackParams[p].lo, kTrackParams[p].hi)); }
FN(void, setMasterParam)(NOENV, jlong h, jint p, jfloat v) { H(h).eng.setMaster(p, v); }
FN(void, removeTrack)(NOENV, jlong h, jint id) { H(h).eng.removeTrack(id); }

// The song is assembled with songBegin .. songCommit and swapped in atomically.
FN(void, songBegin)(NOENV, jlong h, jfloat bpm, jfloat swing, jint bars, jint bassInst, jint leadInst, jboolean loopArr) {
    auto s = std::make_unique<Song>(); s->bpm = clampf(bpm, 50, 220); s->swing = clampf(swing, 0, 0.75f); s->patternBars = std::max(1, int(bars));
    s->bassInst = std::min(std::max(int(bassInst), 0), int(I_PLUCKBASS)); s->leadInst = std::min(std::max(int(leadInst), int(I_EPIANO)), I_COUNT - 1); s->loopArrangement = loopArr; H(h).building = std::move(s);
}
FN(void, songChannels)(A, jlong h, jfloatArray gains, jint mutes, jint solos) { const auto g = floats(e, gains); for (int i = 0; i < 3; i++) H(h).building->ch[i] = {g[size_t(i)], (mutes >> i & 1) != 0, (solos >> i & 1) != 0}; }
FN(void, songPad)(A, jlong h, jint pad, jint kit, jstring path, jfloat gain, jfloat semis, jfloat pan) {
    if (pad < 0 || pad >= kPads) return;
    auto& x = H(h); PadDef d; d.gain = gain; d.pitch = std::pow(2.f, semis / 12.f); d.pan = pan;
    if (path) { if (auto f = openFile(x, str(e, path))) { std::vector<float> v(size_t(std::min<int64_t>(f->frames, kSR * 10))); for (size_t i = 0; i < v.size(); i++) v[i] = f->channels > 1 ? 0.5f * (f->get(int64_t(i), 0) + f->get(int64_t(i), 1)) : f->get(int64_t(i), 0); d.sample = std::make_shared<const std::vector<float>>(std::move(v)); } }
    if (!d.sample) d.sample = drumSample(kit, pad);
    x.building->pads[pad] = d;
}
FN(void, songPattern)(A, jlong h, jintArray hits, jintArray bass, jintArray lead) {
    Pattern p; auto a = ints(e, hits); for (size_t i = 0; i + 3 < a.size(); i += 4) p.hits.push_back({a[i], a[i + 1], a[i + 2], std::max(1, int(a[i + 3]))});
    a = ints(e, bass); for (size_t i = 0; i + 3 < a.size(); i += 4) p.bass.push_back({a[i], a[i + 1], a[i + 2], a[i + 3]});
    a = ints(e, lead); for (size_t i = 0; i + 3 < a.size(); i += 4) p.lead.push_back({a[i], a[i + 1], a[i + 2], a[i + 3]});
    H(h).building->patterns.push_back(std::move(p));
}
FN(void, songArrangement)(A, jlong h, jintArray a) { const auto v = ints(e, a); H(h).building->arrangement.assign(v.begin(), v.end()); }
FN(void, songTrack)(A, jlong h, jint id, jboolean mute, jboolean solo, jobjectArray paths, jlongArray geo, jfloatArray gains) {
    auto& x = H(h); TrackDef t; t.id = id; t.st = x.eng.track(id); t.mute = mute; t.solo = solo; t.clips = clips(e, x, paths, geo, gains); x.building->tracks.push_back(std::move(t));
}
FN(void, songCommit)(NOENV, jlong h) { H(h).eng.setSong(std::move(H(h).building)); }

FN(void, play)(NOENV, jlong h, jlong from, jboolean rec, jint countIn) { H(h).eng.play(from, rec, countIn); }
FN(void, stop)(NOENV, jlong h) { H(h).eng.stop(); }
FN(void, seek)(NOENV, jlong h, jlong p) { H(h).eng.seek(p); }
FN(void, setLoop)(NOENV, jlong h, jboolean on, jlong a, jlong b) { H(h).eng.setLoop(on, a, b); }
FN(void, setMetronome)(NOENV, jlong h, jboolean on) { H(h).eng.metronome = on; }
FN(void, setInputGain)(NOENV, jlong h, jfloat db) { H(h).eng.inputGain = dbToGain(db); }
FN(void, setMonitor)(NOENV, jlong h, jint id, jboolean on, jboolean fx) { H(h).eng.setMonitor(id, on, fx); }
FN(jlong, position)(NOENV, jlong h) { return H(h).eng.position; }
FN(jint, recordedFrames)(NOENV, jlong h) { return H(h).eng.recordedFrames; }
FN(jint, droppedFrames)(NOENV, jlong h) { return H(h).eng.droppedFrames; }
FN(jboolean, startRecordFile)(A, jlong h, jstring p) { return H(h).eng.startRecordFile(str(e, p)); }
FN(jlong, finishRecordFile)(NOENV, jlong h) { return H(h).eng.finishRecordFile(); }
FN(void, triggerPad)(NOENV, jlong h, jint pad, jfloat v) { H(h).eng.triggerPad(pad, v); }
FN(void, previewNote)(NOENV, jlong h, jint ch, jint note, jfloat v, jboolean on) { H(h).eng.previewNote(ch, note, v, on); }
FN(void, previewSample)(NOENV, jlong h, jint kit, jint pad) { H(h).eng.previewSample(kit, pad); }
FN(jboolean, previewFile)(A, jlong h, jstring p) { auto f = AudioFile::open(str(e, p)); H(h).eng.previewFile(f); return f != nullptr; }
FN(void, stopPreview)(NOENV, jlong h) { H(h).eng.previewFile(nullptr); H(h).eng.stopPreview(); }
FN(void, startCalibration)(NOENV, jlong h) { H(h).eng.startCalibration(); }
FN(jint, calibrationResult)(NOENV, jlong h) { H(h).eng.pollCalibration(); return H(h).eng.calibrationResult(); }
// out: [input, masterL, masterR, drums, bass, lead, detected midi, tuned midi, limiter dB, then one peak per track id]
FN(void, meters)(A, jlong h, jintArray trackIds, jfloatArray out) {
    auto& g = H(h).eng; const auto t = ints(e, trackIds); std::vector<float> v{g.inMeter, g.outL, g.outR, g.chMeter[0], g.chMeter[1], g.chMeter[2], g.monitorTune()->detected, g.monitorTune()->tuned, g.masterChain.lim.meter};
    for (jint i : t) v.push_back(g.track(i)->meter); e->SetFloatArrayRegion(out, 0, jsize(std::min<size_t>(v.size(), size_t(e->GetArrayLength(out)))), v.data());
}

// ---- offline tools (call from a worker thread)
FN(jfloatArray, peaks)(A, jstring p, jint spp) { auto f = AudioFile::open(str(e, p)); return f ? fa(e, computePeaks(*f, spp)) : nullptr; }
FN(jlongArray, fileInfo)(A, jstring p) { auto f = AudioFile::open(str(e, p)); if (!f) return nullptr; const jlong v[3] = {f->frames, f->channels, f->rate}; jlongArray a = e->NewLongArray(3); e->SetLongArrayRegion(a, 0, 3, v); return a; }
FN(jfloatArray, analyseVocal)(A, jstring p, jlong off, jlong len) { auto f = AudioFile::open(str(e, p)); if (!f) return nullptr; const auto s = analyseVocal(*f, off, len); return fa(e, {s.noiseDb, s.voiceDb, s.peakDb, s.sibilanceDb, s.mudDb, s.rumbleDb, s.airDb, s.medianHz, s.voiced}); }
// [contour count, contour..., then start, end, midi per note]
FN(jfloatArray, analysePitch)(A, jstring p, jlong off, jlong len) { auto f = AudioFile::open(str(e, p)); if (!f) return nullptr; const auto r = analysePitch(*f, off, len); std::vector<float> v{float(r.contour.size())}; v.insert(v.end(), r.contour.begin(), r.contour.end()); for (auto& n : r.notes) { v.push_back(float(n.start / 256)); v.push_back(float(n.end / 256)); v.push_back(n.midi); } return fa(e, v); }
FN(jboolean, renderPitch)(A, jstring p, jlong off, jlong len, jfloatArray edits, jstring out) { auto f = AudioFile::open(str(e, p)); if (!f) return false; const auto v = floats(e, edits); std::vector<PitchEdit> x; for (size_t i = 0; i + 4 < v.size(); i += 5) x.push_back({int64_t(v[i]) * 256, int64_t(v[i + 1]) * 256, v[i + 2], v[i + 3], v[i + 4]}); return renderPitchEdit(*f, off, len, x, str(e, out)); }
FN(jboolean, renderClips)(A, jobjectArray paths, jlongArray geo, jfloatArray gains, jlong from, jlong to, jstring out) { Handle tmp(false); return renderClips(clips(e, tmp, paths, geo, gains), from, to, str(e, out)); }
FN(jfloat, detectBpm)(A, jstring p, jlong off, jlong len) { auto f = AudioFile::open(str(e, p)); return f ? detectBpm(*f, off, len) : 0; }
FN(jlong, alignToGrid)(A, jstring p, jlong off, jlong len, jlong start, jfloat bpm) { auto f = AudioFile::open(str(e, p)); return f ? alignToGrid(*f, off, len, start, bpm) : 0; }
FN(jboolean, timeStretch)(A, jstring p, jlong off, jlong len, jdouble speed, jstring out) { auto f = AudioFile::open(str(e, p)); return f && timeStretch(*f, off, len, speed, str(e, out)); }
FN(jboolean, convertPcm)(A, jstring raw, jint rate, jint ch, jboolean flt, jstring out) { return convertPcm(str(e, raw), rate, ch, flt, str(e, out)); }
FN(void, prepareKit)(NOENV, jint kit) { for (int i = 0; i < kPads; i++) drumSample(kit, i); }
FN(jboolean, renderDrumFile)(A, jint kit, jint pad, jstring out) { auto s = drumSample(kit, pad); WavWriter w; return w.open(str(e, out), 1, 32) && w.write(s->data(), int(s->size())) && w.close(); }
// returns [lufs, peak, low, mid, high] or null on failure/cancel; path null = measure only
FN(jfloatArray, renderMix)(A, jlong h, jlong from, jlong to, jstring path, jint fmt, jint kbps, jstring title, jstring artist) {
    auto& x = H(h); x.cancel = false; x.progress = 0; RenderStats st; auto pr = [&](float p) { x.progress = p; return !x.cancel.load(); }; bool ok;
    if (path) ok = exportMix(x.eng, from, to, str(e, path), Format(fmt), kbps, str(e, title), str(e, artist), pr, &st);
    else ok = x.eng.render(from, to, [&](const float*, int, float p) { return pr(p); }, &st);
    return ok ? fa(e, {st.lufs, st.peak, st.low, st.mid, st.high}) : nullptr;
}
FN(jfloat, renderProgress)(NOENV, jlong h) { return H(h).progress; }
FN(void, cancelRender)(NOENV, jlong h) { H(h).cancel = true; }
