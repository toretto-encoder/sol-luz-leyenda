#pragma once

#include <array>
#include <cstdint>
#include <string>

namespace soleil {

class Cpu68k;
class MemoryBus;
class RomImage;
class StateWriter;
class StateReader;

// Procesador de video VDP de Sega Mega Drive:
// - 64 KB VRAM, 64 colores CRAM (9-bit), 40 entradas VSRAM, 24 registros.
// - Renderizado linea a linea (scanline) para soportar efectos H-Int de Soleil.
// - Soporta Plane B, Plane A, Window, Sprites (con mascara X=0), HScroll por linea,
//   VScroll por columna de 2 celdas, modos H40/H32, DMA y Shadow/Highlight.
class Vdp {
public:
    Vdp();

    void attachCpu(Cpu68k* cpu);
    void attachWorkRam(const uint8_t* workRam);
    void attachRom(const RomImage* rom);
    void reset();

    void setPalMode(bool isPal);
    void setVBlank(bool active);
    void setHBlank(bool active);
    void setScanline(int line);
    bool isH40() const;
    bool isHIntEnabled() const;
    bool isSoleilMapActive() const;
    bool isThorMapActive() const;
    bool isLightCrusaderMapActive() const;
    bool isScreenVisible() const;
    int getInGameMenuHintMode() const;
    void setLightCrusaderMapScreenActive(bool active);
    std::string lightCrusaderBossDiagLine() const;
    bool isSoleilWorldMap() const;
    int soleilMapWidthPx() const;
    int soleilMapHeightPx() const;

    void clearFramebuffer(uint8_t* rgbaOut, int outW, int outH) const;
    void onFrameStart(uint8_t* rgbaOut, int outW, int outH);
    void prepareFrameMapContext();
    void onActiveScanlineEnd(int scanline);
    void onVBlankStart();

    uint16_t readData16();
    uint16_t readControl16();
    uint16_t readHvCounter16() const;

    void writeData16(uint16_t value);
    void writeControl16(uint16_t value, MemoryBus& bus);

    void renderScanline(int mdY, uint8_t* rgbaOut, int outW, int outH) const;

    void saveState(StateWriter& w) const;
    bool loadState(StateReader& r);

    static void decodeMdColor(uint16_t mdColor, uint8_t& r, uint8_t& g, uint8_t& b);

private:
    enum class SoleilOobMode : uint8_t {
        Black = 0,
        SolidColor,
        FillExteriorMeta,
        BossSpikes,
        PulpoCliff,
        LeviatanWalls,
        FinalBossCosmic,
        JailDarkBricks,
        CabinColumn,
        PatosoArena,
        MarionetaArena,
        RepeatBorder32Px
    };

    struct SoleilMapContext {
        bool active{false};
        bool targetPlaneB{false};
        bool isWorldMap{false};
        bool planeBDisabled{false};
        bool clampPlaneBVertical{false};
        int planeBSkyShiftY{0};
        int planeBBottomRowY{240};
        bool extendPlaneBOnly{false};
        bool widenForegroundCanopy{false};
        uint8_t widenWindOverlayMode{0};
        SoleilOobMode oobMode{SoleilOobMode::Black};
        uint8_t oobSubMode{0};
        int mapWidthPx{0};
        int mapHeightPx{0};
        int viewMinX{0};
        int viewMaxX{0};
        int viewMinY{0};
        int viewMaxY{0};
        int rowStrideBytes{0};
        uint16_t metatileMask{0x03FFU};
        int baseCamX{0};
        int baseCamY{0};
        int baseHScroll{0};
        int baseVScroll{0};
        int fgParallaxDiv{1};
        int fgCamMinX{0};
        int fgCamMaxX{0};
        uint8_t oobColorIdx{0};
        bool oobHighPrio{false};
        bool oobUseSolidRgba{false};
        uint32_t oobSolidRgba{0xFF000000U};
    };

    enum class MenuWallMode : uint8_t {
        None = 0,
        PauseBricks,
        FileSelectGrid
    };

    struct ThorPlaneState {
        bool active{false};
        bool wrap{false};
        uint16_t wramOffset{0};
        int mapWTiles{0};
        int mapHTiles{0};
        int mapWidthPx{0};
        int mapHeightPx{0};
        int rowShift{0};
        int baseCamX{0};
        int baseCamY{0};
        int baseHScroll{0};
        int baseVScroll{0};
    };

    struct ThorBottomExit {
        int xMin{0};
        int xMax{0};
        int yBottom{0};
    };

    struct ThorMapContext {
        bool active{false};
        bool primaryIsPlaneB{false};
        bool useSavedWram{false};
        bool planeADisabled{false};
        bool planeBDisabled{false};
        bool planeAStaticWrap{false};
        bool planeBStaticWrap{false};
        bool extendRightBay16{false};
        bool extend0C06Sides{false};
        bool openLeftPlaneB{false};
        bool openRightPlaneB{false};
        bool openTopPlaneB{false};
        bool clampTopPlaneB{false};
        bool clampTopPlaneBTile{false};
        bool stretchTopPlaneB0012{false};
        bool solidLeft{false};
        bool solidRight{false};
        bool solidTop{false};
        bool solidBottom{false};
        bool clampBottomNoFade{false};
        int bottomRepeatMinX{0};
        int bottomRepeatMaxX{0};
        uint16_t roomId{0xFFFFU};
        int viewMinX{0};
        int viewMaxX{0};
        int viewMinY{0};
        int viewMaxY{0};
        bool oobUseSolidRgba{false};
        uint32_t oobSolidRgba{0xFF000000U};
        bool oobUseDarkColor{false};
        uint8_t oobColorIdx{0};
        bool oobHighPrio{false};
        int bottomExitCount{0};
        std::array<ThorBottomExit, 4> bottomExits{};
        ThorPlaneState planeA{};
        ThorPlaneState planeB{};
    };

    struct LightCrusaderMapContext {
        bool active{false};
        bool planeAActive{false};
        bool planeABossVram{false};
        bool planeABossHidden{false};
        bool planeABossHInt{false};
        bool planeABossDragon{false};
        bool planeBActive{false};
        bool hasTopHud{false};
        int bossParkedH{0};
        int bossRealH{0};
        int bossRealY{0};
        int baseCamXA{0};
        int baseCamYA{0};
        int baseHScrollA{0};
        int baseVScrollA{0};
        int baseCamXB{0};
        int baseCamYB{0};
        int baseHScrollB{0};
        int baseVScrollB{0};
        mutable bool bottomMaskComputed{false};
        mutable std::array<uint8_t, 40 * 8> bottomReachable{};
    };

    void executeDma(MemoryBus& bus);
    void advanceAddress();
    uint16_t readVramWord(uint16_t addr) const;
    void writeVramWord(uint16_t addr, uint16_t value);
    void writeCramColor(uint8_t index, uint16_t mdColor9Bit);
    uint16_t readWramWord(uint16_t addr) const;
    uint32_t readWramLong(uint16_t addr) const;
    bool isVramTileBlank(uint16_t entry) const;
    void snapshotThorPlaneWram(const ThorPlaneState& plane);
    uint16_t sampleThorPlaneTile(const ThorPlaneState& plane,
                                 int worldX,
                                 int worldY,
                                 const uint8_t* wramSrc) const;
    int verifyThorPlaneCandidate(const ThorPlaneState& plane,
                                 int candCamX,
                                 int candCamY,
                                 uint16_t planeBase,
                                 int actualHScroll,
                                 int actualVScroll,
                                 bool allowBlankOnly,
                                 const uint8_t* wramSrc) const;
    bool tryActivateThorPlane(uint16_t structAddr,
                              uint16_t planeBase,
                              int actualHScroll,
                              int actualVScroll,
                              bool isPrimary,
                              bool allowBlankOnly,
                              const ThorPlaneState& prevPlane,
                              ThorPlaneState& outPlane) const;
    void prepareThorFrameContext(const ThorMapContext& prevThorCtx);
    uint16_t sampleLightCrusaderTile(uint16_t gridAddr,
                                     int worldX,
                                     int worldY,
                                     const uint8_t* wramSrc) const;
    int verifyLightCrusaderPlane(uint16_t gridAddr,
                                 int candCamX,
                                 int candCamY,
                                 uint16_t planeBase,
                                 int actualHScroll,
                                 int actualVScroll,
                                 bool allowZeroNonZero,
                                 bool strictFallback,
                                 const uint8_t* wramSrc) const;
    void computeLightCrusaderBottomMask(int originXA,
                                        int baseYA,
                                        int originXB,
                                        int baseYB,
                                        const uint8_t* wramSrc) const;
    bool tryActivateLightCrusaderPlane(uint16_t gridAddr,
                                       uint16_t planeBase,
                                       int actualHScroll,
                                       int actualVScroll,
                                       int wramCamX,
                                       int wramCamY,
                                       bool prevActive,
                                       int prevCamX,
                                       int prevCamY,
                                       int prevHScroll,
                                       int prevVScroll,
                                       bool allowZeroNonZero,
                                       bool hasRefCam,
                                       int refCamX,
                                       int refCamY,
                                       const uint8_t* wramSrc,
                                       int& outCamX,
                                       int& outCamY,
                                       int& outHScroll,
                                       int& outVScroll) const;
    void prepareLightCrusaderFrameContext(const LightCrusaderMapContext& prevLcCtx);
    uint16_t sampleSoleilMetatile(uint16_t metaIdx, int fineX16, int fineY16) const;
    uint16_t sampleSoleilMapTile(int worldX,
                                 int worldY,
                                 int mapWidthPx,
                                 int mapHeightPx,
                                 int rowStrideBytes,
                                 uint16_t metatileMask) const;
    uint16_t sampleSoleilOobTile(int worldX, int worldY) const;
    uint16_t sampleSoleilWorldMapPlaneB(int worldX, int worldY) const;
    bool verifySoleilWorldMapPlaneB(int candCamX,
                                    int candCamY,
                                    uint16_t planeBBase,
                                    int hScrollB,
                                    int vScrollB) const;
    int verifySoleilCandidate(int candCamX,
                              int candCamY,
                              int mapWidthPx,
                              int mapHeightPx,
                              int rowStrideBytes,
                              uint16_t metatileMask,
                              uint16_t planeBase,
                              int actualHScroll,
                              int actualVScroll) const;
    void computeSoleilOobStyle(uint16_t roomId,
                               int mapWidthPx,
                               int mapHeightPx,
                               int rowStrideBytes,
                               uint16_t metatileMask,
                               int viewMinX,
                               int viewMaxX,
                               int viewMinY,
                               int viewMaxY,
                               bool isWorldMap,
                               SoleilOobMode& outMode,
                               uint8_t& outSubMode,
                               uint8_t& outColorIdx,
                               bool& outHighPrio,
                               bool& outUseSolidRgba,
                               uint32_t& outSolidRgba) const;
    bool tryActivateSoleilMap(int mapWidthPx,
                              int mapHeightPx,
                              int rowStrideBytes,
                              uint16_t metatileMask,
                              bool targetPlaneB,
                              bool isWorldMap,
                              uint16_t planeBase,
                              int actualHScroll,
                              int actualVScroll,
                              const SoleilMapContext& prevCtx);
    void sampleActiveLayerRgb(int mdX, int mdY, uint8_t& outR, uint8_t& outG, uint8_t& outB) const;
    void detectUniformBorderColor();
    void detectPauseMenuWall(uint16_t windowBase, int windowWTiles);
    void detectFileSelectWall(uint16_t planeBBase, int planeWTiles, int planeHTiles, int hScrollB, int vScrollB);
    static void remapFileSelectPlaneBTile(int tx, int ty, int& outSrcTx, int& outSrcTy);
    void renderMenuWallPixel(int mdX, int mdY, uint8_t& outR, uint8_t& outG, uint8_t& outB) const;

    Cpu68k* cpu_{nullptr};
    const uint8_t* workRam_{nullptr};
    const RomImage* rom_{nullptr};
    SoleilMapContext mapCtx_{};
    ThorMapContext thorCtx_{};
    LightCrusaderMapContext lcCtx_{};
    bool lcMapScreenActive_{false};
    bool lcHasSavedWram_{false};
    std::array<uint8_t, 65536> lcSavedWram_{};
    uint32_t thorAnimTick_{0};
    std::array<uint8_t, 65536> thorSavedWram_{};
    MenuWallMode menuWallMode_{MenuWallMode::None};
    bool fileSelectExpandFrame_{false};
    std::array<uint16_t, 4> menuWallTiles_{};
    int menuWallScrollX_{0};
    int menuWallScrollY_{0};
    std::array<uint8_t, 3> borderRgb_{0, 0, 0};

    std::array<uint8_t, 65536> vram_{};
    std::array<uint16_t, 64> cram_{};
    std::array<std::array<uint32_t, 64>, 3> cramRgba_{};
    std::array<uint16_t, 40> vsram_{};
    std::array<uint8_t, 24> regs_{};

    bool palMode_{true};
    bool vblankActive_{false};
    bool hblankActive_{false};
    bool vIntFlag_{false};
    int currentScanline_{0};
    int hIntCounter_{0};

    bool controlLatch_{false};
    uint16_t firstControlWord_{0};
    uint8_t commandCode_{0};
    uint16_t addressReg_{0};
    bool dmaFillPending_{false};
};

} // namespace soleil
