#pragma once

#include "soleil/aspect_ratio.h"
#include "soleil/cpu_68k.h"
#include "soleil/memory_bus.h"
#include "soleil/rom.h"
#include "soleil/vdp.h"

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace soleil {

class Engine {
public:
    Engine();

    bool loadRom(const uint8_t* data, size_t size, std::string& errorOut);
    void resetGame();
    bool isRomLoaded() const;
    std::string getRomSummary() const;
    float getTargetFps() const;

    void setPad1State(uint8_t buttonsMask);

    void setAspectRatio(AspectRatioMode mode);
    AspectRatioMode getAspectRatio() const;

    FrameConfig getCurrentFrameConfig() const;
    std::string getStatusSummary() const;

    // Ejecuta un fotograma completo (68000 + VDP linea a linea) si hay ROM cargada,
    // o dibuja la pantalla de calibracion si aun no se ha elegido ROM.
    void stepAndRender();

    const uint8_t* getFramebufferRgba() const;
    int getFrameWidth() const;
    int getFrameHeight() const;

private:
    void resizeBuffer();
    void putPixel(int x, int y, uint8_t r, uint8_t g, uint8_t b, uint8_t a = 255);
    void renderDiagnosticPattern();
    void runMegaDriveFrame();

    AspectRatioMode aspectMode_;
    FrameConfig frameConfig_;
    uint64_t frameCounter_;
    std::vector<uint8_t> framebuffer_;

    RomImage rom_;
    Vdp vdp_;
    MemoryBus bus_;
    Cpu68k cpu_;
};

} // namespace soleil
