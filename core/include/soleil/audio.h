#pragma once

#include <cstdint>

namespace soleil {

// Interfaz modular de audio (YM2612 FM + SN76489 PSG + puente Z80) para Fase 3.
class AudioEngine {
public:
    virtual ~AudioEngine() = default;
    virtual void reset(int sampleRateHz) = 0;
    virtual void renderSamples(int16_t* stereoOut, int frameCount) = 0;
};

} // namespace soleil
