#include "soleil/aspect_ratio.h"

#include <algorithm>
#include <cmath>

namespace soleil {

FrameConfig getFrameConfig(AspectRatioMode mode) {
    switch (mode) {
        case AspectRatioMode::Ratio4_3:
            return FrameConfig{320, 224, 4.0f / 3.0f, "4:3"};
        case AspectRatioMode::Ratio16_9:
            // Expansion horizontal nativa: 320px centrales + 40px por lado (5 tiles de 8px)
            return FrameConfig{400, 224, 16.0f / 9.0f, "16:9"};
        case AspectRatioMode::Ratio8_7:
            // Proporcion exacta 8:7 con pixeles cuadrados (256x224)
            return FrameConfig{256, 224, 8.0f / 7.0f, "8:7"};
        case AspectRatioMode::Ratio1_1:
            // Formato cuadrado 1:1 sin deformacion (224x224)
            return FrameConfig{224, 224, 1.0f, "1:1"};
        default:
            return FrameConfig{320, 224, 4.0f / 3.0f, "4:3"};
    }
}

ViewportRect fitViewport(int surfaceWidth, int surfaceHeight, float displayAspectRatio) {
    if (surfaceWidth <= 0 || surfaceHeight <= 0 || displayAspectRatio <= 0.0f) {
        return ViewportRect{0, 0, 0, 0};
    }

    const float surfaceAspect =
        static_cast<float>(surfaceWidth) / static_cast<float>(surfaceHeight);

    int targetWidth = surfaceWidth;
    int targetHeight = surfaceHeight;

    if (surfaceAspect > displayAspectRatio) {
        targetHeight = surfaceHeight;
        targetWidth = static_cast<int>(std::lround(static_cast<float>(targetHeight) * displayAspectRatio));
    } else {
        targetWidth = surfaceWidth;
        targetHeight = static_cast<int>(std::lround(static_cast<float>(targetWidth) / displayAspectRatio));
    }

    targetWidth = std::clamp(targetWidth, 1, surfaceWidth);
    targetHeight = std::clamp(targetHeight, 1, surfaceHeight);

    const int offsetX = (surfaceWidth - targetWidth) / 2;
    const int offsetY = (surfaceHeight - targetHeight) / 2;

    return ViewportRect{offsetX, offsetY, targetWidth, targetHeight};
}

} // namespace soleil
