#pragma once

#include "soleil/psg.h"

#include <array>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <vector>

namespace soleil {

class MemoryBus;
class StateWriter;
class StateReader;

enum class BgmDriverMode : int {
    None = 0,
    Soleil = 1,
    StoryOfThor = 2,
    LightCrusader = 3
};

struct BgmState {
    int trackId{0};
    uint32_t changeSeq{0};
    bool paused{false};
    float fadeGain{1.0f};
};

// Subsistema de audio completo de Sega Mega Drive:
// - CPU Zilog Z80 (3.55 MHz PAL / 3.58 MHz NTSC) + 8 KB Z80 RAM + registro de banco 68K
// - Sintetizador FM Yamaha YM2612 (ymfm, licencia BSD-3-Clause) con DAC PCM y timers A/B
// - PSG SN76489 (3 canales de tono + ruido)
// Genera audio estereo PCM a 44100 Hz sincronizado linea a linea.
class AudioSubsystem {
public:
    static constexpr int kOutputSampleRate = 44100;

    AudioSubsystem();
    ~AudioSubsystem();

    void attachBus(MemoryBus* bus);
    void reset(bool isPal);
    void setClockMode(bool isPal);
    double z80ClockHz() const { return z80ClockHz_; }

    // Accesos desde el bus del 68000 (0xA00000-0xA0FFFF, 0xA11100, 0xA11200, 0xC00011)
    uint8_t readZ80Space8(uint32_t offset) const;
    void writeZ80Space8(uint32_t offset, uint8_t value);

    void setZ80BusRequest(bool requested);
    bool isZ80BusGranted() const;
    void setZ80Reset(bool inReset);

    void writePsg(uint8_t value);

    // Sincronizacion con el bucle de fotograma del motor
    void triggerVBlankInterrupt();
    void stepScanline(int z80Cycles);

    // Extrae las muestras estereo intercaladas (L, R) acumuladas para Android AudioTrack
    size_t drainPcm(int16_t* outSamples, size_t maxSamples);
    void clearPcmBuffer();

    // Soporte de BSO alternativa en modo hibrido (silencia solo canales de musica BGM y conserva SFX)
    void setBgmDriverMode(BgmDriverMode mode);
    void setMuteBgmChannels(bool muted);
    bool isMuteBgmChannels() const { return muteBgmChannels_; }
    BgmState getBgmState() const;
    void triggerSoleilBgmCommand(uint8_t cmd);
    void handleThorSoundCommand(uint16_t cmd);
    void handleLightCrusaderSoundCommand(uint8_t cmd);
    uint32_t soleilLightSfxSeq() const { return soleilLightSfxSeq_; }
    uint32_t soleilChargeSeq() const { return soleilChargeSeq_; }

    // Metodos internos usados por los callbacks de memoria del Z80
    uint8_t z80ReadByte(uint16_t addr);
    void z80WriteByte(uint16_t addr, uint8_t value);

    void saveState(StateWriter& w) const;
    bool loadState(StateReader& r);

private:
    void resetZ80Cpu();
    void stepZ80Cycles(int cycles);
    void generateYmAndMixSample();
    void handleSoleilSoundCommand(uint8_t value);
    void silenceSoleilBgmHardware();
    void restoreSoleilBgmHardware();
    void silenceThorBgmHardware();
    void restoreThorBgmHardware();
    void silenceLightCrusaderBgmHardware();
    void restoreLightCrusaderBgmHardware();

    struct Impl;
    std::unique_ptr<Impl> impl_;

    MemoryBus* bus_{nullptr};
    std::array<uint8_t, 8192> z80Ram_{};
    Psg psg_;

    bool isPal_{true};
    bool z80BusRequested_{false};
    bool z80Reset_{true};
    uint32_t z80Bank_{0};

    double masterClockHz_{7600489.0};
    double z80ClockHz_{3546894.0};
    double ymNativeRateHz_{52781.17};
    double z80CyclesPerYmSample_{3546894.0 / 52781.17};
    double resampleRatio_{static_cast<double>(kOutputSampleRate) / 52781.17};
    double invResampleRatio_{52781.17 / static_cast<double>(kOutputSampleRate)};
    double ymCycleAccum_{0.0};
    double resampleAccum_{0.0};

    int32_t prevYmL_{0};
    int32_t prevYmR_{0};
    int32_t currYmL_{0};
    int32_t currYmR_{0};

    BgmDriverMode bgmDriverMode_{BgmDriverMode::None};
    bool muteBgmChannels_{false};
    int currentBgmId_{0};
    int savedThorBgmId_{0};
    uint32_t bgmChangeSeq_{0};
    bool bgmPaused_{false};
    uint8_t ymReg0_{0};
    uint8_t ymReg1_{0};
    std::array<std::array<uint8_t, 256>, 2> ymShadowReg_{};

    uint32_t soleilLightSfxSeq_{0};
    uint32_t soleilChargeSeq_{0};

    static constexpr size_t kPcmRingCapacity = 16384U;
    static constexpr size_t kPcmRingMask = kPcmRingCapacity - 1U;
    std::array<int16_t, kPcmRingCapacity> pcmRing_{};
    size_t pcmReadPos_{0};
    size_t pcmWritePos_{0};
    size_t pcmCount_{0};
};

} // namespace soleil
