#pragma once

#include "soleil/aspect_ratio.h"

#include <cstdint>
#include <string>
#include <vector>

namespace soleil {

class Engine {
public:
    Engine();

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
};

} // namespace soleil
