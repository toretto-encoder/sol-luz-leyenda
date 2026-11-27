#pragma once

#include <array>
#include <cstdint>
#include <string>

namespace soleil {

class MemoryBus;
class RomImage;

// Procesador de video VDP de Sega Mega Drive (64 KB VRAM, 64 colores CRAM, 40 entradas VSRAM).
// Fase 1: estado completo, puertos de datos/control, DMA basico y renderizador de planos 4:3.
class Vdp {
public:
    Vdp();

    void reset();
    void setPalMode(bool isPal);
    void setVBlank(bool active);
    void setScanline(int line);

    uint16_t readData16();
    uint16_t readControl16();
    uint16_t readHvCounter16() const;

    void writeData16(uint16_t value);
    void writeControl16(uint16_t value, MemoryBus& bus);

    // Acceso directo para pruebas de Fase 1 e inspeccion del VDP
    void setRegister(uint8_t index, uint8_t value);
    uint8_t getRegister(uint8_t index) const;
    void writeCramColor(uint8_t index, uint16_t mdColor9Bit);
    void writeVramByte(uint16_t addr, uint8_t value);
    void writeVramWord(uint16_t addr, uint16_t value);

    // Prepara una pantalla de estado real en VRAM/CRAM/Plane A/Plane B usando la ROM cargada
    void loadRomStatusScene(const RomImage& rom);
    void tickDemoScroll(uint64_t frameCounter);

    // Renderiza la salida actual del VDP en RGBA8888 (modo 4:3 / 320x224 y modos extendidos)
    void renderFrame(uint8_t* rgbaOut, int width, int height) const;

    static void decodeMdColor(uint16_t mdColor, uint8_t& r, uint8_t& g, uint8_t& b);

private:
    void executeDma(MemoryBus& bus);
    void advanceAddress();
    void drawAsciiTextToPlaneA(int tileX, int tileY, const std::string& text, uint8_t paletteIndex);
    void drawPlaneLayer(uint8_t* rgbaOut, int outW, int outH, uint16_t nametableBase,
                        int scrollX, int scrollY, bool priorityPass, bool opaqueZero) const;
    void drawSprites(uint8_t* rgbaOut, int outW, int outH, bool priorityPass) const;

    std::array<uint8_t, 65536> vram_{};
    std::array<uint16_t, 64> cram_{};
    std::array<uint16_t, 40> vsram_{};
    std::array<uint8_t, 24> regs_{};

    bool palMode_{true};
    bool vblankActive_{false};
    int currentScanline_{0};

    bool controlLatch_{false};
    uint16_t firstControlWord_{0};
    uint8_t commandCode_{0};
    uint16_t addressReg_{0};
    bool dmaFillPending_{false};
};

} // namespace soleil
