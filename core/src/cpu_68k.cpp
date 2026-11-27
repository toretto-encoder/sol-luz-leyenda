#include "soleil/cpu_68k.h"

#include "soleil/memory_bus.h"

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

} // namespace soleil
