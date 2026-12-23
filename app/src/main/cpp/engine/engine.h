// Transport, sequencer, mixer and recorder. One Engine drives the audio device; further
// instances render exports offline with exactly the same code.
#pragma once
#include <functional>
#include <map>
#include <mutex>
#include <string>
#include <thread>
#include "fx.h"
#include "instruments.h"
#include "wav.h"

namespace sifox {

struct Clip { std::shared_ptr<AudioFile> file; int64_t start = 0, offset = 0, len = 0; float gain = 1; int64_t fadeIn = 0, fadeOut = 0; };
struct TrackState {              // persists across song updates
    std::atomic<float> p[TP_COUNT];
    std::atomic<float> meter{0};
    TrackChain chain;
    TrackState() { for (int i = 0; i < TP_COUNT; i++) p[i].store(kTrackParams[i].def); }
};
struct TrackDef { int id = 0; std::shared_ptr<TrackState> st; std::vector<Clip> clips; bool mute = false, solo = false; };
struct Hit { int step, pad, vel, rolls; };
struct Note { int tick, len, note, vel; };        // 24 ticks per 16th step
struct Pattern { std::vector<Hit> hits; std::vector<Note> bass, lead; };
struct PadDef { SamplePtr sample; float gain = 1, pitch = 1, pan = 0; };
struct Channel { float gain = 1; bool mute = false, solo = false; };
enum { CH_DRUMS, CH_BASS, CH_LEAD };

struct Song {
    float bpm = 90, swing = 0;
    int patternBars = 2;
    std::vector<Pattern> patterns;
    std::vector<int> arrangement;                 // pattern index per slot, -1 = empty
    bool loopArrangement = true;
    PadDef pads[kPads];
    int bassInst = I_808, leadInst = I_EPIANO;
    Channel ch[3];
    std::vector<TrackDef> tracks;
    double samplesPerStep() const { return kSR * 60.0 / bpm / 4.0; }
    double barLen() const { return samplesPerStep() * 16; }
};

struct RenderStats { float lufs = -70, peak = 0; float low = 0, mid = 0, high = 0; };

class Engine {
public:
    explicit Engine(bool realtime);
    ~Engine();

    // ---- control thread
    void setSong(std::unique_ptr<Song> s);
    std::shared_ptr<TrackState> track(int id);    // creates on first use
    void removeTrack(int id);
    void setMaster(int i, float v) { if (i >= 0 && i < MP_COUNT) master[i].store(clampf(v, kMasterParams[i].lo, kMasterParams[i].hi)); }
    void play(int64_t from, bool record, int countInBars);
    void stop();
    void seek(int64_t pos) { if (!playing.load()) position.store(pos); else command({Cmd::SEEK, 0, 0, pos}); }
    void setLoop(bool on, int64_t a, int64_t b) { command({Cmd::LOOP, on ? 1 : 0, 0, a, b}); }
    void triggerPad(int pad, float vel) { command({Cmd::PAD, pad, vel}); }
    void previewNote(int ch, int note, float vel, bool on) { command({Cmd::NOTE, note, on ? vel : 0.f, ch}); }
    void previewFile(std::shared_ptr<AudioFile> f);
    void previewSample(int kit, int pad);
    void stopPreview() { command({Cmd::STOP_PREVIEW}); }
    void setMonitor(int trackId, bool on, bool fx);
    bool startRecordFile(const std::string& path);
    int64_t finishRecordFile();                    // frames written, or -1 on write error
    void startCalibration();
    int calibrationResult() const { return calResult.load(); }   // samples; -1 running, -2 not detected

    // ---- audio thread
    void process(const float* in, float* out, int n);  // mono in (may be null), stereo interleaved out

    // ---- offline
    bool render(int64_t from, int64_t to, const std::function<bool(const float*, int, float)>& sink, RenderStats* stats);

    std::atomic<bool> playing{false}, recording{false}, metronome{false};
    std::atomic<int64_t> position{0};
    std::atomic<float> master[MP_COUNT];
    std::atomic<float> inMeter{0}, outL{0}, outR{0}, inputGain{1.f};
    std::atomic<int> recordedFrames{0}, droppedFrames{0};
    std::atomic<float> chMeter[3] = {{0.f}, {0.f}, {0.f}};
    MasterChain masterChain;
    AutoTune* monitorTune() { return &monChain.at; }

private:
    struct Cmd { enum T { PLAY, STOP, SEEK, LOOP, PAD, NOTE, STOP_PREVIEW, SAMPLE, CAL } t; int a = 0; float f = 0; int64_t b = 0, c = 0; };
    static constexpr int QN = 256;
    Cmd queue[QN]; std::atomic<uint32_t> qr{0}, qw{0}; std::mutex cmdMutex;
    void command(const Cmd& c);
    void handle(const Cmd& c);
    void block(const float* in, float* L, float* R, int n);
    void sequence(int64_t pos, int n);
    void renderInstruments(int from, int to);
    void trigger(int pad, float vel);
    void readTrack(const TrackDef& t, int64_t pos, int lat, float* l, float* r, int n, bool& stereo);
    void resetChains();
    void writerLoop();

    bool rt;
    std::mutex songMutex; std::unique_ptr<Song> cur, pending; bool pendingNew = false;
    std::mutex trackMutex; std::map<int, std::shared_ptr<TrackState>> states;

    int64_t pos = 0, muteUntil = 0; int recState = 0; bool running = false;
    bool looping = false; int64_t loopA = 0, loopB = 0;
    struct DrumVoice { SamplePtr s; double p = 0; float gl = 0, gr = 0, rate = 1; int pad = -1; float fade = 1, fk = 1; bool preview = false; };
    DrumVoice dv[24]; Synth bass, lead;
    float dl[kBlock], dr[kBlock], bl[kBlock], br[kBlock], ll[kBlock], lr[kBlock];
    int clickLeft = 0; float clickPh = 0, clickF = 0;

    std::shared_ptr<AudioFile> prevFile, prevPending; std::mutex prevMutex; std::atomic<bool> prevNew{false}; int64_t prevPos = -1;

    TrackChain monChain; std::shared_ptr<TrackState> monState, monPending; std::mutex monMutex;
    std::atomic<bool> monNew{false}, monFx{true}, monOn{false};

    static constexpr int RECN = 1 << 18;
    std::vector<float> recRing; std::atomic<uint32_t> rr{0}, rw{0};
    std::atomic<bool> writerRun{false}; WavWriter recFile; std::thread writer;

    int calPos = -1; std::vector<float> calBuf; std::atomic<int> calResult{-2};
    std::atomic<bool> calReady{false};
    void finishCalibration();
public:
    void pollCalibration() { if (calReady.exchange(false)) finishCalibration(); }
};
}  // namespace sifox
