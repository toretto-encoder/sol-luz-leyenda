#pragma once

#include "soleil/rom.h"
#include "soleil/vdp.h"

#include <array>
#include <cstddef>
#include <cstdint>

namespace soleil {

class AudioSubsystem;
class StateWriter;
class StateReader;

// Mapa de memoria de 24 bits del procesador Motorola 68000 en Sega Mega Drive:
// - 0x000000 - 0x1FFFFF : ROM del cartucho (2 MB en Soleil)
// - 0x200000 - 0x203FFF : SRAM de guardado (8 KB en bytes impares para Soleil)
// - 0xA00000 - 0xA0FFFF : Espacio Z80 (8 KB RAM + YM2612)
// - 0xA10000 - 0xA1001F : Version de consola (PAL/NTSC) y mandos (3 botones)
// - 0xA11100 / 0xA11200 : Control de bus y reset del Z80
// - 0xA130F1            : Control de habilitacion de SRAM
// - 0xA14000            : Registro TMSS ("SEGA")
// - 0xC00000 - 0xC0001F : Puertos del chip de video VDP y PSG (0xC00011)
// - 0xFF0000 - 0xFFFFFF : RAM principal del 68000 (64 KB)
class MemoryBus {
public:
    MemoryBus();

    void attachRom(const RomImage* rom);
    void attachVdp(Vdp* vdp);
    void attachAudio(AudioSubsystem* audio);
    void reset(bool clearSram = false);

    uint8_t read8(uint32_t address) const;
    uint16_t read16(uint32_t address) const;
    uint32_t read32(uint32_t address) const;

    void write8(uint32_t address, uint8_t value);
    void write16(uint32_t address, uint16_t value);
    void write32(uint32_t address, uint32_t value);

    // Estado del mando 1 (bits activos a 1:
    //   0=Up, 1=Down, 2=Left, 3=Right, 4=B, 5=C, 6=A, 7=Start, 8=Z, 9=Y, 10=X, 11=Mode)
    void setPad1State(uint16_t buttonsMask);
    void onScanline();

    // Margen de recorte de camara para relaciones de aspecto extendidas de Soleil
    // (evita que la camara salga del borde real del mapa en 16:9, 8:7 y 1:1)
    void setSoleilCameraPadding(int padX, int padY);

    // Margen de recorte de camara para The Story of Thor (leido por el trampolin $A130E8/$A130EA)
    void setThorCameraPadding(int padX, int padY);

    // Herramientas temporales de depuracion ("Modo Dios") para verificar mapas rapidamente
    void applySoleilGodModeFrame();
    void applySoleilDebugUnlockAll();
    bool warpSoleilRoom(int roomId);
    int getSoleilCurrentRoomId() const;

    void applyThorGodModeFrame();
    void applyThorDebugUnlockAll();
    bool warpThorRoom(int roomId);
    int getThorCurrentRoomId() const;
    void triggerThorBgmCommand(uint16_t cmd);

    void setLightCrusaderGodMode(bool enabled);
    void setLightCrusaderDoubleJump(bool enabled);
    void setLightCrusaderNoWind(bool enabled);
    void setLightCrusaderNoIce(bool enabled);
    void setLightCrusaderOpenDoors(bool enabled);
    void setDebugOneShot(bool enabled);
    bool isLightCrusaderMapScreenActive() const;
    void onLightCrusaderFrame();
    void applyLightCrusaderGodModeFrame();
    void applyLightCrusaderDebugUnlockAll();
    bool warpLightCrusaderRoom(int roomId);
    int getLightCrusaderCurrentRoomId() const;
    void triggerLightCrusaderBgmCommand(uint8_t cmd);

    int getCurrentRoomId() const;
    uint64_t getHapticTelemetry(bool inGameMenuActive) const;
    bool getAchievementTelemetry(int32_t out[16], bool inGameMenuActive) const;

    // Acceso de solo lectura a la RAM principal del 68000 (64 KB) para extension de mapa
    const std::array<uint8_t, 65536>& workRam() const;

    // Persistencia de la SRAM de guardado (8 KB)
    const std::array<uint8_t, 8192>& sram() const;
    void loadSram(const uint8_t* data, size_t size);
    bool isSramDirty() const;
    uint32_t getSramDirtySlotMask() const;
    void clearSramDirty();
    int getActiveNativeSaveSlot() const;
    uint32_t getOccupiedNativeSlotMask() const;

    void saveState(StateWriter& w) const;
    bool loadState(StateReader& r);

private:
    void refreshRomCache();
    uint8_t readControllerPort1() const;
    uint16_t readWramWord(uint16_t addr) const;
    void writeWramWord(uint16_t addr, uint16_t value);
    int16_t clampSoleilCameraTarget(int16_t rawTarget, bool isY) const;
    static int16_t clampAxisWithPadding(int16_t rawTarget, int minBound, int maxBound, int pad);

    const RomImage* rom_{nullptr};
    const uint8_t* romData_{nullptr};
    size_t romSize_{0};
    bool romLoaded_{false};
    bool romHasSram_{false};
    bool romIsPal_{true};
    bool romIsSoleil_{false};
    GameId romGameId_{GameId::Unknown};
    uint32_t sramStart_{0};
    uint32_t sramEnd_{0};

    Vdp* vdp_{nullptr};
    AudioSubsystem* audio_{nullptr};

    int soleilCamPadX_{0};
    int soleilCamPadY_{0};
    uint16_t thorCamPadX_{0};
    uint16_t thorCamPadY_{0};
    bool thorWarpPending_{false};
    uint16_t thorWarpRoomId_{0};
    uint16_t thorWarpSpawnX_{160};
    uint16_t thorWarpSpawnY_{144};
    uint16_t thorPendingBgmCmd_{0};
    uint8_t thorSoundCmdHi_{0};
    std::array<uint8_t, 1024> thorExtSat_{};
    bool lightCrusaderGodMode_{false};
    bool lightCrusaderDoubleJump_{false};
    bool lightCrusaderNoWind_{false};
    bool lightCrusaderNoIce_{false};
    bool lightCrusaderOpenDoors_{false};
    bool debugOneShot_{false};
    bool lcDoubleJumpUsed_{false};
    uint8_t lcMapScreenLatch_{0};
    uint16_t lcMenuTarget_{0};
    uint16_t lcXyzPressed_{0};
    uint16_t lcXyzLatched_{0};
    uint16_t lcPrevXyzBits_{0};

    std::array<uint8_t, 65536> workRam_{};
    std::array<uint8_t, 8192> sram_{};
    bool sramDirty_{false};
    uint32_t sramDirtySlotMask_{0};

    bool sramEnabled_{true};
    bool sramWritable_{true};
    uint32_t tmssRegister_{0};

    uint8_t ioData1_{0x7F};
    uint8_t ioData2_{0x7F};
    uint8_t ioDataExt_{0x7F};
    uint8_t ioCtrl1_{0x00};
    uint8_t ioCtrl2_{0x00};
    uint8_t ioCtrlExt_{0x00};
    uint16_t pad1Buttons_{0};
    bool pad1SixButtonMode_{false};
    uint8_t pad1ThCounter_{0};
    uint8_t pad1IdleLines_{0};
    uint32_t godModeDamageSeq_{0};
    uint32_t thorGodSpSeq_{0};
    uint32_t lcGodMagicSeq_{0};
    mutable uint32_t enemyHitSeq_{0};
};

} // namespace soleil
