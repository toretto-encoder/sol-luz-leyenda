#include "soleil/audio.h"

#include "soleil/memory_bus.h"
#include "soleil/state_stream.h"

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

    int32_t getTimerRemaining(uint32_t tnum) const {
        return tnum < 2 ? timerRemaining_[tnum] : -1;
    }

    void setTimerRemaining(uint32_t tnum, int32_t val) {
        if (tnum < 2) {
            timerRemaining_[tnum] = val;
        }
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
    soleilLightSfxSeq_ = 0U;
    soleilChargeSeq_ = 0U;

    muteBgmChannels_ = false;
    currentBgmId_ = 0;
    savedThorBgmId_ = 0;
    bgmChangeSeq_ = 0;
    bgmPaused_ = false;
    ymReg0_ = 0;
    ymReg1_ = 0;
    ymShadowReg_[0].fill(0);
    ymShadowReg_[1].fill(0);

    resetZ80Cpu();
    impl_->ymIntf.resetTimers();
    impl_->ym2612.reset();
    psg_.reset(z80ClockHz_);
    clearPcmBuffer();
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
    if (muteBgmChannels_ && (value & 0x90U) == 0x90U) {
        if (bgmDriverMode_ == BgmDriverMode::StoryOfThor) {
            const uint8_t ch = static_cast<uint8_t>((value >> 5) & 0x03U);
            const bool thorSfxPsgActive =
                (bus_ != nullptr) && ((bus_->workRam()[0x0529U] & 0x40U) != 0U);
            if (ch == 0U || ch == 1U || !thorSfxPsgActive) {
                value |= 0x0FU; // Silenciar volumen PSG de BGM en Thor (conserva SFX PSG)
            }
        } else if (bgmDriverMode_ == BgmDriverMode::LightCrusader) {
            // En el driver SMPS-68K de Light Crusader ($0673CE), $FFFFF80E == 0x00 indica
            // que se esta actualizando BGM (0x80 = SFX, 0x40 = Special SFX).
            const bool lcIsBgm = (bus_ != nullptr) && (bus_->workRam()[0xF80EU] == 0x00U);
            if (lcIsBgm) {
                value |= 0x0FU; // Silenciar volumen PSG de BGM (conserva 100% de SFX PSG)
            }
        }
    }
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

void AudioSubsystem::setBgmDriverMode(BgmDriverMode mode) {
    bgmDriverMode_ = mode;
    muteBgmChannels_ = false;
    currentBgmId_ = 0;
    savedThorBgmId_ = 0;
    bgmChangeSeq_ = 0;
    bgmPaused_ = false;
}

void AudioSubsystem::setMuteBgmChannels(bool muted) {
    if (bgmDriverMode_ == BgmDriverMode::Soleil) {
        if (muted && !muteBgmChannels_) {
            silenceSoleilBgmHardware();
        } else if (!muted && muteBgmChannels_) {
            restoreSoleilBgmHardware();
        }
    } else if (bgmDriverMode_ == BgmDriverMode::StoryOfThor) {
        if (muted && !muteBgmChannels_) {
            silenceThorBgmHardware();
        } else if (!muted && muteBgmChannels_) {
            restoreThorBgmHardware();
        }
    } else if (bgmDriverMode_ == BgmDriverMode::LightCrusader) {
        if (muted && !muteBgmChannels_) {
            silenceLightCrusaderBgmHardware();
        } else if (!muted && muteBgmChannels_) {
            restoreLightCrusaderBgmHardware();
        }
    }
    muteBgmChannels_ = muted;
}

BgmState AudioSubsystem::getBgmState() const {
    BgmState st{};
    st.trackId = currentBgmId_;
    st.changeSeq = bgmChangeSeq_;
    st.paused = bgmPaused_;
    st.fadeGain = 1.0f;

    if (bgmDriverMode_ == BgmDriverMode::Soleil && currentBgmId_ > 0) {
        // En el driver Z80 de Soleil (0x1EE000):
        // $15A3 != 0 indica fundido de salida activo (comandos 0xFC rapido / 0xFD lento)
        // $15A9 avanza de 0 a 12 (0x0C) hasta detener la musica en $039C.
        if (z80Ram_[0x15A3U] != 0U) {
            const int step = static_cast<int>(z80Ram_[0x15A9U]);
            st.fadeGain = std::clamp(1.0f - (static_cast<float>(step) / 12.0f), 0.0f, 1.0f);
        }
    } else if (bgmDriverMode_ == BgmDriverMode::StoryOfThor && currentBgmId_ > 0 && bus_ != nullptr) {
        // En el driver 68K de Ancient (0x060000):
        // $FF008E ($FF0022 + $6C) almacena la atenuacion activa de fundido (0 = 100 %, 0x7E = silencio)
        const int att = static_cast<int>(bus_->workRam()[0x008EU]);
        if (att > 0) {
            st.fadeGain = std::clamp(1.0f - (static_cast<float>(att) / 126.0f), 0.0f, 1.0f);
        }
    } else if (bgmDriverMode_ == BgmDriverMode::LightCrusader && currentBgmId_ > 0 && bus_ != nullptr) {
        // En el driver SMPS-68K de Light Crusader (0x0673CE):
        // $FFFFF807 == 0xFF indica pausa; $FFFFF804 cuenta regresiva de fundido (0x28 -> 0x00).
        st.paused = (bus_->workRam()[0xF807U] == 0xFFU);
        const int fadeStep = static_cast<int>(bus_->workRam()[0xF804U]);
        if (fadeStep > 0) {
            st.fadeGain = std::clamp(static_cast<float>(fadeStep) / 40.0f, 0.0f, 1.0f);
        }
    }
    return st;
}

void AudioSubsystem::triggerSoleilBgmCommand(uint8_t cmd) {
    if (bgmDriverMode_ != BgmDriverMode::Soleil || cmd == 0U) {
        return;
    }
    z80Ram_[0x1FFFU] = cmd;
    handleSoleilSoundCommand(cmd);
}

void AudioSubsystem::handleSoleilSoundCommand(uint8_t value) {
    if (value >= 0x01U && value <= 0x40U) {
        currentBgmId_ = static_cast<int>(value);
        bgmPaused_ = false;
        ++bgmChangeSeq_;
    } else if (value == 0xFEU) {
        currentBgmId_ = 0;
        bgmPaused_ = false;
        ++bgmChangeSeq_;
    } else if (value == 0xFFU) {
        bgmPaused_ = !bgmPaused_;
    } else if (value == 0x5FU) {
        // Soleil: carga de espada en curso (se dispara cada 8 frames hasta lanzar la espada)
        ++soleilChargeSeq_;
    } else if (value >= 0x41U && value <= 0xFCU) {
        // Si el jugador esta corriendo con el Guepardo ($FFB0E4 != 0 o $FFB0E8 != 0),
        // suprimir cualquier SFX ligero de carrera/polvo para evitar vibracion constante al esprintar.
        const bool cheetahSprinting = (bus_ != nullptr) &&
            ((bus_->workRam()[0xB0E4U] | bus_->workRam()[0xB0E5U] |
              bus_->workRam()[0xB0E8U] | bus_->workRam()[0xB0E9U]) != 0U);
        // Lista negra de SFX que NO deben vibrar en Soleil:
        // 0x54 saltar, 0x55 polvo/pasos de carrera rapida del Guepardo (0x009966..0x009A10, $FFB0EA),
        // 0x56 aterrizar al caer (0x009C3C), 0x60 tocar hierba, 0x47 monedas, 0x42 salto secundario,
        // 0x45/0x8F/0x91/0x92 movimiento periodico y polvo, 0x4B espada al aire, 0x72..0x78 texto/menu
        const bool mutedSfx = cheetahSprinting ||
                              (value == 0x54U || value == 0x55U || value == 0x56U ||
                               value == 0x60U || value == 0x47U || value == 0x42U ||
                               value == 0x45U || value == 0x4BU || value == 0x8FU ||
                               value == 0x91U || value == 0x92U ||
                               (value >= 0x72U && value <= 0x78U));
        if (!mutedSfx) {
            // Cubre romper cajas/objetos, cortar hierba (0x43), pasos en mapa mundial, habilidades y lanzar espada
            ++soleilLightSfxSeq_;
        }
    }
}

void AudioSubsystem::handleThorSoundCommand(uint16_t cmd) {
    if (bgmDriverMode_ != BgmDriverMode::StoryOfThor) {
        return;
    }
    const uint16_t hi = cmd & 0xFF00U;
    const uint16_t lo = cmd & 0x00FFU;
    if (cmd == 0x0000U) {
        currentBgmId_ = 0;
        savedThorBgmId_ = 0;
        bgmPaused_ = false;
        ++bgmChangeSeq_;
    } else if (cmd == 0x0008U) {
        // Restaurar la BGM anterior tras finalizar una fanfarria corta (0x0508 Item Get / 0x050D Magic Jewel)
        if (savedThorBgmId_ > 0) {
            currentBgmId_ = savedThorBgmId_;
            savedThorBgmId_ = 0;
            bgmPaused_ = false;
            ++bgmChangeSeq_;
        }
    } else if (hi == 0x0100U && lo <= 0x21U) {
        currentBgmId_ = static_cast<int>(cmd);
        bgmPaused_ = false;
        ++bgmChangeSeq_;
    } else if (hi == 0x0500U && lo <= 0x21U) {
        // Guardar la BGM actual y disparar la fanfarria corta (ej. 0x0508 -> 0x0108, 0x050D -> 0x010D)
        if (currentBgmId_ > 0) {
            savedThorBgmId_ = currentBgmId_;
        }
        currentBgmId_ = static_cast<int>(0x0100U | lo);
        bgmPaused_ = false;
        ++bgmChangeSeq_;
    }
}

void AudioSubsystem::handleLightCrusaderSoundCommand(uint8_t cmd) {
    if (bgmDriverMode_ != BgmDriverMode::LightCrusader) {
        return;
    }
    if (cmd >= 0x81U && cmd <= 0xA0U) {
        currentBgmId_ = static_cast<int>(cmd);
        bgmPaused_ = false;
        ++bgmChangeSeq_;
    } else if (cmd == 0x04U) {
        if (currentBgmId_ != 0) {
            currentBgmId_ = 0;
            bgmPaused_ = false;
            ++bgmChangeSeq_;
        }
    }
}

void AudioSubsystem::silenceSoleilBgmHardware() {
    // Silenciar canales FM de BGM sin tocar canales FM donde haya un SFX activo ($1543/$1563/$1583)
    for (uint8_t ch = 0; ch < 3; ++ch) {
        impl_->ym2612.write(0U, 0x28U);
        impl_->ym2612.write(1U, ch);
        for (uint8_t op = 0; op < 4; ++op) {
            impl_->ym2612.write(0U, static_cast<uint8_t>(0x40U + op * 4U + ch));
            impl_->ym2612.write(1U, 0x7FU);
        }
    }
    for (uint8_t ch = 0; ch < 3; ++ch) {
        const uint16_t sfxActiveAddr = static_cast<uint16_t>(0x1543U + ch * 0x20U);
        if (z80Ram_[sfxActiveAddr] == 0U) {
            impl_->ym2612.write(0U, 0x28U);
            impl_->ym2612.write(1U, static_cast<uint8_t>(0x04U + ch));
            for (uint8_t op = 0; op < 4; ++op) {
                impl_->ym2612.write(2U, static_cast<uint8_t>(0x40U + op * 4U + ch));
                impl_->ym2612.write(3U, 0x7FU);
            }
        }
    }
    // Silenciar canales PSG de BGM (canales 0 y 1); canales 2 y 3 son SFX
    psg_.write(0x9FU);
    psg_.write(0xBFU);
    // Restaurar punteros de registro del YM2612 para total transparencia con el Z80
    impl_->ym2612.write(0U, ymReg0_);
    impl_->ym2612.write(2U, ymReg1_);
}

void AudioSubsystem::restoreSoleilBgmHardware() {
    // Restaurar los niveles TL reales (0x40..0x4F) de los canales FM de BGM al volver a audio Original (MD),
    // ya que el driver Z80 de Soleil solo reescribe TL cuando cambia de instrumento o de cancion.
    for (uint8_t ch = 0; ch < 3; ++ch) {
        for (uint8_t op = 0; op < 4; ++op) {
            const uint8_t reg = static_cast<uint8_t>(0x40U + op * 4U + ch);
            impl_->ym2612.write(0U, reg);
            impl_->ym2612.write(1U, ymShadowReg_[0][reg]);
        }
    }
    for (uint8_t ch = 0; ch < 3; ++ch) {
        const uint16_t sfxActiveAddr = static_cast<uint16_t>(0x1543U + ch * 0x20U);
        if (z80Ram_[sfxActiveAddr] == 0U) {
            for (uint8_t op = 0; op < 4; ++op) {
                const uint8_t reg = static_cast<uint8_t>(0x40U + op * 4U + ch);
                impl_->ym2612.write(2U, reg);
                impl_->ym2612.write(3U, ymShadowReg_[1][reg]);
            }
        }
    }
    impl_->ym2612.write(0U, ymReg0_);
    impl_->ym2612.write(2U, ymReg1_);
}

void AudioSubsystem::silenceThorBgmHardware() {
    const bool thorSfxFmActive = (bus_ != nullptr) && ((bus_->workRam()[0x01B7U] & 0x40U) != 0U);
    const bool thorSfxPsgActive = (bus_ != nullptr) && ((bus_->workRam()[0x0529U] & 0x40U) != 0U);

    // Silenciar canales FM de BGM (FM0, FM1, FM3, FM4 y FM2 si no tiene SFX activo)
    for (uint8_t ch = 0; ch < 3; ++ch) {
        if (ch == 2U && thorSfxFmActive) {
            continue;
        }
        impl_->ym2612.write(0U, 0x28U);
        impl_->ym2612.write(1U, ch);
        for (uint8_t op = 0; op < 4; ++op) {
            impl_->ym2612.write(0U, static_cast<uint8_t>(0x40U + op * 4U + ch));
            impl_->ym2612.write(1U, 0x7FU);
        }
    }
    for (uint8_t ch = 0; ch < 2; ++ch) {
        impl_->ym2612.write(0U, 0x28U);
        impl_->ym2612.write(1U, static_cast<uint8_t>(0x04U + ch));
        for (uint8_t op = 0; op < 4; ++op) {
            impl_->ym2612.write(2U, static_cast<uint8_t>(0x40U + op * 4U + ch));
            impl_->ym2612.write(3U, 0x7FU);
        }
    }
    // Silenciar canales PSG de BGM (ch 0 y 1 siempre; ch 2 y ruido solo si no hay SFX PSG activo)
    psg_.write(0x9FU);
    psg_.write(0xBFU);
    if (!thorSfxPsgActive) {
        psg_.write(0xDFU);
        psg_.write(0xFFU);
    }
    impl_->ym2612.write(0U, ymReg0_);
    impl_->ym2612.write(2U, ymReg1_);
}

void AudioSubsystem::restoreThorBgmHardware() {
    const bool thorSfxFmActive = (bus_ != nullptr) && ((bus_->workRam()[0x01B7U] & 0x40U) != 0U);
    for (uint8_t ch = 0; ch < 3; ++ch) {
        if (ch == 2U && thorSfxFmActive) {
            continue;
        }
        for (uint8_t op = 0; op < 4; ++op) {
            const uint8_t reg = static_cast<uint8_t>(0x40U + op * 4U + ch);
            impl_->ym2612.write(0U, reg);
            impl_->ym2612.write(1U, ymShadowReg_[0][reg]);
        }
    }
    for (uint8_t ch = 0; ch < 2; ++ch) {
        for (uint8_t op = 0; op < 4; ++op) {
            const uint8_t reg = static_cast<uint8_t>(0x40U + op * 4U + ch);
            impl_->ym2612.write(2U, reg);
            impl_->ym2612.write(3U, ymShadowReg_[1][reg]);
        }
    }
    impl_->ym2612.write(0U, ymReg0_);
    impl_->ym2612.write(2U, ymReg1_);
}

void AudioSubsystem::silenceLightCrusaderBgmHardware() {
    // En el driver SMPS-68K de Light Crusader, los 6 canales FM de BGM residen en
    // $FFFFF870 + ch * $30 (ch = 0..5) y el bit 2 indica si un SFX esta usando ese canal.
    for (uint8_t ch = 0; ch < 6; ++ch) {
        const bool sfxOverride =
            (bus_ != nullptr) && ((bus_->workRam()[0xF870U + ch * 0x30U] & 0x04U) != 0U);
        if (sfxOverride) {
            continue;
        }
        const uint8_t bank = (ch < 3U) ? 0U : 1U;
        const uint8_t subCh = (ch < 3U) ? ch : static_cast<uint8_t>(ch - 3U);
        const uint8_t keyCh = (ch < 3U) ? ch : static_cast<uint8_t>(0x04U + subCh);
        impl_->ym2612.write(0U, 0x28U);
        impl_->ym2612.write(1U, keyCh);
        for (uint8_t op = 0; op < 4; ++op) {
            const uint8_t reg = static_cast<uint8_t>(0x40U + op * 4U + subCh);
            impl_->ym2612.write(bank * 2U, reg);
            impl_->ym2612.write(bank * 2U + 1U, 0x7FU);
        }
    }
    // Canales PSG de BGM en $FFFFF990 + ch * $30 (ch = 0..2)
    for (uint8_t ch = 0; ch < 3; ++ch) {
        const bool sfxOverride =
            (bus_ != nullptr) && ((bus_->workRam()[0xF990U + ch * 0x30U] & 0x04U) != 0U);
        if (!sfxOverride) {
            psg_.write(static_cast<uint8_t>(0x9FU | (ch << 5)));
        }
    }
    // Si no hay un SFX DAC activo (bit 7 de $1FFC/$1FFD == 0), detener cualquier muestra DAC de BGM
    // en curso y poner YM2612 0x2A en silencio neutro (0x80) para evitar petardeos en canciones FM=6.
    if ((z80Ram_[0x1FFCU] & 0x80U) == 0U && (z80Ram_[0x1FFDU] & 0x80U) == 0U) {
        z80Ram_[0x1FFDU] = 0x00U;
        impl_->ym2612.write(0U, 0x2AU);
        impl_->ym2612.write(1U, 0x80U);
    }
    impl_->ym2612.write(0U, ymReg0_);
    impl_->ym2612.write(2U, ymReg1_);
}

void AudioSubsystem::restoreLightCrusaderBgmHardware() {
    for (uint8_t ch = 0; ch < 6; ++ch) {
        const bool sfxOverride =
            (bus_ != nullptr) && ((bus_->workRam()[0xF870U + ch * 0x30U] & 0x04U) != 0U);
        if (sfxOverride) {
            continue;
        }
        const uint8_t bank = (ch < 3U) ? 0U : 1U;
        const uint8_t subCh = (ch < 3U) ? ch : static_cast<uint8_t>(ch - 3U);
        for (uint8_t op = 0; op < 4; ++op) {
            const uint8_t reg = static_cast<uint8_t>(0x40U + op * 4U + subCh);
            impl_->ym2612.write(bank * 2U, reg);
            impl_->ym2612.write(bank * 2U + 1U, ymShadowReg_[bank][reg]);
        }
    }
    impl_->ym2612.write(0U, ymReg0_);
    impl_->ym2612.write(2U, ymReg1_);
}

void AudioSubsystem::writeZ80Space8(uint32_t offset, uint8_t value) {
    const uint32_t addr = offset & 0xFFFFU;
    if (addr < 0x4000U) {
        const uint16_t ramAddr = static_cast<uint16_t>(addr & 0x1FFFU);
        // En Light Crusader, el 68K dispara percusiones DAC de BGM escribiendo los 8 registros
        // $A01FE6..$A01FFE y $A01FFD = 0x01 mientras $FFFFF80E == 0x00 (en SFX $F80E == 0x80).
        // Bloquear todo el bloque $1FE0..$1FFF durante BGM evita que los punteros de muestra del Z80
        // se corrompan a mitad de reproduccion (causa del petardeo en las 7 canciones FM=6).
        if (bgmDriverMode_ == BgmDriverMode::LightCrusader && muteBgmChannels_ &&
            ramAddr >= 0x1FE0U && ramAddr <= 0x1FFFU) {
            const bool lcIsBgm = (bus_ != nullptr) && (bus_->workRam()[0xF80EU] == 0x00U);
            if (lcIsBgm) {
                return;
            }
        }
        z80Ram_[ramAddr] = value;
        if (bgmDriverMode_ == BgmDriverMode::Soleil && ramAddr == 0x1FFFU && value != 0U) {
            handleSoleilSoundCommand(value);
        }
        return;
    }
    if (addr >= 0x4000U && addr < 0x6000U) {
        const uint32_t port = addr & 0x03U;
        if (port == 0U) {
            ymReg0_ = value;
        } else if (port == 2U) {
            ymReg1_ = value;
        } else {
            if (port == 1U) {
                ymShadowReg_[0][ymReg0_] = value;
            } else if (port == 3U) {
                ymShadowReg_[1][ymReg1_] = value;
            }
            if (bgmDriverMode_ == BgmDriverMode::LightCrusader && muteBgmChannels_) {
                const bool lcIsBgm = (bus_ != nullptr) && (bus_->workRam()[0xF80EU] == 0x00U);
                if (lcIsBgm) {
                    if (port == 1U) {
                        if (ymReg0_ == 0x28U) {
                            value &= 0x0FU; // Convertir Key-On de BGM en Key-Off
                        } else if ((ymReg0_ & 0xF0U) == 0x40U) {
                            value = 0x7FU; // Silenciar TL de BGM en banco 0
                        }
                    } else if (port == 3U) {
                        if ((ymReg1_ & 0xF0U) == 0x40U) {
                            value = 0x7FU; // Silenciar TL de BGM en banco 1
                        }
                    }
                }
            }
        }
        impl_->ym2612.write(port, value);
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
    const bool soleilMuteBgm =
        (bgmDriverMode_ == BgmDriverMode::Soleil) && muteBgmChannels_ && (z80Ram_[0x15A6U] == 0U);
    const bool thorMuteBgm =
        (bgmDriverMode_ == BgmDriverMode::StoryOfThor) && muteBgmChannels_;

    if (addr < 0x4000U) {
        const uint16_t ramAddr = addr & 0x1FFFU;
        // En Soleil, $1FF8 dispara muestras DAC (percusiones BGM si $15A6==0, efectos SFX si $15A6!=0)
        if (soleilMuteBgm && ramAddr == 0x1FF8U && value != 0U) {
            return;
        }
        z80Ram_[ramAddr] = value;
        if (bgmDriverMode_ == BgmDriverMode::Soleil && ramAddr == 0x1FFFU && value != 0U) {
            handleSoleilSoundCommand(value);
        }
        return;
    }
    if (addr < 0x6000U) {
        const uint32_t port = addr & 0x03U;
        if (port == 0U) {
            ymReg0_ = value;
        } else if (port == 2U) {
            ymReg1_ = value;
        } else {
            // Guardar siempre el valor real escrito por el Z80 antes de aplicar silenciado BGM
            if (port == 1U) {
                ymShadowReg_[0][ymReg0_] = value;
            } else if (port == 3U) {
                ymShadowReg_[1][ymReg1_] = value;
            }
            if (soleilMuteBgm) {
                if (port == 1U) {
                    if (ymReg0_ == 0x28U) {
                        value &= 0x0FU; // Convertir Key-On de BGM en Key-Off
                    } else if ((ymReg0_ & 0xF0U) == 0x40U) {
                        value = 0x7FU; // Silenciar volumen (TL) de BGM en banco 0
                    }
                } else if (port == 3U) {
                    if ((ymReg1_ & 0xF0U) == 0x40U) {
                        value = 0x7FU; // Silenciar volumen (TL) de BGM en banco 1
                    }
                }
            } else if (thorMuteBgm) {
                const bool thorSfxFmActive =
                    (bus_ != nullptr) && ((bus_->workRam()[0x01B7U] & 0x40U) != 0U);
                const bool thorSfxDacActive =
                    (bus_ != nullptr) && (bus_->workRam()[0x05C7U] != 0U);
                if (port == 1U) {
                    if (ymReg0_ == 0x28U) {
                        const uint8_t ch = value & 0x07U;
                        if (ch == 0U || ch == 1U || ch == 4U || ch == 5U || (ch == 2U && !thorSfxFmActive)) {
                            value &= 0x0FU; // Convertir Key-On de BGM en Key-Off (conserva FM2 SFX)
                        }
                    } else if ((ymReg0_ & 0xF0U) == 0x40U) {
                        const uint8_t ch = ymReg0_ & 0x03U;
                        if (ch == 0U || ch == 1U || (ch == 2U && !thorSfxFmActive)) {
                            value = 0x7FU; // Silenciar TL de BGM en banco 0 (conserva FM2 SFX)
                        }
                    } else if (ymReg0_ == 0x2AU && !thorSfxDacActive) {
                        value = 0x80U; // Silenciar percusiones DAC de BGM (conserva voces y golpes DAC SFX)
                    }
                } else if (port == 3U) {
                    if ((ymReg1_ & 0xF0U) == 0x40U) {
                        const uint8_t ch = ymReg1_ & 0x03U;
                        if (ch == 0U || ch == 1U) {
                            value = 0x7FU; // Silenciar TL de BGM en banco 1 (FM3/FM4)
                        }
                    }
                }
            } else if (bgmDriverMode_ == BgmDriverMode::LightCrusader && muteBgmChannels_ &&
                       port == 1U && ymReg0_ == 0x2AU) {
                // Silenciar cualquier muestra DAC residual de BGM en Light Crusader (conserva SFX DAC bit 7)
                const bool lcSfxDacActive =
                    ((z80Ram_[0x1FFCU] & 0x80U) != 0U) || ((z80Ram_[0x1FFDU] & 0x80U) != 0U);
                if (!lcSfxDacActive) {
                    value = 0x80U;
                }
            }
        }
        impl_->ym2612.write(port, value);
        return;
    }
    if (addr < 0x6100U) {
        z80Bank_ = ((z80Bank_ >> 1) | ((static_cast<uint32_t>(value) & 1U) << 8)) & 0x1FFU;
        return;
    }
    if (addr >= 0x7F00U && addr < 0x8000U) {
        if ((addr & 0x01U) == 0x01U) {
            if (soleilMuteBgm && (value & 0x90U) == 0x90U) {
                value |= 0x0FU; // Silenciar volumen PSG de BGM (conserva PSG SFX)
            }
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
        if (pcmCount_ + 2U <= kPcmRingCapacity) {
            pcmRing_[pcmWritePos_] = static_cast<int16_t>(mixL);
            pcmWritePos_ = (pcmWritePos_ + 1U) & kPcmRingMask;
            pcmRing_[pcmWritePos_] = static_cast<int16_t>(mixR);
            pcmWritePos_ = (pcmWritePos_ + 1U) & kPcmRingMask;
            pcmCount_ += 2U;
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
    if (outSamples == nullptr || maxSamples == 0 || pcmCount_ == 0) {
        return 0;
    }
    // Copiar siempre en pares estereo (L, R) en O(1) sin desplazamientos de memoria
    const size_t availablePairs = pcmCount_ / 2U;
    const size_t maxPairs = maxSamples / 2U;
    const size_t copySamples = std::min(availablePairs, maxPairs) * 2U;
    if (copySamples == 0) {
        return 0;
    }

    const size_t firstChunk = std::min(copySamples, kPcmRingCapacity - pcmReadPos_);
    std::memcpy(outSamples, pcmRing_.data() + pcmReadPos_, firstChunk * sizeof(int16_t));
    const size_t secondChunk = copySamples - firstChunk;
    if (secondChunk > 0) {
        std::memcpy(outSamples + firstChunk, pcmRing_.data(), secondChunk * sizeof(int16_t));
    }
    pcmReadPos_ = (pcmReadPos_ + copySamples) & kPcmRingMask;
    pcmCount_ -= copySamples;
    return copySamples;
}

void AudioSubsystem::clearPcmBuffer() {
    pcmReadPos_ = 0;
    pcmWritePos_ = 0;
    pcmCount_ = 0;
}

void AudioSubsystem::saveState(StateWriter& w) const {
    w.writeBytes(z80Ram_.data(), z80Ram_.size());
    w.writeBool(isPal_);
    w.writeBool(z80BusRequested_);
    w.writeBool(z80Reset_);
    w.writeU32(z80Bank_);

    w.writeDouble(ymCycleAccum_);
    w.writeDouble(resampleAccum_);
    w.writeI32(prevYmL_);
    w.writeI32(prevYmR_);
    w.writeI32(currYmL_);
    w.writeI32(currYmR_);

    w.writeI32(currentBgmId_);
    w.writeI32(savedThorBgmId_);
    w.writeBool(bgmPaused_);
    w.writeU8(ymReg0_);
    w.writeU8(ymReg1_);
    w.writeBytes(ymShadowReg_[0].data(), ymShadowReg_[0].size());
    w.writeBytes(ymShadowReg_[1].data(), ymShadowReg_[1].size());

    // Z80 CPU struct (guardamos tamano y restauramos callbacks al cargar)
    z80 cpuCopy = impl_->cpu;
    cpuCopy.userdata = nullptr;
    cpuCopy.read_byte = nullptr;
    cpuCopy.write_byte = nullptr;
    cpuCopy.port_in = nullptr;
    cpuCopy.port_out = nullptr;
    w.writeU32(static_cast<uint32_t>(sizeof(z80)));
    w.writeBytes(&cpuCopy, sizeof(z80));

    // YM2612 (ymfm) + timers
    w.writeI32(impl_->ymIntf.getTimerRemaining(0));
    w.writeI32(impl_->ymIntf.getTimerRemaining(1));
    std::vector<uint8_t> ymBlob;
    {
        ymfm::ymfm_saved_state ymState(ymBlob, true);
        impl_->ym2612.save_restore(ymState);
    }
    w.writeBlob(ymBlob);

    // PSG SN76489
    psg_.saveState(w);
}

bool AudioSubsystem::loadState(StateReader& r) {
    const bool keepMuteBgm = muteBgmChannels_;

    if (!r.readBytes(z80Ram_.data(), z80Ram_.size())) return false;
    bool pal = false;
    if (!r.readBool(pal)) return false;
    setClockMode(pal);

    if (!r.readBool(z80BusRequested_) || !r.readBool(z80Reset_) || !r.readU32(z80Bank_)) {
        return false;
    }
    if (!r.readDouble(ymCycleAccum_) || !r.readDouble(resampleAccum_) ||
        !r.readI32(prevYmL_) || !r.readI32(prevYmR_) ||
        !r.readI32(currYmL_) || !r.readI32(currYmR_)) {
        return false;
    }
    int32_t bgmId = 0;
    int32_t savedThorId = 0;
    if (!r.readI32(bgmId) || !r.readI32(savedThorId) || !r.readBool(bgmPaused_) ||
        !r.readU8(ymReg0_) || !r.readU8(ymReg1_)) {
        return false;
    }
    currentBgmId_ = bgmId;
    savedThorBgmId_ = savedThorId;

    if (!r.readBytes(ymShadowReg_[0].data(), ymShadowReg_[0].size()) ||
        !r.readBytes(ymShadowReg_[1].data(), ymShadowReg_[1].size())) {
        return false;
    }

    uint32_t z80Size = 0U;
    if (!r.readU32(z80Size) || z80Size != static_cast<uint32_t>(sizeof(z80))) {
        return false;
    }
    if (!r.readBytes(&impl_->cpu, sizeof(z80))) {
        return false;
    }
    impl_->cpu.userdata = this;
    impl_->cpu.read_byte = z80ReadCallback;
    impl_->cpu.write_byte = z80WriteCallback;
    impl_->cpu.port_in = z80PortInCallback;
    impl_->cpu.port_out = z80PortOutCallback;

    int32_t timer0 = -1;
    int32_t timer1 = -1;
    if (!r.readI32(timer0) || !r.readI32(timer1)) {
        return false;
    }
    std::vector<uint8_t> ymBlob;
    if (!r.readBlob(ymBlob)) {
        return false;
    }
    {
        ymfm::ymfm_saved_state ymState(ymBlob, false);
        impl_->ym2612.save_restore(ymState);
    }
    impl_->ymIntf.setTimerRemaining(0, timer0);
    impl_->ymIntf.setTimerRemaining(1, timer1);

    if (!psg_.loadState(r)) {
        return false;
    }

    clearPcmBuffer();
    ++bgmChangeSeq_;
    // Re-aplicar preferencia actual de BSO remasterizada/original del usuario
    muteBgmChannels_ = !keepMuteBgm;
    setMuteBgmChannels(keepMuteBgm);
    return true;
}

} // namespace soleil
