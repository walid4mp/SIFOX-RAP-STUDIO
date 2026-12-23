// Audio device abstraction: Oboe on Android, a clocked null device for host tests.
#pragma once
#include <memory>
#include "engine.h"

namespace sifox {
struct AudioDevice {
    virtual ~AudioDevice() = default;
    virtual bool start(Engine* e, bool input) = 0;    // (re)opens the streams
    virtual void stop() = 0;
    virtual bool running() const = 0;
    virtual bool hasInput() const = 0;
    virtual int roundTripFrames() = 0;                // estimate from stream timestamps
    virtual int xruns() = 0;
    static std::unique_ptr<AudioDevice> create();
};
}  // namespace sifox
