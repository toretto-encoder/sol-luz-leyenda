#pragma once

#include <array>
#include <cstdint>

namespace soleil {

class StateWriter;
class StateReader;

// Generador de sonido programable Texas Instruments SN76489 (PSG de Sega Mega Drive):
// 3 canales de onda cuadrada + 1 canal de ruido (LFSR de 16 bits con taps 0x0009).
class Psg {
public:
    Psg();

    void reset(double clockHz);
    void setClockHz(double clockHz);
    void write(uint8_t value);

    // Avanza el reloj del PSG el tiempo equivalente a 1 muestra de salida (p. ej. 44100 Hz)
    // y devuelve una muestra mono firmada lista para mezclar en estereo.
    int32_t generateSample(double outputRateHz);

    void saveState(StateWriter& w) const;
    bool loadState(StateReader& r);

private:
    void stepTick();

    double clockHz_{3546894.0};
    double lastOutputRateHz_{44100.0};
    double ticksPerSample_{(3546894.0 / 16.0) / 44100.0};
    double tickAccum_{0.0};

    std::array<uint16_t, 4> toneRegs_{};
    std::array<uint8_t, 4> volumeRegs_{};
    std::array<int, 4> counters_{};
    std::array<int, 4> outputs_{};

    uint8_t latchedChannel_{0};
    bool latchedVolume_{false};
    uint16_t lfsr_{0x8000};
};

} // namespace soleil
