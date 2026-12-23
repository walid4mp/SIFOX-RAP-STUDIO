// Offline tools working on WAV files: analysis, pitch editing, time-stretching, conversion.
#pragma once
#include <functional>
#include <string>
#include <vector>
#include "engine.h"

namespace sifox {
std::vector<float> computePeaks(const AudioFile& f, int samplesPerPeak);

struct VocalStats { float noiseDb, voiceDb, peakDb, sibilanceDb, mudDb, rumbleDb, airDb, medianHz, voiced; };
VocalStats analyseVocal(const AudioFile& f, int64_t off, int64_t len);

struct PitchNote { int64_t start, end; float midi; };
struct PitchReport { std::vector<float> contour; /* midi per 256 samples, 0 = unvoiced */ std::vector<PitchNote> notes; };
PitchReport analysePitch(const AudioFile& f, int64_t off, int64_t len);
struct PitchEdit { int64_t start, end; float midi, shift, flatten; };
bool renderPitchEdit(const AudioFile& f, int64_t off, int64_t len, const std::vector<PitchEdit>& e, const std::string& out);

// Mixes clips into one new file (merge / consolidate).
bool renderClips(const std::vector<Clip>& clips, int64_t from, int64_t to, const std::string& out);

float detectBpm(const AudioFile& f, int64_t off, int64_t len);                 // 0 when no clear pulse
int64_t alignToGrid(const AudioFile& f, int64_t off, int64_t len, int64_t start, float bpm);  // shift in samples
bool timeStretch(const AudioFile& f, int64_t off, int64_t len, double speed, const std::string& out);

// Raw interleaved PCM (16-bit or float) at any rate -> 48 kHz float WAV.
bool convertPcm(const std::string& raw, int rate, int channels, bool isFloat, const std::string& out);

enum Format { WAV16, WAV24, WAV32F, MP3 };
bool exportMix(Engine& e, int64_t from, int64_t to, const std::string& path, Format fmt, int kbps,
               const std::string& title, const std::string& artist, const std::function<bool(float)>& progress, RenderStats* st);
}  // namespace sifox
