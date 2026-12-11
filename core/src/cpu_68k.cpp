#include "soleil/cpu_68k.h"

#include "soleil/memory_bus.h"
#include "soleil/state_stream.h"

extern "C" {
#include "m68k.h"
}

namespace {

soleil::MemoryBus* gActiveBus = nullptr;
soleil::Cpu68k* gActiveCpu = nullptr;

int musashiIntAckCallback(int intLevel) {
    if (gActiveCpu != nullptr) {
        return gActiveCpu->onInterruptAck(intLevel);
    }
    return M68K_INT_ACK_AUTOVECTOR;
}

} // namespace

extern "C" {

unsigned int m68k_read_memory_8(unsigned int address) {
    return gActiveBus != nullptr ? gActiveBus->read8(address) : 0xFFU;
}

unsigned int m68k_read_memory_16(unsigned int address) {
    return gActiveBus != nullptr ? gActiveBus->read16(address) : 0xFFFFU;
}

unsigned int m68k_read_memory_32(unsigned int address) {
    return gActiveBus != nullptr ? gActiveBus->read32(address) : 0xFFFFFFFFU;
}

void m68k_write_memory_8(unsigned int address, unsigned int value) {
    if (gActiveBus != nullptr) {
        gActiveBus->write8(address, static_cast<uint8_t>(value & 0xFFU));
    }
}

void m68k_write_memory_16(unsigned int address, unsigned int value) {
    if (gActiveBus != nullptr) {
        gActiveBus->write16(address, static_cast<uint16_t>(value & 0xFFFFU));
    }
}

void m68k_write_memory_32(unsigned int address, unsigned int value) {
    if (gActiveBus != nullptr) {
        gActiveBus->write32(address, static_cast<uint32_t>(value));
    }
}

unsigned int m68k_read_disassembler_16(unsigned int address) {
    return m68k_read_memory_16(address);
}

unsigned int m68k_read_disassembler_32(unsigned int address) {
    return m68k_read_memory_32(address);
}

} // extern "C"

namespace soleil {

Cpu68k::Cpu68k() {
    gActiveCpu = this;
}

Cpu68k::~Cpu68k() {
    if (gActiveCpu == this) {
        gActiveCpu = nullptr;
    }
    if (gActiveBus == bus_) {
        gActiveBus = nullptr;
    }
}

void Cpu68k::attachBus(MemoryBus* bus) {
    bus_ = bus;
    gActiveBus = bus;
}

void Cpu68k::reset() {
    gActiveCpu = this;
    gActiveBus = bus_;
    pendingIrqMask_ = 0;

    if (!initialized_) {
        m68k_set_cpu_type(M68K_CPU_TYPE_68000);
        m68k_init();
        m68k_set_int_ack_callback(musashiIntAckCallback);
        initialized_ = true;
    }

    m68k_set_irq(0);
    m68k_pulse_reset();
}

int Cpu68k::execute(int cycles) {
    if (!initialized_ || bus_ == nullptr || cycles <= 0) {
        return 0;
    }
    gActiveCpu = this;
    gActiveBus = bus_;
    return m68k_execute(cycles);
}

void Cpu68k::requestIrq(int level) {
    if (level >= 1 && level <= 7) {
        pendingIrqMask_ |= static_cast<uint8_t>(1U << level);
        syncIrqLine();
    }
}

void Cpu68k::clearIrq(int level) {
    if (level >= 1 && level <= 7) {
        pendingIrqMask_ &= static_cast<uint8_t>(~(1U << level));
        syncIrqLine();
    }
}

int Cpu68k::onInterruptAck(int level) {
    if (level >= 1 && level <= 7) {
        pendingIrqMask_ &= static_cast<uint8_t>(~(1U << level));
        syncIrqLine();
    }
    return M68K_INT_ACK_AUTOVECTOR;
}

void Cpu68k::syncIrqLine() {
    int highest = 0;
    for (int lvl = 7; lvl >= 1; --lvl) {
        if ((pendingIrqMask_ & (1U << lvl)) != 0U) {
            highest = lvl;
            break;
        }
    }
    m68k_set_irq(static_cast<unsigned int>(highest));
}

uint32_t Cpu68k::getPc() const {
    return initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, M68K_REG_PC)) : 0U;
}

uint32_t Cpu68k::getSr() const {
    return initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, M68K_REG_SR)) : 0U;
}

void Cpu68k::saveState(StateWriter& w) const {
    static constexpr m68k_register_t kDataRegs[8] = {
        M68K_REG_D0, M68K_REG_D1, M68K_REG_D2, M68K_REG_D3,
        M68K_REG_D4, M68K_REG_D5, M68K_REG_D6, M68K_REG_D7
    };
    static constexpr m68k_register_t kAddrRegs[8] = {
        M68K_REG_A0, M68K_REG_A1, M68K_REG_A2, M68K_REG_A3,
        M68K_REG_A4, M68K_REG_A5, M68K_REG_A6, M68K_REG_A7
    };
    for (int i = 0; i < 8; ++i) {
        w.writeU32(initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, kDataRegs[i])) : 0U);
    }
    for (int i = 0; i < 8; ++i) {
        w.writeU32(initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, kAddrRegs[i])) : 0U);
    }
    w.writeU32(initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, M68K_REG_PC)) : 0U);
    w.writeU32(initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, M68K_REG_SR)) : 0U);
    w.writeU32(initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, M68K_REG_USP)) : 0U);
    w.writeU32(initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, M68K_REG_ISP)) : 0U);
    w.writeU32(initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, M68K_REG_PPC)) : 0U);
    w.writeU32(initialized_ ? static_cast<uint32_t>(m68k_get_reg(nullptr, M68K_REG_IR)) : 0U);
    w.writeU8(pendingIrqMask_);
}

bool Cpu68k::loadState(StateReader& r) {
    uint32_t d[8]{};
    uint32_t a[8]{};
    uint32_t pc = 0U;
    uint32_t sr = 0U;
    uint32_t usp = 0U;
    uint32_t isp = 0U;
    uint32_t ppc = 0U;
    uint32_t ir = 0U;
    uint8_t irqMask = 0U;

    for (int i = 0; i < 8; ++i) {
        if (!r.readU32(d[i])) return false;
    }
    for (int i = 0; i < 8; ++i) {
        if (!r.readU32(a[i])) return false;
    }
    if (!r.readU32(pc) || !r.readU32(sr) || !r.readU32(usp) || !r.readU32(isp) ||
        !r.readU32(ppc) || !r.readU32(ir) || !r.readU8(irqMask)) {
        return false;
    }

    reset();

    static constexpr m68k_register_t kDataRegs[8] = {
        M68K_REG_D0, M68K_REG_D1, M68K_REG_D2, M68K_REG_D3,
        M68K_REG_D4, M68K_REG_D5, M68K_REG_D6, M68K_REG_D7
    };
    static constexpr m68k_register_t kAddrRegs[8] = {
        M68K_REG_A0, M68K_REG_A1, M68K_REG_A2, M68K_REG_A3,
        M68K_REG_A4, M68K_REG_A5, M68K_REG_A6, M68K_REG_A7
    };
    for (int i = 0; i < 8; ++i) {
        m68k_set_reg(kDataRegs[i], d[i]);
    }
    for (int i = 0; i < 7; ++i) {
        m68k_set_reg(kAddrRegs[i], a[i]);
    }
    // Restaurar SR antes que USP/ISP/A7 para que el puntero de pila activo quede exacto.
    m68k_set_reg(M68K_REG_SR, sr);
    m68k_set_reg(M68K_REG_USP, usp);
    m68k_set_reg(M68K_REG_ISP, isp);
    m68k_set_reg(M68K_REG_A7, a[7]);
    m68k_set_reg(M68K_REG_PC, pc);
    m68k_set_reg(M68K_REG_PPC, ppc);
    m68k_set_reg(M68K_REG_IR, ir);

    pendingIrqMask_ = irqMask;
    syncIrqLine();
    return true;
}

} // namespace soleil
