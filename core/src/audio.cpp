#include "soleil/audio.h"

#include "soleil/memory_bus.h"

#include "ymfm_opn.h"

extern "C" {
#include "z80.h"
}

#include <algorithm>
#include <cstring>

namespace soleil {

namespace {

class MdYmInterface : public ymfm::ymfm_interface {
public:
    void resetTimers() {
        timerRemaining_[0] = -1;
        timerRemaining_[1] = -1;
    }

    void ymfm_set_timer(uint32_t tnum, int32_t duration_in_clocks) override {
        if (tnum < 2) {
            timerRemaining_[tnum] = duration_in_clocks;
        }
    }

    void advanceClocks(int32_t masterClocks) {
        for (uint32_t t = 0; t < 2; ++t) {
            if (timerRemaining_[t] >= 0) {
                timerRemaining_[t] -= masterClocks;
                if (timerRemaining_[t] <= 0) {
                    timerRemaining_[t] = -1;
                    if (m_engine != nullptr) {
                        m_engine->engine_timer_expired(t);
                    }
                }
            }
        }
    }

private:
    int32_t timerRemaining_[2]{-1, -1};
};

uint8_t z80ReadCallback(void* userdata, uint16_t addr) {
    auto* audio = static_cast<AudioSubsystem*>(userdata);
    return audio != nullptr ? audio->z80ReadByte(addr) : 0xFF;
}

void z80WriteCallback(void* userdata, uint16_t addr, uint8_t value) {
    auto* audio = static_cast<AudioSubsystem*>(userdata);
    if (audio != nullptr) {
        audio->z80WriteByte(addr, value);
    }
}

uint8_t z80PortInCallback(z80* const, uint8_t) {
    return 0xFF;
}

void z80PortOutCallback(z80* const, uint8_t, uint8_t) {
}

} // namespace

struct AudioSubsystem::Impl {
    z80 cpu{};
    MdYmInterface ymIntf;
    ymfm::ym2612 ym2612;

    Impl() : ym2612(ymIntf) {}
};

AudioSubsystem::AudioSubsystem() : impl_(std::make_unique<Impl>()) {
    pcmQueue_.reserve(8192);
    reset(true);
}

AudioSubsystem::~AudioSubsystem() = default;

void AudioSubsystem::attachBus(MemoryBus* bus) {
    bus_ = bus;
}

void AudioSubsystem::resetZ80Cpu() {
    z80_init(&impl_->cpu);
    impl_->cpu.userdata = this;
    impl_->cpu.read_byte = z80ReadCallback;
    impl_->cpu.write_byte = z80WriteCallback;
    impl_->cpu.port_in = z80PortInCallback;
    impl_->cpu.port_out = z80PortOutCallback;
}

void AudioSubsystem::setClockMode(bool isPal) {
    isPal_ = isPal;
    masterClockHz_ = isPal ? 7600489.0 : 7670454.0;
    z80ClockHz_ = isPal ? 3546894.0 : 3579545.0;
    ymNativeRateHz_ = static_cast<double>(impl_->ym2612.sample_rate(static_cast<uint32_t>(masterClockHz_)));
    z80CyclesPerYmSample_ = z80ClockHz_ / ymNativeRateHz_;
    resampleRatio_ = static_cast<double>(kOutputSampleRate) / ymNativeRateHz_;
    invResampleRatio_ = ymNativeRateHz_ / static_cast<double>(kOutputSampleRate);
    psg_.setClockHz(z80ClockHz_);
}

void AudioSubsystem::reset(bool isPal) {
    setClockMode(isPal);

    z80Ram_.fill(0);
    z80BusRequested_ = false;
    z80Reset_ = true;
    z80Bank_ = 0;

    ymCycleAccum_ = 0.0;
    resampleAccum_ = 0.0;
    prevYmL_ = 0;
    prevYmR_ = 0;
    currYmL_ = 0;
    currYmR_ = 0;

    resetZ80Cpu();
    impl_->ymIntf.resetTimers();
    impl_->ym2612.reset();
    psg_.reset(z80ClockHz_);
    pcmQueue_.clear();
}

void AudioSubsystem::setZ80BusRequest(bool requested) {
    z80BusRequested_ = requested;
}

bool AudioSubsystem::isZ80BusGranted() const {
    return z80BusRequested_ && !z80Reset_;
}

void AudioSubsystem::setZ80Reset(bool inReset) {
    const bool wasReset = z80Reset_;
    z80Reset_ = inReset;
    if (inReset) {
        z80Bank_ = 0;
        resetZ80Cpu();
        impl_->ymIntf.resetTimers();
        impl_->ym2612.reset();
    } else if (wasReset) {
        resetZ80Cpu();
    }
}

void AudioSubsystem::writePsg(uint8_t value) {
    psg_.write(value);
}

uint8_t AudioSubsystem::readZ80Space8(uint32_t offset) const {
    const uint32_t addr = offset & 0xFFFFU;
    if (addr < 0x4000U) {
        return z80Ram_[addr & 0x1FFFU];
    }
    if (addr >= 0x4000U && addr < 0x6000U) {
        return impl_->ym2612.read(addr & 0x03U);
    }
    return 0xFF;
}

void AudioSubsystem::writeZ80Space8(uint32_t offset, uint8_t value) {
    const uint32_t addr = offset & 0xFFFFU;
    if (addr < 0x4000U) {
        z80Ram_[addr & 0x1FFFU] = value;
        return;
    }
    if (addr >= 0x4000U && addr < 0x6000U) {
        impl_->ym2612.write(addr & 0x03U, value);
        return;
    }
    if (addr >= 0x6000U && addr < 0x6100U) {
        z80Bank_ = ((z80Bank_ >> 1) | ((static_cast<uint32_t>(value) & 1U) << 8)) & 0x1FFU;
        return;
    }
    if (addr >= 0x7F00U && addr < 0x8000U) {
        if ((addr & 0x01U) == 0x01U) {
            psg_.write(value);
        }
        return;
    }
}

uint8_t AudioSubsystem::z80ReadByte(uint16_t addr) {
    if (addr < 0x4000U) {
        return z80Ram_[addr & 0x1FFFU];
    }
    if (addr < 0x6000U) {
        return impl_->ym2612.read(addr & 0x03U);
    }
    if (addr >= 0x8000U && bus_ != nullptr) {
        const uint32_t m68kAddr = (z80Bank_ << 15) | static_cast<uint32_t>(addr & 0x7FFFU);
        return bus_->read8(m68kAddr);
    }
    return 0xFF;
}

void AudioSubsystem::z80WriteByte(uint16_t addr, uint8_t value) {
    if (addr < 0x4000U) {
        z80Ram_[addr & 0x1FFFU] = value;
        return;
    }
    if (addr < 0x6000U) {
        impl_->ym2612.write(addr & 0x03U, value);
        return;
    }
    if (addr < 0x6100U) {
        z80Bank_ = ((z80Bank_ >> 1) | ((static_cast<uint32_t>(value) & 1U) << 8)) & 0x1FFU;
        return;
    }
    if (addr >= 0x7F00U && addr < 0x8000U) {
        if ((addr & 0x01U) == 0x01U) {
            psg_.write(value);
        }
        return;
    }
    if (addr >= 0x8000U && bus_ != nullptr) {
        const uint32_t m68kAddr = (z80Bank_ << 15) | static_cast<uint32_t>(addr & 0x7FFFU);
        bus_->write8(m68kAddr, value);
    }
}

void AudioSubsystem::triggerVBlankInterrupt() {
    if (!z80Reset_ && !z80BusRequested_) {
        z80_gen_int(&impl_->cpu, 0xFF);
    }
}

void AudioSubsystem::stepZ80Cycles(int cycles) {
    if (z80Reset_ || z80BusRequested_ || cycles <= 0) {
        return;
    }
    const auto startCyc = impl_->cpu.cyc;
    const auto targetCyc = startCyc + static_cast<decltype(startCyc)>(cycles);
    while (impl_->cpu.cyc < targetCyc) {
        z80_step(&impl_->cpu);
    }
}

void AudioSubsystem::generateYmAndMixSample() {
    prevYmL_ = currYmL_;
    prevYmR_ = currYmR_;

    // 1 muestra nativa del YM2612 equivale a 144 ciclos del reloj maestro (7.60 MHz)
    impl_->ymIntf.advanceClocks(144);
    ymfm::ym2612::output_data out{};
    impl_->ym2612.generate(&out);
    currYmL_ = out.data[0];
    currYmR_ = out.data[1];

    // Remuestreo lineal desde tasa nativa (~52.78 kHz) a 44100 Hz estereo
    resampleAccum_ += resampleRatio_;

    while (resampleAccum_ >= 1.0) {
        resampleAccum_ -= 1.0;
        const double frac = 1.0 - (resampleAccum_ * invResampleRatio_);
        const double t = std::clamp(frac, 0.0, 1.0);

        const int32_t ymL = static_cast<int32_t>(prevYmL_ + (currYmL_ - prevYmL_) * t);
        const int32_t ymR = static_cast<int32_t>(prevYmR_ + (currYmR_ - prevYmR_) * t);
        const int32_t psgSample = psg_.generateSample(static_cast<double>(kOutputSampleRate));

        // Mezcla equilibrada FM (YM2612) + PSG (SN76489) evitando saturacion
        const int32_t mixL = std::clamp((ymL * 3) / 4 + psgSample, -32768, 32767);
        const int32_t mixR = std::clamp((ymR * 3) / 4 + psgSample, -32768, 32767);

        // Limite de seguridad para no acumular latencia infinita si Android pausa
        if (pcmQueue_.size() < 16384U) {
            pcmQueue_.push_back(static_cast<int16_t>(mixL));
            pcmQueue_.push_back(static_cast<int16_t>(mixR));
        }
    }
}

void AudioSubsystem::stepScanline(int z80Cycles) {
    // Intercalamos ejecucion del Z80 con cada muestra del YM2612 (~67 ciclos Z80/muestra)
    // para que las percusiones y voces DAC PCM suenen limpias y sincronizadas.
    const double z80CyclesPerYmSample = z80CyclesPerYmSample_;
    int remaining = z80Cycles;

    while (remaining > 0) {
        const int needed = std::max(1, static_cast<int>(z80CyclesPerYmSample - ymCycleAccum_ + 0.5));
        const int chunk = std::min(remaining, needed);
        stepZ80Cycles(chunk);
        remaining -= chunk;
        ymCycleAccum_ += static_cast<double>(chunk);

        while (ymCycleAccum_ >= z80CyclesPerYmSample) {
            ymCycleAccum_ -= z80CyclesPerYmSample;
            generateYmAndMixSample();
        }
    }
}

size_t AudioSubsystem::drainPcm(int16_t* outSamples, size_t maxSamples) {
    if (outSamples == nullptr || maxSamples == 0 || pcmQueue_.empty()) {
        return 0;
    }
    // Copiar siempre en pares estereo (L, R)
    const size_t availablePairs = pcmQueue_.size() / 2U;
    const size_t maxPairs = maxSamples / 2U;
    const size_t copySamples = std::min(availablePairs, maxPairs) * 2U;
    if (copySamples == 0) {
        return 0;
    }

    std::memcpy(outSamples, pcmQueue_.data(), copySamples * sizeof(int16_t));
    if (copySamples >= pcmQueue_.size()) {
        pcmQueue_.clear();
    } else {
        pcmQueue_.erase(pcmQueue_.begin(), pcmQueue_.begin() + static_cast<std::ptrdiff_t>(copySamples));
    }
    return copySamples;
}

void AudioSubsystem::clearPcmBuffer() {
    pcmQueue_.clear();
}

} // namespace soleil
