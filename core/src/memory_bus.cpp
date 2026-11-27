#include "soleil/memory_bus.h"

#include "soleil/audio.h"

#include <algorithm>

namespace soleil {

MemoryBus::MemoryBus() {
    sram_.fill(0xFF);
    reset(false);
}

void MemoryBus::attachRom(const RomImage* rom) {
    rom_ = rom;
}

void MemoryBus::attachVdp(Vdp* vdp) {
    vdp_ = vdp;
}

void MemoryBus::attachAudio(AudioSubsystem* audio) {
    audio_ = audio;
}

void MemoryBus::reset(bool clearSram) {
    workRam_.fill(0);
    if (clearSram) {
        sram_.fill(0xFF);
        sramDirty_ = false;
    }
    sramEnabled_ = true;
    sramWritable_ = true;
    tmssRegister_ = 0;

    // En arranque en frio los registros de control I/O ($A10008-$A1000D) deben ser 0x00
    // para que Soleil ejecute la inicializacion completa del sistema.
    ioData1_ = 0x7F;
    ioData2_ = 0x7F;
    ioDataExt_ = 0x7F;
    ioCtrl1_ = 0x00;
    ioCtrl2_ = 0x00;
    ioCtrlExt_ = 0x00;
    pad1Buttons_ = 0;
}

void MemoryBus::setPad1State(uint8_t buttonsMask) {
    pad1Buttons_ = buttonsMask;
}

const std::array<uint8_t, 65536>& MemoryBus::workRam() const {
    return workRam_;
}

const std::array<uint8_t, 8192>& MemoryBus::sram() const {
    return sram_;
}

void MemoryBus::loadSram(const uint8_t* data, size_t size) {
    sram_.fill(0xFF);
    if (data != nullptr && size > 0) {
        const size_t copyLen = std::min(size, sram_.size());
        std::copy_n(data, copyLen, sram_.begin());
    }
    sramDirty_ = false;
}

bool MemoryBus::isSramDirty() const {
    return sramDirty_;
}

void MemoryBus::clearSramDirty() {
    sramDirty_ = false;
}

uint8_t MemoryBus::readControllerPort1() const {
    // Mando estandar de 3 botones de Mega Drive (activo en bajo: 0 = pulsado)
    // pad1Buttons_: bit0=Up, bit1=Down, bit2=Left, bit3=Right, bit4=B, bit5=C, bit6=A, bit7=Start
    const bool thHigh = (ioData1_ & 0x40U) != 0U;
    uint8_t out = 0x3FU;

    if (thHigh) {
        if (pad1Buttons_ & 0x01U) out &= ~0x01U; // Up
        if (pad1Buttons_ & 0x02U) out &= ~0x02U; // Down
        if (pad1Buttons_ & 0x04U) out &= ~0x04U; // Left
        if (pad1Buttons_ & 0x08U) out &= ~0x08U; // Right
        if (pad1Buttons_ & 0x10U) out &= ~0x10U; // B
        if (pad1Buttons_ & 0x20U) out &= ~0x20U; // C
        out |= 0x40U;
    } else {
        if (pad1Buttons_ & 0x01U) out &= ~0x01U; // Up
        if (pad1Buttons_ & 0x02U) out &= ~0x02U; // Down
        out &= ~0x0CU;                           // Bits 2 y 3 en 0 identifican mando de 3 botones
        if (pad1Buttons_ & 0x40U) out &= ~0x10U; // A
        if (pad1Buttons_ & 0x80U) out &= ~0x20U; // Start
    }
    return static_cast<uint8_t>((out & ~ioCtrl1_) | (ioData1_ & ioCtrl1_));
}

uint8_t MemoryBus::read8(uint32_t address) const {
    const uint32_t addr = address & 0x00FFFFFFU;

    // 0x000000 - 0x3FFFFF: ROM y SRAM de cartucho
    if (addr < 0x400000U) {
        if (rom_ != nullptr && rom_->isLoaded()) {
            const RomHeader& h = rom_->header();
            if (sramEnabled_ && h.hasSram && addr >= h.sramStart && addr <= h.sramEnd) {
                const uint32_t offset = (addr - h.sramStart) >> 1;
                if (offset < sram_.size()) {
                    return sram_[offset];
                }
            }
            if (addr < rom_->bytes().size()) {
                return rom_->read8(addr);
            }
        }
        return 0xFF;
    }

    // 0xA00000 - 0xA0FFFF: Memoria Z80 y YM2612
    if (addr >= 0xA00000U && addr <= 0xA0FFFFU) {
        return audio_ != nullptr ? audio_->readZ80Space8(addr & 0xFFFFU) : 0x00U;
    }

    // 0xA10000 - 0xA1001F: Registro de version de hardware y puertos I/O
    if (addr >= 0xA10000U && addr <= 0xA1001FU) {
        const uint32_t reg = addr & 0x1EU;
        if (reg == 0x00U) {
            const bool isPal = (rom_ != nullptr && rom_->isLoaded()) ? rom_->header().isPal : true;
            return isPal ? 0xE0U : 0xA0U;
        }
        if (reg == 0x02U) {
            return readControllerPort1();
        }
        if (reg == 0x04U) {
            return 0x7FU;
        }
        if (reg == 0x06U) {
            return ioDataExt_;
        }
        if (reg == 0x08U) {
            return ioCtrl1_;
        }
        if (reg == 0x0AU) {
            return ioCtrl2_;
        }
        if (reg == 0x0CU) {
            return ioCtrlExt_;
        }
        return 0x00;
    }

    // 0xA11100: Estado de bus Z80 (bit 0 = 0 cuando el 68000 posee el bus)
    if (addr == 0xA11100U) {
        return (audio_ != nullptr && audio_->isZ80BusGranted()) ? 0x00U : 0x01U;
    }
    if (addr == 0xA11101U || addr == 0xA11200U || addr == 0xA11201U) {
        return 0x00U;
    }

    // 0xC00000 - 0xC0001F: Puertos VDP
    if (addr >= 0xC00000U && addr <= 0xC0001FU && vdp_ != nullptr) {
        const uint16_t word = read16(addr & ~1U);
        return (addr & 1U) == 0U ? static_cast<uint8_t>(word >> 8)
                                 : static_cast<uint8_t>(word & 0xFFU);
    }

    // 0xE00000 - 0xFFFFFF: RAM principal del 68000 (64 KB espejados)
    if (addr >= 0xE00000U) {
        return workRam_[addr & 0xFFFFU];
    }

    return 0xFF;
}

uint16_t MemoryBus::read16(uint32_t address) const {
    const uint32_t addr = address & 0x00FFFFFEU;

    // En Mega Drive las lecturas de 16 bits al espacio Z80 duplican el byte leido
    if (addr >= 0xA00000U && addr <= 0xA0FFFFU) {
        const uint8_t b = read8(addr);
        return static_cast<uint16_t>((static_cast<uint16_t>(b) << 8) | b);
    }

    if (addr >= 0xC00000U && addr <= 0xC0001FU && vdp_ != nullptr) {
        const uint32_t port = addr & 0x1EU;
        if (port == 0x00U || port == 0x02U) {
            return vdp_->readData16();
        }
        if (port == 0x04U || port == 0x06U) {
            return vdp_->readControl16();
        }
        if (port == 0x08U || port == 0x0AU || port == 0x0CU || port == 0x0EU) {
            return vdp_->readHvCounter16();
        }
        return 0x0000;
    }

    const uint16_t hi = read8(addr);
    const uint16_t lo = read8(addr + 1U);
    return static_cast<uint16_t>((hi << 8) | lo);
}

uint32_t MemoryBus::read32(uint32_t address) const {
    const uint32_t addr = address & 0x00FFFFFEU;
    const uint32_t hi = read16(addr);
    const uint32_t lo = read16(addr + 2U);
    return (hi << 16) | lo;
}

void MemoryBus::write8(uint32_t address, uint8_t value) {
    const uint32_t addr = address & 0x00FFFFFFU;

    // Escritura a SRAM del cartucho
    if (addr < 0x400000U) {
        if (rom_ != nullptr && rom_->isLoaded() && sramEnabled_ && sramWritable_) {
            const RomHeader& h = rom_->header();
            if (h.hasSram && addr >= h.sramStart && addr <= h.sramEnd) {
                const uint32_t offset = (addr - h.sramStart) >> 1;
                if (offset < sram_.size()) {
                    if (sram_[offset] != value) {
                        sram_[offset] = value;
                        sramDirty_ = true;
                    }
                }
            }
        }
        return;
    }

    // Espacio Z80 y YM2612
    if (addr >= 0xA00000U && addr <= 0xA0FFFFU) {
        if (audio_ != nullptr) {
            audio_->writeZ80Space8(addr & 0xFFFFU, value);
        }
        return;
    }

    // Puertos I/O de mando y control
    if (addr >= 0xA10000U && addr <= 0xA1001FU) {
        const uint32_t reg = addr & 0x1EU;
        if (reg == 0x02U) {
            ioData1_ = value;
        } else if (reg == 0x04U) {
            ioData2_ = value;
        } else if (reg == 0x06U) {
            ioDataExt_ = value;
        } else if (reg == 0x08U) {
            ioCtrl1_ = value;
        } else if (reg == 0x0AU) {
            ioCtrl2_ = value;
        } else if (reg == 0x0CU) {
            ioCtrlExt_ = value;
        }
        return;
    }

    // Control de bus y reset del Z80
    if (addr == 0xA11100U) {
        if (audio_ != nullptr) {
            audio_->setZ80BusRequest((value & 0x01U) != 0U);
        }
        return;
    }
    if (addr == 0xA11200U) {
        if (audio_ != nullptr) {
            audio_->setZ80Reset((value & 0x01U) == 0U);
        }
        return;
    }

    // Control SRAM (0xA130F1)
    if (addr == 0xA130F1U) {
        sramEnabled_ = (value & 0x01U) != 0U;
        sramWritable_ = (value & 0x02U) == 0U;
        return;
    }

    // Puertos VDP y PSG (0xC00011, 0xC00013, 0xC00015, 0xC00017)
    if (addr >= 0xC00000U && addr <= 0xC0001FU) {
        const uint32_t port = addr & 0x1FU;
        if (port >= 0x10U && (port & 0x01U) == 0x01U) {
            if (audio_ != nullptr) {
                audio_->writePsg(value);
            }
            return;
        }
        if ((port & 0x1EU) <= 0x06U && vdp_ != nullptr) {
            const uint16_t mirrored = static_cast<uint16_t>((static_cast<uint16_t>(value) << 8) | value);
            write16(addr & ~1U, mirrored);
        }
        return;
    }

    // RAM principal del 68000 (64 KB espejados)
    if (addr >= 0xE00000U) {
        workRam_[addr & 0xFFFFU] = value;
        return;
    }
}

void MemoryBus::write16(uint32_t address, uint16_t value) {
    const uint32_t addr = address & 0x00FFFFFEU;

    // En Mega Drive las escrituras de 16 bits al espacio Z80 escriben solo el byte alto
    if (addr >= 0xA00000U && addr <= 0xA0FFFFU) {
        if (audio_ != nullptr) {
            audio_->writeZ80Space8(addr & 0xFFFFU, static_cast<uint8_t>(value >> 8));
        }
        return;
    }

    // Registro TMSS ("SEGA")
    if (addr == 0xA14000U) {
        tmssRegister_ = (tmssRegister_ & 0x0000FFFFU) | (static_cast<uint32_t>(value) << 16);
        return;
    }
    if (addr == 0xA14002U) {
        tmssRegister_ = (tmssRegister_ & 0xFFFF0000U) | static_cast<uint32_t>(value);
        return;
    }

    // Control de bus / reset Z80 escrito como 16 bits
    if (addr == 0xA11100U) {
        if (audio_ != nullptr) {
            audio_->setZ80BusRequest((value & 0x0100U) != 0U);
        }
        return;
    }
    if (addr == 0xA11200U) {
        if (audio_ != nullptr) {
            audio_->setZ80Reset((value & 0x0100U) == 0U);
        }
        return;
    }

    // Puertos del VDP y PSG
    if (addr >= 0xC00000U && addr <= 0xC0001FU) {
        const uint32_t port = addr & 0x1EU;
        if (port >= 0x10U) {
            if (audio_ != nullptr) {
                audio_->writePsg(static_cast<uint8_t>(value & 0xFFU));
            }
            return;
        }
        if (vdp_ != nullptr) {
            if (port == 0x00U || port == 0x02U) {
                vdp_->writeData16(value);
                return;
            }
            if (port == 0x04U || port == 0x06U) {
                vdp_->writeControl16(value, *this);
                return;
            }
        }
        return;
    }

    write8(addr, static_cast<uint8_t>(value >> 8));
    write8(addr + 1U, static_cast<uint8_t>(value & 0xFFU));
}

void MemoryBus::write32(uint32_t address, uint32_t value) {
    const uint32_t addr = address & 0x00FFFFFEU;
    write16(addr, static_cast<uint16_t>(value >> 16));
    write16(addr + 2U, static_cast<uint16_t>(value & 0xFFFFU));
}

} // namespace soleil
