#include <oboe/Oboe.h>
#include "device.h"

namespace sifox {
namespace {
class OboeDevice : public AudioDevice, public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    ~OboeDevice() override { stop(); }
    bool start(Engine* e, bool input) override {
        stop();
        eng = e; lost = false;
        oboe::AudioStreamBuilder b;
        b.setDirection(oboe::Direction::Output)->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)->setFormat(oboe::AudioFormat::Float)
            ->setFormatConversionAllowed(true)->setChannelConversionAllowed(true)
            ->setSampleRate(kSR)->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::High)
            ->setChannelCount(2)->setUsage(oboe::Usage::Media)->setContentType(oboe::ContentType::Music)
            ->setDataCallback(this)->setErrorCallback(this);
        if (b.openStream(out) != oboe::Result::OK) { out.reset(); return false; }
        // several bursts of head-room: a mixing session matters more than the last few ms
        out->setBufferSizeInFrames(out->getFramesPerBurst() * (input ? 2 : 4));
        if (input) {
            oboe::AudioStreamBuilder i;
            i.setDirection(oboe::Direction::Input)->setPerformanceMode(oboe::PerformanceMode::LowLatency)
                ->setSharingMode(oboe::SharingMode::Exclusive)->setFormat(oboe::AudioFormat::Float)
                ->setFormatConversionAllowed(true)->setChannelConversionAllowed(true)
                ->setSampleRate(kSR)->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::High)
                ->setChannelCount(1)
                // no AGC, noise suppression or echo cancelling from the phone: record the raw voice
                ->setInputPreset(oboe::InputPreset::VoicePerformance)->setErrorCallback(this)
                ->setBufferCapacityInFrames(8192);
            if (i.openStream(in) != oboe::Result::OK) in.reset();
        }
        drain = 20; settle = 100; base = 1 << 30; late = 0;
        if (in && in->requestStart() != oboe::Result::OK) { in->close(); in.reset(); }
        if (out->requestStart() != oboe::Result::OK) { stop(); return false; }
        return !input || in != nullptr;
    }
    void stop() override {
        if (out) { out->stop(); out->close(); out.reset(); }
        if (in) { in->stop(); in->close(); in.reset(); }
    }
    bool running() const override { return out != nullptr && !lost; }
    bool hasInput() const override { return in != nullptr && !lost; }
    int roundTripFrames() override {
        double ms = 0;
        if (out) { auto r = out->calculateLatencyMillis(); ms += r ? r.value() : out->getBufferSizeInFrames() * 1000.0 / kSR + 10; }
        if (in) { auto r = in->calculateLatencyMillis(); ms += r ? r.value() : in->getFramesPerBurst() * 1000.0 / kSR + 10; }
        return int(std::min(std::max(ms, 0.0), 500.0) * kSR / 1000);
    }
    int xruns() override { if (!out) return 0; auto r = out->getXRunCount(); return r ? r.value() : 0; }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream*, void* data, int32_t n) override {
        auto* o = static_cast<float*>(data);
        int done = 0;
        while (done < n) {
            const int k = std::min(n - done, 1024);
            const float* src = nullptr;
            if (in) {
                if (drain > 0) {   // start with an empty input queue so its delay stays minimal
                    drain--;
                    while (true) { auto r = in->read(buf, 1024, 0); if (!r || r.value() < 1024) break; }
                    std::memset(buf, 0, sizeof(float) * k);
                } else {
                    trimBacklog(k);
                    auto r = in->read(buf, k, 0);
                    const int got = r ? r.value() : 0;
                    if (got < k) std::memset(buf + got, 0, sizeof(float) * (k - got));
                }
                src = buf;
            }
            eng->process(src, o + 2 * done, k);
            done += k;
        }
        return oboe::DataCallbackResult::Continue;
    }
    void onErrorAfterClose(oboe::AudioStream*, oboe::Result) override { lost = true; }   // e.g. headset unplugged; Kotlin reopens
private:
    // After an output drop-out the input queue stays longer than before, which would shift the rest
    // of a take. Remember the normal queue length and throw the surplus away when it persists.
    void trimBacklog(int need) {
        auto a = in->getAvailableFrames();
        if (!a) return;
        const int q = a.value() - need;
        if (settle > 0) { settle--; base = std::min(base, std::max(q, 0)); return; }
        late = q > base + in->getFramesPerBurst() + 480 ? late + 1 : 0;
        if (late < 16) return;
        late = 0;
        for (int left = q - base; left > 0;) { auto r = in->read(buf, std::min(left, 1024), 0); if (!r || r.value() <= 0) break; left -= r.value(); }
    }
    std::shared_ptr<oboe::AudioStream> out, in;
    Engine* eng = nullptr;
    std::atomic<bool> lost{false};
    int drain = 0, settle = 0, base = 0, late = 0;
    float buf[1024];
};
}  // namespace
std::unique_ptr<AudioDevice> AudioDevice::create() { return std::make_unique<OboeDevice>(); }
}  // namespace sifox
