#pragma once

#include "soleil/achievements.h"
#include "soleil/aspect_ratio.h"
#include "soleil/audio.h"
#include "soleil/cpu_68k.h"
#include "soleil/memory_bus.h"
#include "soleil/rom.h"
#include "soleil/vdp.h"

#include <array>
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
    GameId getGameId() const;
    bool hasSixButtonSupport() const;
    std::string getRomSummary() const;
    float getTargetFps() const;

    void setPad1State(uint16_t buttonsMask);

    // Overclock seguro del 68000 (~17.5 MHz efectivos) para eliminar ralentizaciones originales
    // (abejas, bolas de fuego, bloques en Soleil; combates densos en Thor y Light Crusader)
    // manteniendo el audio Z80/YM2612/PSG y los efectos H-Int a velocidad exacta 1x.
    void setOverclock68k(bool enabled);
    bool isOverclock68k() const;

    // Herramientas temporales de depuracion ("Modo Dios" y Doble Salto)
    void setDebugGodMode(bool enabled);
    bool isDebugGodMode() const;
    void setDebugDoubleJump(bool enabled);
    bool isDebugDoubleJump() const;
    void setDebugNoWind(bool enabled);
    bool isDebugNoWind() const;
    void setDebugNoIce(bool enabled);
    bool isDebugNoIce() const;
    void setDebugOpenDoors(bool enabled);
    bool isDebugOpenDoors() const;
    void setDebugOneShot(bool enabled);
    bool isDebugOneShot() const;
    void debugUnlockAll();
    bool debugWarpRoom(int roomId);
    int getDebugCurrentRoom() const;
    std::vector<int> getDebugZoneIds() const;
    std::vector<std::string> getDebugZoneLabels() const;

    // Persistencia de guardado SRAM (8 KB)
    void importSram(const uint8_t* data, size_t size);
    const std::array<uint8_t, 8192>& exportSram() const;
    bool isSramDirty() const;
    int getSramDirtySlotMask() const;
    void clearSramDirty();
    int getActiveNativeSaveSlot() const;
    bool eraseNativeSaveSlot(int slotIndex);

    // Save States (guardado rapido del estado completo de la consola)
    std::vector<uint8_t> saveState() const;
    bool loadState(const uint8_t* data, size_t size);

    // Audio PCM estereo a 44100 Hz
    size_t drainAudioPcm(int16_t* outSamples, size_t maxSamples);

    // BSO alternativa en modo hibrido (silencia solo BGM en FM/PSG/DAC, mantiene SFX)
    void setBgmMuted(bool muted);
    bool isBgmMuted() const;
    int getCurrentBgmId() const;
    int getBgmChangeSeq() const;
    bool isBgmPaused() const;
    float getBgmFadeGain() const;
    int getInGameMenuHintMode() const;
    uint64_t getHapticTelemetry() const;
    bool getAchievementTelemetry(int32_t out[16]) const;
    void resetAchievementsSession(int graceFrames = 90);
    void markAchievementsCheatsTainted();
    void setTaintedSramSlotMask(int mask);
    void setUnlockedAchievementIds(const std::vector<int>& ids);
    std::vector<int> drainUnlockedAchievements();
    void debugTriggerBgm(int trackId);

    void setAspectRatio(AspectRatioMode mode);
    AspectRatioMode getAspectRatio() const;

    FrameConfig getCurrentFrameConfig() const;
    std::string getStatusSummary() const;

    // Ejecuta un fotograma completo (68000 + Z80 + YM2612 + PSG + VDP linea a linea)
    void stepAndRender();

    const uint8_t* getFramebufferRgba() const;
    int getFrameWidth() const;
    int getFrameHeight() const;

private:
    void updateRuntimePatches();
    void resizeBuffer();
    void resizeBufferIfNeeded();
    void putPixel(int x, int y, uint8_t r, uint8_t g, uint8_t b, uint8_t a = 255);
    void renderDiagnosticPattern();
    void runMegaDriveFrame();

    AspectRatioMode aspectMode_;
    FrameConfig frameConfig_;
    double z80CycleAccum_{0.0};
    uint64_t frameCounter_;
    bool overclock68k_{true};
    bool debugGodMode_{false};
    bool debugDoubleJump_{false};
    bool debugNoWind_{false};
    bool debugNoIce_{false};
    bool debugOpenDoors_{false};
    bool debugOneShot_{false};
    std::vector<uint8_t> framebuffer_;

    RomImage rom_;
    Vdp vdp_;
    AudioSubsystem audio_;
    MemoryBus bus_;
    Cpu68k cpu_;
    AchievementEvaluator achievements_;
};

} // namespace soleil
