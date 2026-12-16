#pragma once

namespace soleil {

enum class AspectRatioMode : int {
    Ratio4_3 = 0,
    Ratio16_9 = 1,
    Ratio8_7 = 2,
    Ratio1_1 = 3,
    Ratio16_10 = 4
};

struct FrameConfig {
    int internalWidth;
    int internalHeight;
    float displayAspectRatio;
    const char* label;
};

struct ViewportRect {
    int x;
    int y;
    int width;
    int height;
};

FrameConfig getFrameConfig(AspectRatioMode mode, bool h40 = true);
ViewportRect fitViewport(int surfaceWidth, int surfaceHeight, float displayAspectRatio);

} // namespace soleil
