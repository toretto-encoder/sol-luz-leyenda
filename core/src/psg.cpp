#include "soleil/psg.h"
#include "soleil/state_stream.h"

namespace soleil {

namespace {

// Tabla logaritmica oficial del SN76489 (atenuacion de 2 dB por paso, nivel 15 = silencio)
constexpr int32_t kPsgVolumeTable[16] = {
    3200, 2542, 2019, 1604,
    1274, 1012,  804,  638,
     507,  403,  320,  254,
     202,  160,  127,    0
};

} // namespace

Psg::Psg() {
    reset(3546894.0);
}

void Psg::setClockHz(double clockHz) {
    clockHz_ = clockHz;
    if (lastOutputRateHz_ > 0.0) {
        ticksPerSample_ = (clockHz_ / 16.0) / lastOutputRateHz_;
    }
}

void Psg::reset(double clockHz) {
    setClockHz(clockHz);
    tickAccum_ = 0.0;
    toneRegs_.fill(0);
    volumeRegs_.fill(15); // Silencio inicial en los 4 canales
    counters_.fill(1);
    outputs_.fill(1);
    latchedChannel_ = 0;
    latchedVolume_ = false;
    lfsr_ = 0x8000;
}

void Psg::write(uint8_t value) {
    if ((value & 0x80U) != 0U) {
        latchedChannel_ = static_cast<uint8_t>((value >> 5) & 0x03U);
        latchedVolume_ = (value & 0x10U) != 0U;
        const uint8_t data = static_cast<uint8_t>(value & 0x0FU);

        if (latchedVolume_) {
            volumeRegs_[latchedChannel_] = data;
        } else if (latchedChannel_ == 3) {
            toneRegs_[3] = data & 0x07U;
            lfsr_ = 0x8000;
        } else {
            toneRegs_[latchedChannel_] = static_cast<uint16_t>((toneRegs_[latchedChannel_] & 0x03F0U) | data);
        }
    } else {
        const uint8_t data = static_cast<uint8_t>(value & 0x3FU);
        if (latchedVolume_) {
            volumeRegs_[latchedChannel_] = data & 0x0FU;
        } else if (latchedChannel_ == 3) {
            toneRegs_[3] = data & 0x07U;
            lfsr_ = 0x8000;
        } else {
            toneRegs_[latchedChannel_] =
                static_cast<uint16_t>((toneRegs_[latchedChannel_] & 0x000FU) | (static_cast<uint16_t>(data) << 4));
        }
    }
}

void Psg::stepTick() {
    // Canales de tono 0..2
    for (int ch = 0; ch < 3; ++ch) {
        --counters_[ch];
        if (counters_[ch] <= 0) {
            const uint16_t reload = toneRegs_[ch];
            if (reload <= 1) {
                counters_[ch] = 1;
                outputs_[ch] = 1;
            } else {
                counters_[ch] = static_cast<int>(reload);
                outputs_[ch] = -outputs_[ch];
            }
        }
    }

    // Canal de ruido 3
    --counters_[3];
    if (counters_[3] <= 0) {
        int reload = 16;
        switch (toneRegs_[3] & 0x03U) {
            case 0: reload = 0x10; break;
            case 1: reload = 0x20; break;
            case 2: reload = 0x40; break;
            case 3: reload = (toneRegs_[2] > 0) ? static_cast<int>(toneRegs_[2]) : 1; break;
            default: break;
        }
        counters_[3] = reload;
        outputs_[3] = -outputs_[3];

        if (outputs_[3] > 0) {
            const bool whiteNoise = (toneRegs_[3] & 0x04U) != 0U;
            uint16_t feedback = 0;
            if (whiteNoise) {
                // Taps oficiales de Sega Mega Drive: bits 0 y 3 (mascara 0x0009)
                feedback = static_cast<uint16_t>(((lfsr_ & 0x0001U) ^ ((lfsr_ >> 3) & 0x0001U)) & 1U);
            } else {
                feedback = static_cast<uint16_t>(lfsr_ & 0x0001U);
            }
            lfsr_ = static_cast<uint16_t>((lfsr_ >> 1) | (feedback << 15));
        }
    }
}

int32_t Psg::generateSample(double outputRateHz) {
    // El SN76489 divide su reloj de entrada por 16 internamente (tasa precalculada)
    if (outputRateHz != lastOutputRateHz_) {
        lastOutputRateHz_ = outputRateHz;
        ticksPerSample_ = (clockHz_ / 16.0) / outputRateHz;
    }
    tickAccum_ += ticksPerSample_;

    int32_t accum = 0;
    int count = 0;
    while (tickAccum_ >= 1.0) {
        stepTick();
        tickAccum_ -= 1.0;

        int32_t mix = 0;
        for (int ch = 0; ch < 3; ++ch) {
            mix += outputs_[ch] * kPsgVolumeTable[volumeRegs_[ch] & 0x0FU];
        }
        const int noiseOut = (lfsr_ & 1U) ? 1 : -1;
        mix += noiseOut * kPsgVolumeTable[volumeRegs_[3] & 0x0FU];

        accum += mix;
        ++count;
    }

    if (count > 0) {
        return accum / count;
    }

    int32_t mix = 0;
    for (int ch = 0; ch < 3; ++ch) {
        mix += outputs_[ch] * kPsgVolumeTable[volumeRegs_[ch] & 0x0FU];
    }
    const int noiseOut = (lfsr_ & 1U) ? 1 : -1;
    mix += noiseOut * kPsgVolumeTable[volumeRegs_[3] & 0x0FU];
    return mix;
}

void Psg::saveState(StateWriter& w) const {
    w.writeDouble(tickAccum_);
    for (int i = 0; i < 4; ++i) w.writeU16(toneRegs_[i]);
    for (int i = 0; i < 4; ++i) w.writeU8(volumeRegs_[i]);
    for (int i = 0; i < 4; ++i) w.writeI32(counters_[i]);
    for (int i = 0; i < 4; ++i) w.writeI32(outputs_[i]);
    w.writeU8(latchedChannel_);
    w.writeBool(latchedVolume_);
    w.writeU16(lfsr_);
}

bool Psg::loadState(StateReader& r) {
    if (!r.readDouble(tickAccum_)) return false;
    for (int i = 0; i < 4; ++i) {
        if (!r.readU16(toneRegs_[i])) return false;
    }
    for (int i = 0; i < 4; ++i) {
        if (!r.readU8(volumeRegs_[i])) return false;
    }
    for (int i = 0; i < 4; ++i) {
        int32_t c = 1;
        if (!r.readI32(c)) return false;
        counters_[i] = c;
    }
    for (int i = 0; i < 4; ++i) {
        int32_t o = 1;
        if (!r.readI32(o)) return false;
        outputs_[i] = (o >= 0) ? 1 : -1;
    }
    if (!r.readU8(latchedChannel_)) return false;
    latchedChannel_ &= 0x03U;
    if (!r.readBool(latchedVolume_)) return false;
    if (!r.readU16(lfsr_)) return false;
    return true;
}

} // namespace soleil
