#pragma once

#include <array>
#include <cstdint>

namespace soleil {

class Cpu68k;
class MemoryBus;

// Procesador de video VDP de Sega Mega Drive:
// - 64 KB VRAM, 64 colores CRAM (9-bit), 40 entradas VSRAM, 24 registros.
// - Renderizado linea a linea (scanline) para soportar efectos H-Int de Soleil.
// - Soporta Plane B, Plane A, Window, Sprites (con mascara X=0), HScroll por linea,
//   VScroll por columna de 2 celdas, modos H40/H32, DMA y Shadow/Highlight.
class Vdp {
public:
    Vdp();

    void attachCpu(Cpu68k* cpu);
    void reset();

    void setPalMode(bool isPal);
    void setVBlank(bool active);
    void setHBlank(bool active);
    void setScanline(int line);
    bool isH40() const;

    void clearFramebuffer(uint8_t* rgbaOut, int outW, int outH) const;
    void onFrameStart(uint8_t* rgbaOut, int outW, int outH);
    void onActiveScanlineEnd(int scanline);
    void onVBlankStart();

    uint16_t readData16();
    uint16_t readControl16();
    uint16_t readHvCounter16() const;

    void writeData16(uint16_t value);
    void writeControl16(uint16_t value, MemoryBus& bus);

    void renderScanline(int mdY, uint8_t* rgbaOut, int outW, int outH) const;

    static void decodeMdColor(uint16_t mdColor, uint8_t& r, uint8_t& g, uint8_t& b);

private:
    void executeDma(MemoryBus& bus);
    void advanceAddress();
    uint16_t readVramWord(uint16_t addr) const;
    void writeVramWord(uint16_t addr, uint16_t value);
    void writeCramColor(uint8_t index, uint16_t mdColor9Bit);

    Cpu68k* cpu_{nullptr};

    std::array<uint8_t, 65536> vram_{};
    std::array<uint16_t, 64> cram_{};
    std::array<uint16_t, 40> vsram_{};
    std::array<uint8_t, 24> regs_{};

    bool palMode_{true};
    bool vblankActive_{false};
    bool hblankActive_{false};
    bool vIntFlag_{false};
    int currentScanline_{0};
    int hIntCounter_{0};

    bool controlLatch_{false};
    uint16_t firstControlWord_{0};
    uint8_t commandCode_{0};
    uint16_t addressReg_{0};
    bool dmaFillPending_{false};
};

} // namespace soleil
