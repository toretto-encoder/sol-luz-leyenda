#include "soleil/aspect_ratio.h"

#include <algorithm>
#include <cmath>

namespace soleil {

FrameConfig getFrameConfig(AspectRatioMode mode, bool h40) {
    // Todos los modos conservan la proporcion de pixel nativa del modo VDP activo
    // (H40: 320x224 en 4:3 con PAR 14/15; H32: 256x224 en 4:3 con PAR 7/6),
    // ampliando area visible sin estirar ni recortar:
    // - 4:3   -> 320x224 (H40) / 256x224 (H32)
    // - 16:10 -> 384x224 (H40) / 308x224 (H32)
    // - 16:9  -> 426x224 (H40) / 342x224 (H32)
    // - 8:7   -> 320x262 (H40) / 256x262 (H32)
    // - 1:1   -> 320x298 (H40) / 256x298 (H32)
    if (!h40) {
        switch (mode) {
            case AspectRatioMode::Ratio4_3:
                return FrameConfig{256, 224, 4.0f / 3.0f, "4:3"};
            case AspectRatioMode::Ratio16_9:
                return FrameConfig{342, 224, 16.0f / 9.0f, "16:9"};
            case AspectRatioMode::Ratio8_7:
                return FrameConfig{256, 262, 8.0f / 7.0f, "8:7"};
            case AspectRatioMode::Ratio1_1:
                return FrameConfig{256, 298, 1.0f, "1:1"};
            case AspectRatioMode::Ratio16_10:
                return FrameConfig{308, 224, 16.0f / 10.0f, "16:10"};
            default:
                return FrameConfig{256, 224, 4.0f / 3.0f, "4:3"};
        }
    }

    switch (mode) {
        case AspectRatioMode::Ratio4_3:
            return FrameConfig{320, 224, 4.0f / 3.0f, "4:3"};
        case AspectRatioMode::Ratio16_9:
            return FrameConfig{426, 224, 16.0f / 9.0f, "16:9"};
        case AspectRatioMode::Ratio8_7:
            return FrameConfig{320, 262, 8.0f / 7.0f, "8:7"};
        case AspectRatioMode::Ratio1_1:
            return FrameConfig{320, 298, 1.0f, "1:1"};
        case AspectRatioMode::Ratio16_10:
            return FrameConfig{384, 224, 16.0f / 10.0f, "16:10"};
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
