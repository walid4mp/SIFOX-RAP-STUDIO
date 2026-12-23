// Host-only device used by the JVM tests: runs the engine on a clocked thread and feeds the
// "microphone" with a synthetic tone. Never compiled into the APK.
#include <chrono>
#include <thread>
#include "device.h"

namespace sifox {
namespace {
class NullDevice : public AudioDevice {
public:
    ~NullDevice() override { stop(); }
    bool start(Engine* e, bool input) override {
        stop(); in = input; run = true;
        th = std::thread([this, e] {
            float x[256], o[512]; int64_t t = 0; auto next = std::chrono::steady_clock::now();
            while (run) {
                for (int i = 0; i < 256; i++) x[i] = 0.2f * std::sin(2 * kPi * 220.f * float((t + i) % kSR) / kSR);
                t += 256; e->process(in ? x : nullptr, o, 256);
                next += std::chrono::microseconds(5333); std::this_thread::sleep_until(next);
            }
        });
        return true;
    }
    void stop() override { run = false; if (th.joinable()) th.join(); }
    bool running() const override { return run; }
    bool hasInput() const override { return run && in; }
    int roundTripFrames() override { return 0; }
    int xruns() override { return 0; }
private:
    std::atomic<bool> run{false}; bool in = false; std::thread th;
};
}  // namespace
std::unique_ptr<AudioDevice> AudioDevice::create() { return std::make_unique<NullDevice>(); }
}  // namespace sifox
