#pragma once

#include <cstdint>

namespace soleil {

// Interfaz modular del runtime de CPU Motorola 68000 (Fase 2).
// Ejecutara funciones C++ generadas por el recompilador estatico local
// y gestionara registros D0-D7, A0-A7, SR y bus de memoria.
struct Cpu68kState {
    uint32_t d[8]{};
    uint32_t a[8]{};
    uint32_t pc{0};
    uint16_t sr{0x2700};
};

class Cpu68kRuntime {
public:
    virtual ~Cpu68kRuntime() = default;
    virtual void reset() = 0;
    virtual void runFrame() = 0;
};

} // namespace soleil
