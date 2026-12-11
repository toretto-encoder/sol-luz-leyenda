#pragma once

#include <cstdint>

namespace soleil {

class MemoryBus;
class StateWriter;
class StateReader;

// Wrapper modular del procesador Motorola 68000 (impulsado por Musashi, licencia MIT).
// Ejecuta el codigo de Mega Drive y permite registrar interrupciones V-Int (nivel 6)
// y H-Int (nivel 4) con reconocimiento exacto de autovectores.
class Cpu68k {
public:
    Cpu68k();
    ~Cpu68k();

    void attachBus(MemoryBus* bus);
    void reset();

    // Ejecuta aproximadamente `cycles` ciclos del 68000 y devuelve ciclos consumidos.
    int execute(int cycles);

    void requestIrq(int level);
    void clearIrq(int level);

    uint32_t getPc() const;
    uint32_t getSr() const;

    // Llamado internamente por el callback de reconocimiento de interrupcion de Musashi.
    int onInterruptAck(int level);

    void saveState(StateWriter& w) const;
    bool loadState(StateReader& r);

private:
    void syncIrqLine();

    MemoryBus* bus_{nullptr};
    uint8_t pendingIrqMask_{0};
    bool initialized_{false};
};

} // namespace soleil
