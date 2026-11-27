#pragma once

#include "soleil/aspect_ratio.h"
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
    bool isRomLoaded() const;
    std::string getRomSummary() const;

    void setAspectRatio(AspectRatioMode mode);
    AspectRatioMode getAspectRatio() const;

    FrameConfig getCurrentFrameConfig() const;
    std::string getStatusSummary() const;

    // Avanza un fotograma logico y dibuja la salida RGBA8888 actual.
    void stepAndRender();

    const uint8_t* getFramebufferRgba() const;
    int getFrameWidth() const;
    int getFrameHeight() const;

private:
    void resizeBuffer();
    void putPixel(int x, int y, uint8_t r, uint8_t g, uint8_t b, uint8_t a = 255);
    void renderDiagnosticPattern();

    AspectRatioMode aspectMode_;
    FrameConfig frameConfig_;
    uint64_t frameCounter_;
    std::vector<uint8_t> framebuffer_;

    RomImage rom_;
    Vdp vdp_;
    MemoryBus bus_;
};

} // namespace soleil
