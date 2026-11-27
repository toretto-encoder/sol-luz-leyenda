#pragma once

#include <cstdint>

namespace soleil {

// Interfaz modular del procesador de video VDP de Sega Mega Drive (Fase 2).
// Renderizara planos A/B, ventana, sprites y paletas CRAM con soporte
// nativo de expansion horizontal para 16:9 sin estirar la imagen.
class VdpRenderer {
public:
    virtual ~VdpRenderer() = default;
    virtual void reset() = 0;
    virtual void renderFrame(uint8_t* rgbaOut, int width, int height) = 0;
};

} // namespace soleil
