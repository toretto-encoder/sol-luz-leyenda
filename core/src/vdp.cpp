#include "soleil/vdp.h"

#include "soleil/cpu_68k.h"
#include "soleil/memory_bus.h"
#include "soleil/rom.h"
#include "soleil/state_stream.h"

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace soleil {

Vdp::Vdp() {
    reset();
}

void Vdp::attachCpu(Cpu68k* cpu) {
    cpu_ = cpu;
}

void Vdp::attachWorkRam(const uint8_t* workRam) {
    workRam_ = workRam;
}

void Vdp::attachRom(const RomImage* rom) {
    rom_ = rom;
}

void Vdp::reset() {
    vram_.fill(0);
    cram_.fill(0);
    cramRgba_[0].fill(0xFF000000U);
    cramRgba_[1].fill(0xFF000000U);
    cramRgba_[2].fill(0xFF808080U);
    vsram_.fill(0);
    regs_.fill(0);
    mapCtx_ = {};
    thorCtx_ = {};
    lcCtx_ = {};
    lcMapScreenActive_ = false;
    lcHasSavedWram_ = false;
    lcSavedWram_.fill(0);
    thorAnimTick_ = 0;
    thorSavedWram_.fill(0);
    menuWallMode_ = MenuWallMode::None;
    fileSelectExpandFrame_ = false;
    menuWallTiles_.fill(0);
    menuWallScrollX_ = 0;
    menuWallScrollY_ = 0;
    borderRgb_ = {0, 0, 0};

    regs_[15] = 0x02; // Auto-incremento por defecto

    vblankActive_ = false;
    hblankActive_ = false;
    vIntFlag_ = false;
    currentScanline_ = 0;
    hIntCounter_ = 0;

    controlLatch_ = false;
    firstControlWord_ = 0;
    commandCode_ = 0;
    addressReg_ = 0;
    dmaFillPending_ = false;
}

void Vdp::setPalMode(bool isPal) {
    palMode_ = isPal;
}

void Vdp::setVBlank(bool active) {
    vblankActive_ = active;
}

void Vdp::setHBlank(bool active) {
    hblankActive_ = active;
}

void Vdp::setScanline(int line) {
    currentScanline_ = line;
}

bool Vdp::isH40() const {
    return (regs_[12] & 0x01U) != 0U;
}

bool Vdp::isHIntEnabled() const {
    return (regs_[0] & 0x10U) != 0U;
}

bool Vdp::isSoleilMapActive() const {
    return mapCtx_.active;
}

bool Vdp::isThorMapActive() const {
    return thorCtx_.active;
}

bool Vdp::isLightCrusaderMapActive() const {
    return lcCtx_.active;
}

bool Vdp::isScreenVisible() const {
    if ((regs_[1] & 0x40U) == 0U) {
        return false;
    }
    for (int i = 0; i < 64; ++i) {
        if ((cram_[i] & 0x0EEEU) != 0U) {
            return true;
        }
    }
    return false;
}

int Vdp::getInGameMenuHintMode() const {
    // 0 = oculta
    // 1 = [Aceptar] (Soleil)
    // 2 = [Aceptar] · [Atrás] (Thor diario/pausa/menús; LC selector, submenús desde MENU, diálogos SI/NO)
    // 3 = [Aceptar] · [START] Volver (LC MENU principal y accesos directos Inventario/Magia)
    // 4 = [START] Volver (LC Mapa abierto por acceso directo)
    // 5 = [Atrás] (LC Mapa abierto desde MENU de pausa)
    if (rom_ == nullptr || !rom_->isLoaded() || workRam_ == nullptr) {
        return 0;
    }
    if ((regs_[1] & 0x40U) == 0U) {
        return 0;
    }
    const GameId gid = rom_->header().gameId;
    if (gid == GameId::Soleil) {
        return (menuWallMode_ != MenuWallMode::None) ? 1 : 0;
    }
    if (gid == GameId::StoryOfThor) {
        const uint16_t mainState = readWramWord(0x10AEU);
        const bool inDemoMode = (workRam_[0x1996U] != 0U);
        if (inDemoMode) {
            return 0;
        }
        // Selector de Diario (Diary 1..4 / Copy / Delete, rutina 0x04C6..0x06D6):
        // Corre dentro de mainState == 0x000C antes de cargar el mapa (!thorCtx_.active)
        // y es la ÚNICA pantalla fuera de mapa que activa Shadow/Highlight en VDP reg 12
        // (0x8C89 al entrar en 0x05AC; 0x8C81 al salir en 0x060C hacia título y en 0x06D6 hacia intro/juego).
        // Así NO sale en PRESS START (mainState == 0x0004) ni en la intro de la cueva (reg12 == 0x81).
        const bool shadowHighlightOn = (regs_[12] & 0x08U) != 0U;
        if (mainState == 0x000CU && !thorCtx_.active && shadowHighlightOn) {
            return 2;
        }
        // Menú real de pausa / armas / objetos / mapa / guardar durante partida (0x3CE0..0x3ED8):
        // Al entrar activa $FF185D=0xFF y desactiva la entidad de Ali ($FF19E8 = 0x0000 en 0x3D44);
        // al salir restaura $FF19E8 = 0x0002 (0x3EAE) y limpia $FF185D.
        // Los diálogos de texto (Rey, Princesa, NPCs en 0xC9E0) activan $FF185D pero mantienen
        // a Ali activo en pantalla ($FF19E8 != 0), así que nunca disparan la pastilla.
        const bool inRealMenu = (workRam_[0x185DU] != 0U) && (readWramWord(0x19E8U) == 0U);
        if ((mainState == 0x0008U || mainState == 0x000CU) && thorCtx_.active && inRealMenu) {
            return 2;
        }
        return 0;
    }
    if (gid == GameId::LightCrusader) {
        const uint16_t mainMode = readWramWord(0xEA04U);
        const uint8_t ea06 = static_cast<uint8_t>(readWramWord(0xEA06U) & 0xFFU);
        // Selector de partida (0x10 = EMPEZAR/COPIAR/BORRAR, 0x14 = submenús de archivo);
        // omitir 0x0C (título), 0x18 (cinemática/créditos de intro) y 0x20 (secuencias en motor).
        if (mainMode == 0x0010U || mainMode == 0x0014U) {
            return 2;
        }
        if (mainMode == 0x001CU) {
            // Menu de pausa y todos sus submenus (ea06 == 0x14..0x1A):
            // $FFEC12 = profundidad de pila (0 = raiz, 4+ = submenu);
            // $FFEC14 + depth = puntero de pantalla activa actual.
            if (ea06 >= 0x14U && ea06 <= 0x1AU) {
                const uint16_t depth = readWramWord(0xEC12U);
                const uint16_t ptrAddr = static_cast<uint16_t>(0xEC14U + (depth & 0x001CU));
                const uint32_t activeScreen = (static_cast<uint32_t>(readWramWord(ptrAddr)) << 16) |
                                              static_cast<uint32_t>(readWramWord(static_cast<uint16_t>(ptrAddr + 2U)));
                const bool isMap = (activeScreen == 0x00027172U);
                if (depth == 0U) {
                    return isMap ? 4 : 3;
                }
                return isMap ? 5 : 2;
            }
            // Solo dialogos interactivos SI/NO (estados 0x0E..0x12) y selectores (0x14..0x18)
            // del objeto cuadro de texto activo ($EB88 / $EB8A, estado en +0x08).
            auto isInteractiveLcDialog = [&](uint16_t objAddr) -> bool {
                if (objAddr < 0xC000U || objAddr > 0xFFF0U) {
                    return false;
                }
                const uint16_t st = readWramWord(static_cast<uint16_t>(objAddr + 8U));
                return (st >= 0x000EU && st <= 0x0018U);
            };
            if (isInteractiveLcDialog(readWramWord(0xEB88U)) ||
                isInteractiveLcDialog(readWramWord(0xEB8AU))) {
                return 2;
            }
        }
    }
    return 0;
}

void Vdp::setLightCrusaderMapScreenActive(bool active) {
    lcMapScreenActive_ = active;
}

std::string Vdp::lightCrusaderBossDiagLine() const {
    if (workRam_ == nullptr) {
        return {};
    }
    const uint16_t hScrollBase = static_cast<uint16_t>((regs_[13] & 0x3FU) << 10);
    auto readHScrollA = [&](int y) -> uint16_t {
        uint16_t off = 0;
        switch (regs_[11] & 0x03U) {
            case 0x01: off = static_cast<uint16_t>((y & 7) * 4); break;
            case 0x02: off = static_cast<uint16_t>((y & ~7) * 4); break;
            case 0x03: off = static_cast<uint16_t>(y * 4); break;
            default: break;
        }
        return static_cast<uint16_t>(readVramWord(static_cast<uint16_t>(hScrollBase + off)) & 0x03FFU);
    };
    char buf[192];
    std::snprintf(buf, sizeof(buf),
                  "B:%d/%d/%d/%d R11=%02X EA=%04X,%04X EB=%04X,%04X E8=%04X,%04X F=%04X,%02X H=%03X/%03X/%03X V=%03X/%03X",
                  lcCtx_.planeAActive ? 1 : 0,
                  lcCtx_.planeBActive ? 1 : 0,
                  lcCtx_.planeABossVram ? 1 : 0,
                  lcCtx_.planeABossHidden ? 1 : 0,
                  static_cast<unsigned>(regs_[11]),
                  static_cast<unsigned>(readWramWord(0xEA22U)),
                  static_cast<unsigned>(readWramWord(0xEA26U)),
                  static_cast<unsigned>(readWramWord(0xEA3AU)),
                  static_cast<unsigned>(readWramWord(0xEA3EU)),
                  static_cast<unsigned>(readWramWord(0xE874U)),
                  static_cast<unsigned>(readWramWord(0xE876U)),
                  static_cast<unsigned>(readWramWord(0xE882U)),
                  static_cast<unsigned>(workRam_[0xE878U]),
                  static_cast<unsigned>(readHScrollA(40)),
                  static_cast<unsigned>(readHScrollA(112)),
                  static_cast<unsigned>(readHScrollA(184)),
                  static_cast<unsigned>(vsram_[0] & 0x03FFU),
                  static_cast<unsigned>(vsram_[1] & 0x03FFU));
    return std::string(buf);
}

bool Vdp::isSoleilWorldMap() const {
    return mapCtx_.active && mapCtx_.isWorldMap;
}

int Vdp::soleilMapWidthPx() const {
    return mapCtx_.mapWidthPx;
}

int Vdp::soleilMapHeightPx() const {
    return mapCtx_.mapHeightPx;
}

uint16_t Vdp::readVramWord(uint16_t addr) const {
    const uint16_t aligned = static_cast<uint16_t>(addr & 0xFFFEU);
    return static_cast<uint16_t>((static_cast<uint16_t>(vram_[aligned]) << 8) |
                                 vram_[static_cast<uint16_t>(aligned + 1U)]);
}

uint16_t Vdp::readWramWord(uint16_t addr) const {
    if (workRam_ == nullptr) {
        return 0;
    }
    const uint16_t aligned = static_cast<uint16_t>(addr & 0xFFFEU);
    return static_cast<uint16_t>((static_cast<uint16_t>(workRam_[aligned]) << 8) |
                                 workRam_[static_cast<uint16_t>(aligned + 1U)]);
}

uint32_t Vdp::readWramLong(uint16_t addr) const {
    const uint32_t hi = readWramWord(addr);
    const uint32_t lo = readWramWord(static_cast<uint16_t>(addr + 2U));
    return (hi << 16) | lo;
}

bool Vdp::isVramTileBlank(uint16_t entry) const {
    const uint16_t tileIdx = entry & 0x07FFU;
    const uint32_t tileByteBase = static_cast<uint32_t>(tileIdx) * 32U;
    for (uint32_t i = 0; i < 32U; ++i) {
        if (vram_[static_cast<uint16_t>(tileByteBase + i)] != 0U) {
            return false;
        }
    }
    return true;
}

void Vdp::snapshotThorPlaneWram(const ThorPlaneState& plane) {
    if (!plane.active || workRam_ == nullptr || plane.mapHTiles <= 0 ||
        plane.rowShift < 6 || plane.rowShift > 11) {
        return;
    }
    const uint32_t start = static_cast<uint32_t>(plane.wramOffset);
    const uint32_t byteLen = static_cast<uint32_t>(plane.mapHTiles) << plane.rowShift;
    if (start < 0x10000U && byteLen > 0U) {
        const uint32_t clampedLen = std::min(byteLen, 0x10000U - start);
        std::memcpy(thorSavedWram_.data() + start, workRam_ + start, clampedLen);
    }
}

uint16_t Vdp::sampleThorPlaneTile(const ThorPlaneState& plane,
                                  int worldX,
                                  int worldY,
                                  const uint8_t* wramSrc) const {
    if (!plane.active || wramSrc == nullptr || plane.mapWTiles <= 0 || plane.mapHTiles <= 0) {
        return 0U;
    }
    auto floorDiv8 = [](int v) -> int {
        return (v >= 0) ? (v >> 3) : -((-v + 7) >> 3);
    };
    int tx = floorDiv8(worldX);
    int ty = floorDiv8(worldY);
    if (plane.wrap) {
        tx %= plane.mapWTiles;
        if (tx < 0) {
            tx += plane.mapWTiles;
        }
        ty %= plane.mapHTiles;
        if (ty < 0) {
            ty += plane.mapHTiles;
        }
    } else {
        if (tx < 0 || tx >= plane.mapWTiles || ty < 0 || ty >= plane.mapHTiles) {
            return 0U;
        }
    }
    const uint32_t off = static_cast<uint32_t>(plane.wramOffset) +
                         (static_cast<uint32_t>(ty) << plane.rowShift) +
                         static_cast<uint32_t>(tx) * 2U;
    if (off + 1U >= 0x10000U) {
        return 0U;
    }
    const uint16_t aligned = static_cast<uint16_t>(off & 0xFFFEU);
    return static_cast<uint16_t>((static_cast<uint16_t>(wramSrc[aligned]) << 8) |
                                 wramSrc[static_cast<uint16_t>(aligned + 1U)]);
}

int Vdp::verifyThorPlaneCandidate(const ThorPlaneState& plane,
                                  int candCamX,
                                  int candCamY,
                                  uint16_t planeBase,
                                  int actualHScroll,
                                  int actualVScroll,
                                  bool allowBlankOnly,
                                  const uint8_t* wramSrc) const {
    static constexpr int kSamples[18][2] = {
        {16, 32},  {48, 32},  {120, 32},  {200, 32},  {272, 32},  {304, 32},
        {16, 96},  {48, 96},  {120, 96},  {200, 96},  {272, 96},  {304, 96},
        {16, 160}, {48, 160}, {120, 160}, {200, 160}, {272, 160}, {304, 160}
    };

    int inBounds = 0;
    int matches = 0;
    int nonBlankMatches = 0;
    for (const auto& s : kSamples) {
        const int sx = s[0];
        const int sy = s[1];
        const int wx = candCamX + sx;
        const int wy = candCamY + sy;
        if (!plane.wrap &&
            (wx < 0 || wx >= plane.mapWidthPx || wy < 0 || wy >= plane.mapHeightPx)) {
            continue;
        }
        ++inBounds;
        const int vramWorldX = static_cast<int>(static_cast<uint32_t>(sx - actualHScroll) & 511U);
        const int vramWorldY = static_cast<int>(static_cast<uint32_t>(sy + actualVScroll) & 255U);
        const uint16_t vramEntry = readVramWord(static_cast<uint16_t>(
            planeBase + ((vramWorldY >> 3) * 64 + (vramWorldX >> 3)) * 2));
        const uint16_t wramEntry = sampleThorPlaneTile(plane, wx, wy, wramSrc);
        if (vramEntry == wramEntry) {
            ++matches;
            const uint16_t tileIdx = vramEntry & 0x07FFU;
            if (tileIdx != 0U && tileIdx != 0x0780U) {
                ++nonBlankMatches;
            }
        }
    }

    const int minRequired = std::max(4, (inBounds + 1) / 2);
    if (inBounds < 4 || matches < minRequired) {
        return -1;
    }
    if (allowBlankOnly) {
        if (inBounds >= 8 && matches >= (inBounds * 3) / 4) {
            return matches;
        }
        if (nonBlankMatches < 1) {
            return -1;
        }
        return matches;
    }
    if (nonBlankMatches < 2 && !(inBounds >= 8 && matches >= (inBounds * 3) / 4 && nonBlankMatches >= 1)) {
        return -1;
    }
    return matches;
}

bool Vdp::tryActivateThorPlane(uint16_t structAddr,
                               uint16_t planeBase,
                               int actualHScroll,
                               int actualVScroll,
                               bool isPrimary,
                               bool allowBlankOnly,
                               const ThorPlaneState& prevPlane,
                               ThorPlaneState& outPlane) const {
    outPlane = {};
    if (workRam_ == nullptr) {
        return false;
    }
    // Bit 0 de $27(a3) indica si este plano esta habilitado en la zona actual (0x00D972).
    if ((workRam_[static_cast<uint16_t>(structAddr + 0x27U)] & 0x01U) == 0U) {
        return false;
    }
    const uint32_t wramPtr = readWramLong(static_cast<uint16_t>(structAddr + 0x16U));
    if (wramPtr < 0x00FF3FA8U || wramPtr >= 0x00FFFFF0U) {
        return false;
    }
    const uint16_t wramOff = static_cast<uint16_t>(wramPtr & 0xFFFFU);
    const int mapWTiles = static_cast<int>(readWramWord(static_cast<uint16_t>(structAddr + 0x20U)));
    const int mapHTiles = static_cast<int>(readWramWord(static_cast<uint16_t>(structAddr + 0x22U)));
    const int rowShift = static_cast<int>(readWramWord(static_cast<uint16_t>(structAddr + 0x24U)));
    if (mapWTiles < 32 || mapWTiles > 512 || mapHTiles < 32 || mapHTiles > 512 ||
        rowShift < 6 || rowShift > 11) {
        return false;
    }
    const uint32_t strideBytes = 1U << rowShift;
    if (strideBytes < static_cast<uint32_t>(mapWTiles * 2) ||
        static_cast<uint32_t>(wramOff) + static_cast<uint32_t>(mapHTiles) * strideBytes > 0x10000U) {
        return false;
    }

    ThorPlaneState cand{};
    cand.active = true;
    cand.wrap = !isPrimary || ((workRam_[static_cast<uint16_t>(structAddr + 0x27U)] & 0x02U) != 0U);
    cand.wramOffset = wramOff;
    cand.mapWTiles = mapWTiles;
    cand.mapHTiles = mapHTiles;
    cand.mapWidthPx = mapWTiles * 8;
    cand.mapHeightPx = mapHTiles * 8;
    cand.rowShift = rowShift;

    const int actualH = (-actualHScroll) & 511;
    const int actualV = actualVScroll & 255;

    int bestScore = -1;
    int bestCamX = 0;
    int bestCamY = 0;

    auto consider = [&](int cx, int cy) {
        const int score = verifyThorPlaneCandidate(cand, cx, cy, planeBase, actualHScroll, actualVScroll,
                                                   allowBlankOnly, workRam_);
        if (score > bestScore) {
            bestScore = score;
            bestCamX = cx;
            bestCamY = cy;
        }
    };

    // 1) Prediccion continua desde el fotograma anterior via delta de scroll del VDP
    if (prevPlane.active &&
        prevPlane.wramOffset == cand.wramOffset &&
        prevPlane.mapWTiles == cand.mapWTiles &&
        prevPlane.mapHTiles == cand.mapHTiles &&
        prevPlane.rowShift == cand.rowShift &&
        prevPlane.wrap == cand.wrap) {
        int stepH = (actualH - prevPlane.baseHScroll) & 511;
        if (stepH >= 256) {
            stepH -= 512;
        }
        int stepV = (actualV - prevPlane.baseVScroll) & 255;
        if (stepV >= 128) {
            stepV -= 256;
        }
        if (std::abs(stepH) <= 64 && std::abs(stepV) <= 64) {
            consider(prevPlane.baseCamX + stepH, prevPlane.baseCamY + stepV);
        }
    }

    // 2) Candidato directo a partir de $00(a3)/$04(a3) y desfase de 1 frame entre WRAM y VDP
    const int camX = static_cast<int>(static_cast<int16_t>(readWramWord(structAddr)));
    const int camY = static_cast<int>(static_cast<int16_t>(readWramWord(static_cast<uint16_t>(structAddr + 0x04U))));
    const int wramH = (-static_cast<int>(readWramWord(static_cast<uint16_t>(structAddr + 0x0EU)))) & 511;
    const int wramV = static_cast<int>(readWramWord(static_cast<uint16_t>(structAddr + 0x10U))) & 255;
    int deltaH = (actualH - wramH) & 511;
    if (deltaH >= 256) {
        deltaH -= 512;
    }
    int deltaV = (actualV - wramV) & 255;
    if (deltaV >= 128) {
        deltaV -= 256;
    }

    if (std::abs(deltaH) <= 160 && std::abs(deltaV) <= 128) {
        const int primaryX = camX + deltaH;
        const int primaryY = camY + deltaV;
        consider(primaryX, primaryY);
        if (bestScore < 0) {
            consider(camX, camY);
        }
        if (bestScore < 0) {
            static constexpr int kOffsets[3] = {0, -8, 8};
            for (int oy : kOffsets) {
                for (int ox : kOffsets) {
                    if (ox == 0 && oy == 0) {
                        continue;
                    }
                    consider(primaryX + ox, primaryY + oy);
                }
            }
        }
    } else {
        consider(camX, camY);
    }

    if (bestScore < 0) {
        return false;
    }

    cand.baseCamX = bestCamX;
    cand.baseCamY = bestCamY;
    cand.baseHScroll = actualH;
    cand.baseVScroll = actualV;
    outPlane = cand;
    return true;
}

void Vdp::prepareThorFrameContext(const ThorMapContext& prevThorCtx) {
    if (!isH40() || workRam_ == nullptr) {
        detectUniformBorderColor();
        return;
    }

    // Solo extender en modo de juego / demo ($FF10AE == 0x08 o 0x0C),
    // manteniendo centrados y limpios el titulo (0x00), diario (0x04) y final (0x10).
    const uint16_t mainState = readWramWord(0x10AEU);
    if (mainState != 0x0008U && mainState != 0x000CU) {
        detectUniformBorderColor();
        return;
    }

    const int winHPos = static_cast<int>(regs_[17] & 0x1FU) * 16;
    const bool winRight = (regs_[17] & 0x80U) != 0U;
    const int winVPos = static_cast<int>(regs_[18] & 0x1FU) * 8;
    const bool winDown = (regs_[18] & 0x80U) != 0U;
    const bool fullScreenWindow =
        (!winDown && winVPos >= 224) || (winDown && winVPos == 0) ||
        (!winRight && winHPos >= 320) || (winRight && winHPos == 0);
    if (fullScreenWindow || (regs_[11] & 0x04U) != 0U) {
        detectUniformBorderColor();
        return;
    }

    const int planeWTiles = ((regs_[16] & 0x03U) == 0x03U) ? 128 : (((regs_[16] & 0x03U) == 0x01U) ? 64 : 32);
    const int planeHTiles = (((regs_[16] >> 4) & 0x03U) == 0x03U) ? 128 : ((((regs_[16] >> 4) & 0x03U) == 0x01U) ? 64 : 32);
    if (planeWTiles != 64 || planeHTiles != 32) {
        detectUniformBorderColor();
        return;
    }

    const uint16_t planeABase = static_cast<uint16_t>((regs_[2] & 0x38U) << 10);
    const uint16_t planeBBase = static_cast<uint16_t>((regs_[4] & 0x07U) << 13);
    const uint16_t hScrollBase = static_cast<uint16_t>((regs_[13] & 0x3FU) << 10);
    constexpr int kMidY = 112;
    uint16_t hScrollOff = 0;
    switch (regs_[11] & 0x03U) {
        case 0x00: hScrollOff = 0; break;
        case 0x01: hScrollOff = static_cast<uint16_t>((kMidY & 7) * 4); break;
        case 0x02: hScrollOff = static_cast<uint16_t>((kMidY & ~7) * 4); break;
        case 0x03: hScrollOff = static_cast<uint16_t>(kMidY * 4); break;
        default: break;
    }
    const int hScrollA = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff)) & 0x03FFU);
    const int hScrollB = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff + 2U)) & 0x03FFU);
    const int vScrollA = static_cast<int>(vsram_[0] & 0x03FFU);
    const int vScrollB = static_cast<int>(vsram_[1] & 0x03FFU);

    const bool primaryIsPlaneB = (workRam_[0x16F0U] & 0x80U) != 0U;
    const uint8_t flagsA = workRam_[0x173DU];
    const uint8_t flagsB = workRam_[0x1765U];
    const bool planeADisabled = (flagsA & 0x01U) == 0U;
    const bool planeBDisabled = (flagsB & 0x01U) == 0U;

    ThorPlaneState pA{};
    ThorPlaneState pB{};
    bool okA = !planeADisabled &&
               tryActivateThorPlane(0x1716U, planeABase, hScrollA, vScrollA, !primaryIsPlaneB,
                                    primaryIsPlaneB, prevThorCtx.planeA, pA);
    bool okB = !planeBDisabled &&
               tryActivateThorPlane(0x173EU, planeBBase, hScrollB, vScrollB, primaryIsPlaneB,
                                    !primaryIsPlaneB, prevThorCtx.planeB, pB);

    // En zonas de cielo abierto con plataformas moviles (ej. 11-00 KOYA.CLIFF1 / 11-01 KOYA.CLIFF2),
    // el plano primario puede ser casi o totalmente transparente en pantalla mientras el plano
    // secundario (nubes/cielo) coincide con tiles reales no vacios contra VRAM.
    if (!primaryIsPlaneB && !okA && !planeADisabled && okB) {
        ThorPlaneState strictB{};
        if (tryActivateThorPlane(0x173EU, planeBBase, hScrollB, vScrollB, false,
                                 false, prevThorCtx.planeB, strictB)) {
            okA = tryActivateThorPlane(0x1716U, planeABase, hScrollA, vScrollA, true,
                                       true, prevThorCtx.planeA, pA);
        }
    } else if (primaryIsPlaneB && !okB && !planeBDisabled && okA) {
        ThorPlaneState strictA{};
        if (tryActivateThorPlane(0x1716U, planeABase, hScrollA, vScrollA, false,
                                 false, prevThorCtx.planeA, strictA)) {
            okB = tryActivateThorPlane(0x173EU, planeBBase, hScrollB, vScrollB, true,
                                       true, prevThorCtx.planeB, pB);
        }
    }

    const bool primaryOk = primaryIsPlaneB ? okB : okA;
    if (!primaryOk) {
        // Al cambiar de zona, Thor inicia un fade-out asincrono ($002E56) y acto seguido
        // limpia $FF1716/$FF173E y descomprime los tiles de la nueva zona sobre $FF3FA8+
        // ($00D604..$00D694) mientras la sala anterior sigue visible en VRAM fundiendose a negro.
        // Re-verificar la instantanea WRAM de la sala anterior contra la VRAM viva evita
        // que la imagen se recorte a 4:3 durante todo el fundido de cambio de zona.
        if (prevThorCtx.active) {
            auto reverifySavedPlane = [&](const ThorPlaneState& prevP,
                                          uint16_t planeBase,
                                          int actualHScroll,
                                          int actualVScroll,
                                          bool isPrimary,
                                          ThorPlaneState& outP) -> bool {
                outP = {};
                if (!prevP.active) {
                    return false;
                }
                const int actualH = (-actualHScroll) & 511;
                const int actualV = actualVScroll & 255;
                int stepH = (actualH - prevP.baseHScroll) & 511;
                if (stepH >= 256) {
                    stepH -= 512;
                }
                int stepV = (actualV - prevP.baseVScroll) & 255;
                if (stepV >= 128) {
                    stepV -= 256;
                }
                if (std::abs(stepH) > 64 || std::abs(stepV) > 64) {
                    return false;
                }
                const int candX = prevP.baseCamX + stepH;
                const int candY = prevP.baseCamY + stepV;
                if (verifyThorPlaneCandidate(prevP, candX, candY, planeBase, actualHScroll, actualVScroll,
                                             !isPrimary, thorSavedWram_.data()) < 0) {
                    return false;
                }
                outP = prevP;
                outP.baseCamX = candX;
                outP.baseCamY = candY;
                outP.baseHScroll = actualH;
                outP.baseVScroll = actualV;
                return true;
            };

            ThorPlaneState savedA{};
            ThorPlaneState savedB{};
            const bool savedOkA = !prevThorCtx.planeADisabled &&
                                  reverifySavedPlane(prevThorCtx.planeA, planeABase, hScrollA, vScrollA,
                                                     !prevThorCtx.primaryIsPlaneB, savedA);
            const bool savedOkB = !prevThorCtx.planeBDisabled &&
                                  reverifySavedPlane(prevThorCtx.planeB, planeBBase, hScrollB, vScrollB,
                                                     prevThorCtx.primaryIsPlaneB, savedB);
            if (prevThorCtx.primaryIsPlaneB ? savedOkB : savedOkA) {
                thorCtx_ = prevThorCtx;
                thorCtx_.useSavedWram = true;
                thorCtx_.planeA = savedA;
                thorCtx_.planeB = savedB;
                if (thorCtx_.oobUseSolidRgba) {
                    uint8_t r = 0, g = 0, b = 0;
                    sampleActiveLayerRgb(0, 4, r, g, b);
                    thorCtx_.oobSolidRgba = static_cast<uint32_t>(r) |
                                            (static_cast<uint32_t>(g) << 8) |
                                            (static_cast<uint32_t>(b) << 16) |
                                            0xFF000000U;
                }
                return;
            }
        }
        detectUniformBorderColor();
        return;
    }

    const ThorPlaneState& primary = primaryIsPlaneB ? pB : pA;
    const int maxCamX = static_cast<int>(readWramWord(0x177AU));
    const int maxCamY = static_cast<int>(readWramWord(0x177CU));

    thorCtx_.active = true;
    thorCtx_.primaryIsPlaneB = primaryIsPlaneB;
    thorCtx_.useSavedWram = false;
    thorCtx_.planeADisabled = planeADisabled;
    thorCtx_.planeBDisabled = planeBDisabled;
    thorCtx_.planeAStaticWrap = (flagsA & 0x02U) != 0U;
    thorCtx_.planeBStaticWrap = (flagsB & 0x02U) != 0U;
    thorCtx_.planeA = pA;
    thorCtx_.planeB = pB;
    snapshotThorPlaneWram(pA);
    snapshotThorPlaneWram(pB);
    thorCtx_.viewMinX = 0;
    thorCtx_.viewMaxX = std::clamp(maxCamX + 320, 320, primary.mapWidthPx);
    thorCtx_.viewMinY = 0;
    thorCtx_.viewMaxY = std::clamp(maxCamY + 240, 224, primary.mapHeightPx);

    const uint16_t roomId = readWramWord(0x0E40U);
    thorCtx_.roomId = roomId;
    // Jefe Final (0B-0F, "Bienvenido a la nada"): en 8:7 y 1:1 fijar los limites verticales al
    // cuadro activo 224 px para evitar que Plane B (f16=0303 envolvente) envuelva las columnas
    // azules inferiores (rows 27..31) encima de la frente del jefe.
    if (roomId == 0x0B0FU) {
        thorCtx_.viewMinY = std::max(thorCtx_.viewMinY, primary.baseCamY);
        thorCtx_.viewMaxY = std::min(thorCtx_.viewMaxY, primary.baseCamY + 224);
    }
    // Isla Secreta (12-00, UCHI.ISLAND): recortar a partir de wx=316 para ocultar los marcadores
    // rojo/amarillo de la columna derecha (wx=320..327) y fundir agua limpia en 16:9, 8:7 y 1:1,
    // manteniendo el alto vertical completo de la isla en 8:7 y 1:1.
    if (roomId == 0x1200U) {
        thorCtx_.viewMaxX = std::min(thorCtx_.viewMaxX, 316);
    }
    // Zona 07-04 (Jefe serpiente de piedra): Plane B (256x32 = 2048x256 px) es el pasillo
    // cuya bahia arquitectonica final de 16 tiles (cols 240..255: 2 pilares + hornacina con
    // estatua + suelo adoquinado de periodo 8) encaja sin costuras; Plane A (128x64) dibuja
    // la serpiente gigante (44 tiles = 352 px) sin recortarla en el borde derecho de 16:9.
    thorCtx_.extendRightBay16 = (roomId == 0x0704U) &&
                                primaryIsPlaneB &&
                                pB.active && pB.mapWTiles == 256;
    // Zona 0C-06 (Puente hacia la fortaleza): en esta sala el plano primario es Plane B ($FF173E);
    // continuar organicamente los 2 tiles (16 px) exteriores a izquierda y derecha para rellenar
    // 16:9 a pantalla completa (suelo marron abajo y muro de ladrillos de 16 px arriba) sin
    // franjas negras, sin parpadeo y sin saltos bruscos.
    thorCtx_.extend0C06Sides = (roomId == 0x0C06U) && primary.active;

    // Retoques verticales 1:1 y 8:7 (outH > 224; 4:3 y 16:9 100% intactos):
    // - clampTopPlaneB: evita el envoltorio vertical de Plane B (wyB < 0 -> franja blanca/lisa/corte)
    //   en los cielos exteriores 07-00..07-03, 00-15, 00-16, 00-18 y 00-19.
    // - clampTopPlaneBTile: repite el tile de 8 px en 00-19 para continuar el tramado del cielo.
    // - stretchTopPlaneB0012: en 00-12 escala proporcionalmente todo el valle de Plane B [0..104)
    //   hasta el borde superior (-offsetY..104), evitando tanto el corte como estirar 1 solo pixel.
    // - openTopPlaneB: en 07-00..07-03 elimina el estirado de almenas y el desvanecido superior,
    //   dejando el cielo azul continuo hasta arriba del todo.
    thorCtx_.clampTopPlaneB =
        (roomId == 0x0700U) || (roomId == 0x0701U) || (roomId == 0x0702U) || (roomId == 0x0703U) ||
        (roomId == 0x0015U) || (roomId == 0x0016U) ||
        (roomId == 0x0018U) || (roomId == 0x0019U);
    thorCtx_.clampTopPlaneBTile = (roomId == 0x0019U);
    thorCtx_.stretchTopPlaneB0012 = (roomId == 0x0012U);
    thorCtx_.openTopPlaneB =
        (roomId == 0x0700U) || (roomId == 0x0701U) || (roomId == 0x0702U) || (roomId == 0x0703U);

    // Detectar bordes abiertos donde Plane A es transparente y Plane B tiene fondo envolvente
    // real (ej. agua del foso a la izquierda en 0C-08 y a la derecha en 0C-0A): permitir que
    // Plane B continue a brillo completo hasta el borde real de 16:9 sin cortes ni oscurecerlo.
    thorCtx_.openLeftPlaneB = false;
    thorCtx_.openRightPlaneB = false;
    if (!primaryIsPlaneB && pA.active && pB.active && pB.wrap && !planeBDisabled) {
        const int camY = std::clamp(pA.baseCamY, 0, std::max(0, thorCtx_.viewMaxY - 224));
        int leftBlankA = 0;
        int leftNonBlankB = 0;
        int rightBlankA = 0;
        int rightNonBlankB = 0;
        constexpr int kRowSamples = 14;
        for (int i = 0; i < kRowSamples; ++i) {
            const int wyA = camY + i * 16 + 4;
            const int wyB = pB.baseCamY + i * 16 + 4;
            if (isVramTileBlank(sampleThorPlaneTile(pA, thorCtx_.viewMinX, wyA, workRam_))) {
                ++leftBlankA;
            }
            if (!isVramTileBlank(sampleThorPlaneTile(pB, pB.baseCamX - 24, wyB, workRam_))) {
                ++leftNonBlankB;
            }
            if (isVramTileBlank(sampleThorPlaneTile(pA, thorCtx_.viewMaxX - 1, wyA, workRam_))) {
                ++rightBlankA;
            }
            if (!isVramTileBlank(sampleThorPlaneTile(pB, pB.baseCamX + 344, wyB, workRam_))) {
                ++rightNonBlankB;
            }
        }
        thorCtx_.openLeftPlaneB = (leftBlankA >= 12 && leftNonBlankB >= 10);
        thorCtx_.openRightPlaneB = (rightBlankA >= 12 && rightNonBlankB >= 10);
    }

    // Interiores y salas cerradas de una pantalla (maxCamY == 0) rodeadas de un color de fondo
    // solido uniforme en ambos bordes laterales (ej. cabaña del anciano 0F-00, cabaña 0F-01,
    // salas interiores 06-xx): conservar ese mismo color solido a pantalla completa en 16:9, 8:7
    // y 1:1 sin degradado a negro. Se restringe a maxCamY == 0 para que pasillos verticales con
    // muros distintos arriba (como 0C-06 al acercarse a la fortaleza) mantengan siempre el
    // degradado suave constante de principio a fin sin saltos ni cambios bruscos.
    thorCtx_.solidLeft = false;
    thorCtx_.solidRight = false;
    thorCtx_.solidTop = false;
    thorCtx_.solidBottom = false;
    thorCtx_.clampBottomNoFade = false;
    thorCtx_.bottomRepeatMinX = 0;
    thorCtx_.bottomRepeatMaxX = 0;
    thorCtx_.oobUseSolidRgba = false;
    thorCtx_.oobSolidRgba = 0xFF000000U;
    if (maxCamY == 0 && !thorCtx_.extendRightBay16) {
        auto checkVerticalEdge = [&](int xA, int xB, uint8_t& outR, uint8_t& outG, uint8_t& outB) -> bool {
            sampleActiveLayerRgb(xA, 4, outR, outG, outB);
            for (int y = 4; y < 224; y += 8) {
                uint8_t r = 0, g = 0, b = 0;
                sampleActiveLayerRgb(xA, y, r, g, b);
                if (r != outR || g != outG || b != outB) {
                    return false;
                }
                sampleActiveLayerRgb(xB, y, r, g, b);
                if (r != outR || g != outG || b != outB) {
                    return false;
                }
            }
            return true;
        };
        auto checkHorizontalEdge = [&](int yA, int yB, uint8_t rRef, uint8_t gRef, uint8_t bRef) -> bool {
            for (int x = 4; x < 320; x += 8) {
                uint8_t r = 0, g = 0, b = 0;
                sampleActiveLayerRgb(x, yA, r, g, b);
                if (r != rRef || g != gRef || b != bRef) {
                    return false;
                }
                sampleActiveLayerRgb(x, yB, r, g, b);
                if (r != rRef || g != gRef || b != bRef) {
                    return false;
                }
            }
            return true;
        };

        uint8_t rL = 0, gL = 0, bL = 0;
        uint8_t rR = 0, gR = 0, bR = 0;
        if (checkVerticalEdge(0, 3, rL, gL, bL) &&
            checkVerticalEdge(316, 319, rR, gR, bR) &&
            rL == rR && gL == gR && bL == bR) {
            if (!thorCtx_.openLeftPlaneB) {
                thorCtx_.solidLeft = true;
            }
            if (!thorCtx_.openRightPlaneB) {
                thorCtx_.solidRight = true;
            }
            thorCtx_.solidTop = checkHorizontalEdge(0, 3, rL, gL, bL);
            thorCtx_.solidBottom = checkHorizontalEdge(220, 223, rL, gL, bL);
            thorCtx_.oobUseSolidRgba = true;
            thorCtx_.oobSolidRgba = static_cast<uint32_t>(rL) |
                                    (static_cast<uint32_t>(gL) << 8) |
                                    (static_cast<uint32_t>(bL) << 16) |
                                    0xFF000000U;
            if (thorCtx_.solidTop) {
                thorCtx_.viewMinY = std::max(thorCtx_.viewMinY, primary.baseCamY);
                // Salas interiores con fondo solido uniforme en laterales y arriba pero con
                // puerta/pasillo en el borde inferior (ej. 01-07): continuar la fila limite
                // inferior sin desvanecido a negro en 8:7 y 1:1.
                if (!thorCtx_.solidBottom) {
                    thorCtx_.clampBottomNoFade = true;
                }
            }
            if (thorCtx_.solidBottom) {
                thorCtx_.viewMaxY = std::min(thorCtx_.viewMaxY, primary.baseCamY + 224);
            }
        }
    }
    // Sala 01-07 (Santuario Dytto): fondo turquesa solido arriba (muestreado en vivo desde (0,4))
    // y abajo turquesa solido a ambos lados repitiendo solo el pasillo de la puerta (x=128..191).
    if (roomId == 0x0107U) {
        uint8_t r = 0, g = 0, b = 0;
        sampleActiveLayerRgb(0, 4, r, g, b);
        thorCtx_.oobUseSolidRgba = true;
        thorCtx_.oobSolidRgba = static_cast<uint32_t>(r) |
                                (static_cast<uint32_t>(g) << 8) |
                                (static_cast<uint32_t>(b) << 16) |
                                0xFF000000U;
        thorCtx_.solidTop = true;
        thorCtx_.clampBottomNoFade = true;
        thorCtx_.bottomRepeatMinX = 128;
        thorCtx_.bottomRepeatMaxX = 192;
    }
    // Sala 0E-04 (Sala de los 3 libros en el Palacio): marco gris oscuro uniforme arriba y en los
    // laterales inferiores, repitiendo solo el suelo de la salida central (x=136..183).
    if (roomId == 0x0E04U) {
        thorCtx_.solidTop = true;
        thorCtx_.clampBottomNoFade = true;
        thorCtx_.bottomRepeatMinX = 136;
        thorCtx_.bottomRepeatMaxX = 184;
    }
    // Zona 07-04 (Jefe serpiente de piedra): en 1:1 y 8:7 expandir el fondo verde oscuro uniforme
    // arriba y abajo sin desvanecidos y tapar el trozo de mandibula que asoma por debajo de mdY=224,
    // manteniendo 4:3 y 16:9 (extendRightBay16) 100% intactos.
    if (roomId == 0x0704U && thorCtx_.extendRightBay16) {
        uint8_t r = 0, g = 0, b = 0;
        sampleActiveLayerRgb(0, 4, r, g, b);
        thorCtx_.oobUseSolidRgba = true;
        thorCtx_.oobSolidRgba = static_cast<uint32_t>(r) |
                                (static_cast<uint32_t>(g) << 8) |
                                (static_cast<uint32_t>(b) << 16) |
                                0xFF000000U;
        thorCtx_.solidTop = true;
        thorCtx_.solidBottom = true;
        thorCtx_.viewMinY = std::max(thorCtx_.viewMinY, primary.baseCamY);
        thorCtx_.viewMaxY = std::min(thorCtx_.viewMaxY, primary.baseCamY + 224);
    }

    // Ayuda visual sutil para salidas por el borde inferior (Opcion A — haz de luz calida en el
    // suelo): solo se activa en 4:3 y 16:9 (224 px de alto, donde el recorte de 60 Hz oculta los
    // 16 px inferiores de las puertas PAL 240p). En 8:7 (262 px) y 1:1 (298 px) el hueco real de
    // salida ya es 100% visible y la ayuda visual sobra y quedaba flotando por encima del borde.
    // En 02-05 (jefe previo a Efreet/Ardo) se suprime en todos los aspect ratios porque no hay salida.
    ++thorAnimTick_;
    thorCtx_.bottomExitCount = 0;
    const bool suppressBottomGlow =
        (roomId == 0x0205U) ||
        (roomId == 0x0705U) || (roomId == 0x0B0BU) || (roomId == 0x0B0CU) ||
        (roomId == 0x0B0DU) || (roomId == 0x0C01U) || (roomId == 0x0C03U) ||
        (roomId == 0x0C14U) || (roomId == 0x0C15U);
    const int roomVisibleBottomY = std::min(thorCtx_.viewMaxY, maxCamY + 224);
    if (!suppressBottomGlow && roomId == 0x0E01U) {
        // En 0E-01 la salida inferior es unicamente la alfombra roja central (x=208..304, centro 256);
        // su script solo comprueba Y >= 0x2A8 sin rango X, lo que iluminaba tambien el suelo izquierdo.
        thorCtx_.bottomExits[0] = ThorBottomExit{208, 304, roomVisibleBottomY};
        thorCtx_.bottomExitCount = 1;
    } else if (!suppressBottomGlow && rom_ != nullptr && rom_->isLoaded() && workRam_ != nullptr && (roomId >> 8) >= 1U) {
        const uint32_t hdrPtr = readWramLong(0x16ECU);
        if (hdrPtr >= 0x010000U && hdrPtr + 6U < rom_->bytes().size()) {
            const int16_t initRelOff = static_cast<int16_t>(rom_->read16(hdrPtr));
            const int32_t initFuncSigned = static_cast<int32_t>(hdrPtr) + static_cast<int32_t>(initRelOff);
            const int16_t relOff = static_cast<int16_t>(rom_->read16(hdrPtr + 2U));
            const int32_t exitFuncSigned = static_cast<int32_t>(hdrPtr + 2U) + static_cast<int32_t>(relOff);
            if (exitFuncSigned >= 0x010000 && static_cast<size_t>(exitFuncSigned + 0x160) < rom_->bytes().size()) {
                const uint32_t exitFunc = static_cast<uint32_t>(exitFuncSigned);
                // En la ROM, initFn sigue inmediatamente a exitFn (y tras initFn viene la sala
                // siguiente): acotar el escaneo a initFunc evita invadir scripts de otras salas
                // (ej. 07-05, 0C-15).
                const uint32_t exitFuncEnd =
                    (initFuncSigned > exitFuncSigned)
                        ? std::min<uint32_t>(exitFunc + 0x160U, static_cast<uint32_t>(initFuncSigned))
                        : (exitFunc + 0x160U);
                auto addExitSpan = [&](int xMin, int xMax, int yBot) {
                    xMin = std::clamp(xMin, thorCtx_.viewMinX, thorCtx_.viewMaxX);
                    xMax = std::clamp(xMax, thorCtx_.viewMinX, thorCtx_.viewMaxX);
                    const int spanW = xMax - xMin;
                    if (spanW < 16 || spanW > 304 || thorCtx_.bottomExitCount >= 4) {
                        return;
                    }
                    for (int i = 0; i < thorCtx_.bottomExitCount; ++i) {
                        if (std::abs(thorCtx_.bottomExits[static_cast<size_t>(i)].xMin - xMin) <= 8 &&
                            std::abs(thorCtx_.bottomExits[static_cast<size_t>(i)].xMax - xMax) <= 8) {
                            return;
                        }
                    }
                    thorCtx_.bottomExits[static_cast<size_t>(thorCtx_.bottomExitCount++)] =
                        ThorBottomExit{xMin, xMax, yBot};
                };

                bool hasBottomBoundaryExit = false;
                uint32_t bottomCheckPc = 0U;
                for (uint32_t pc = exitFunc; pc + 8U <= exitFuncEnd; pc += 2U) {
                    const uint16_t w0 = rom_->read16(pc);
                    // 1) Caja explicita C362 en el borde inferior:
                    //    move.l #$XXXXYYYY,d1; move.l #$XXXXYYYY,d2; jsr ($0000C362).l
                    if (pc + 18U <= exitFuncEnd && w0 == 0x223CU && rom_->read16(pc + 6U) == 0x243CU &&
                        rom_->read16(pc + 12U) == 0x4EB9U && rom_->read32(pc + 14U) == 0x0000C362U) {
                        const uint32_t d1 = rom_->read32(pc + 2U);
                        const uint32_t d2 = rom_->read32(pc + 8U);
                        const int bx0 = static_cast<int>((d1 >> 16) & 0xFFFFU) * 8;
                        const int by0 = static_cast<int>(d1 & 0xFFFFU) * 8;
                        const int bx1 = static_cast<int>((d2 >> 16) & 0xFFFFU) * 8 + 8;
                        const int by1 = static_cast<int>(d2 & 0xFFFFU) * 8 + 8;
                        if (by0 >= roomVisibleBottomY - 32 && by1 <= thorCtx_.viewMaxY + 16) {
                            if (bx1 - bx0 > 304) {
                                // Caja de borde inferior completa (ej. 0E-00): delegar al mapa de colisiones
                                hasBottomBoundaryExit = true;
                            } else {
                                addExitSpan(bx0, bx1, std::min(by1, roomVisibleBottomY));
                            }
                        }
                    }
                    // 1b) Comprobacion directa de coordenada Y inferior (ej. 0E-01):
                    //     cmpi.w #Y,$000C(a0); bcc/bge -> warp
                    if (!hasBottomBoundaryExit && pc + 8U <= exitFuncEnd &&
                        w0 == 0x0C68U && rom_->read16(pc + 4U) == 0x000CU) {
                        const int cmpY = static_cast<int>(rom_->read16(pc + 2U));
                        const uint16_t br = rom_->read16(pc + 6U);
                        if (cmpY >= roomVisibleBottomY - 48 && cmpY <= thorCtx_.viewMaxY + 16 &&
                            ((br & 0xFF00U) == 0x6400U || (br & 0xFF00U) == 0x6C00U)) {
                            hasBottomBoundaryExit = true;
                        }
                    }
                    // 2) Comprobacion de borde inferior ($41(a0) bit 3 + bit 1):
                    //    - Patron A (08-03, 0E-04): btst #1,d0; bne -> warp
                    //    - Patron B (0A-04):        btst #1,d0; beq -> rts (cae al warp si bit 1 == 1)
                    if (!hasBottomBoundaryExit && w0 == 0x1028U && rom_->read16(pc + 2U) == 0x0041U) {
                        bool sawBit3 = false;
                        bool sawBit1 = false;
                        const uint32_t kLim = std::min<uint32_t>(pc + 28U, exitFuncEnd);
                        for (uint32_t k = pc + 4U; k + 4U <= kLim; k += 2U) {
                            const uint16_t kw = rom_->read16(k);
                            if (kw == 0x4E75U || (kw == 0x1028U && rom_->read16(k + 2U) == 0x0040U)) {
                                break;
                            }
                            if (kw == 0x0800U && rom_->read16(k + 2U) == 0x0003U) {
                                sawBit3 = true;
                            } else if (sawBit3 && kw == 0x0800U && rom_->read16(k + 2U) == 0x0001U) {
                                sawBit1 = true;
                            } else if (sawBit1 && (kw & 0xFF00U) == 0x6600U) {
                                hasBottomBoundaryExit = true;
                                bottomCheckPc = k + 2U;
                                break;
                            } else if (sawBit1 && (kw & 0xFF00U) == 0x6700U) {
                                // beq.s / beq.w -> comprobar si salta a rts (0x4E75)
                                const int8_t disp8 = static_cast<int8_t>(kw & 0xFFU);
                                const int32_t target = (disp8 == 0)
                                                           ? (static_cast<int32_t>(k + 2U) +
                                                              static_cast<int16_t>(rom_->read16(k + 2U)))
                                                           : (static_cast<int32_t>(k + 2U) + disp8);
                                if (target >= 0x010000 &&
                                    static_cast<size_t>(target + 2) < rom_->bytes().size() &&
                                    rom_->read16(static_cast<uint32_t>(target)) == 0x4E75U) {
                                    hasBottomBoundaryExit = true;
                                    bottomCheckPc = k + 2U;
                                    break;
                                }
                            }
                        }
                    }
                }

                // 2a) Si tras el chequeo de borde inferior hay rangos explicitos de X
                //     (ej. 08-03: cmpi.w #minX,dN; blt; cmpi.w #maxX,dN; bge), extraerlos al pixel!
                if (hasBottomBoundaryExit && bottomCheckPc > 0U) {
                    const uint32_t scanLim = std::min<uint32_t>(bottomCheckPc + 0x90U, exitFuncEnd);
                    for (uint32_t pc = bottomCheckPc; pc + 14U <= scanLim; pc += 2U) {
                        const uint16_t c1 = rom_->read16(pc);
                        const uint16_t br1 = rom_->read16(pc + 4U);
                        const uint32_t off2 = ((br1 & 0x00FFU) == 0U) ? 8U : 6U;
                        const uint16_t c2 = rom_->read16(pc + off2);
                        const uint16_t br2 = rom_->read16(pc + off2 + 4U);
                        if ((c1 & 0xFFF8U) == 0x0C40U && c2 == c1 &&
                            ((br1 & 0xFF00U) == 0x6D00U || (br1 & 0xFF00U) == 0x6F00U) &&
                            ((br2 & 0xFF00U) == 0x6C00U || (br2 & 0xFF00U) == 0x6E00U)) {
                            const int x0 = static_cast<int>(rom_->read16(pc + 2U));
                            const int x1 = static_cast<int>(rom_->read16(pc + off2 + 2U));
                            if (x0 >= 0 && x1 > x0 && x1 <= thorCtx_.viewMaxX + 16) {
                                addExitSpan(x0, x1, roomVisibleBottomY);
                            }
                        }
                    }
                }

                // 2b) Si no habia rangos explicitos de X, leer los tramos transitables reales en la
                //     fila limite inferior del mapa de colisiones en WRAM ($FF1766 / $FF1770,
                //     seleccionado por $FF16F0 bit 7 exactamente como hace la ROM en $009D5E/$009DDC).
                //     Segun la tabla oficial de propiedades de colision ($00987C):
                //       0:FF 1:00 2:02 3:01 4:04 5:FF 6:03 7:FF 8:06 9:07 A:FF B:FF C:05 D:FF E:FF F:FF
                //     Los tipos transitables (!= 0xFF) son {1,2,3,4,6,8,9,C} -> mascara 0x135E
                //     (mientras que 0x10/0x00 son muros con tipo 0 = 0xFF).
                if (hasBottomBoundaryExit && thorCtx_.bottomExitCount == 0) {
                    const uint16_t collStruct =
                        ((workRam_[0x16F0U] & 0x80U) != 0U) ? 0x1770U : 0x1766U;
                    const uint32_t collPtr = readWramLong(collStruct);
                    const uint16_t collShift = readWramWord(static_cast<uint16_t>(collStruct + 8U));
                    if (collPtr >= 0x00FF2000U && collPtr < 0x00FFFFF0U && collShift >= 4U && collShift <= 10U) {
                        const uint32_t collBase = collPtr & 0xFFFFU;
                        const int maxTx = std::min(thorCtx_.viewMaxX >> 3, primary.mapWTiles);
                        // En las salas de 1 pantalla (viewMaxY=240, mapHTiles=32) el marco real del
                        // hueco de salida esta en ty=31 (viewMaxY/8 + 1 = mapHTiles - 1); en salas
                        // con altura recortada probamos tambien viewMaxY/8 - 1 y mapHTiles - 1.
                        constexpr uint16_t kThorWalkableMask = 0x135EU;
                        const int candidateRows[3] = {
                            std::clamp((thorCtx_.viewMaxY >> 3) + 1, 0, primary.mapHTiles - 1),
                            std::clamp((thorCtx_.viewMaxY >> 3) - 1, 0, primary.mapHTiles - 1),
                            std::max(0, primary.mapHTiles - 1)
                        };
                        for (int ci = 0; ci < 3 && thorCtx_.bottomExitCount == 0; ++ci) {
                            const int ty = candidateRows[ci];
                            const uint32_t rowOff = collBase + (static_cast<uint32_t>(ty) << collShift);
                            if (rowOff + static_cast<uint32_t>(maxTx) > 0x10000U) {
                                continue;
                            }
                            int spanStart = -1;
                            for (int tx = 0; tx <= maxTx; ++tx) {
                                bool walkable = false;
                                if (tx < maxTx) {
                                    const uint8_t cval = workRam_[rowOff + static_cast<uint32_t>(tx)];
                                    walkable = ((kThorWalkableMask >> (cval & 0x0FU)) & 1U) != 0U;
                                }
                                if (walkable && spanStart < 0) {
                                    spanStart = tx;
                                } else if (!walkable && spanStart >= 0) {
                                    addExitSpan(spanStart * 8, tx * 8, roomVisibleBottomY);
                                    spanStart = -1;
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Color objetivo de disolucion suave en los margenes de salas estrechas (320 px):
    // - Por defecto negro profundo (0,0,0), eliminando bloques lisos brillantes (verde en 0C-04,
    //   caqui en 0C-07 o verde oscuro en 0C-08) y dando maximo contraste al HUD lateral.
    // - En cuevas de plano unico con vacio genuinamente oscuro (ej. morado oscuro #240024 en
    //   05-00, 08-01 y 08-06), usar su indice CRAM vivo para que el vacio de la cueva fluya sin
    //   costura hacia el borde y se funda a negro al unísono al cambiar de zona.
    thorCtx_.oobUseDarkColor = false;
    thorCtx_.oobColorIdx = regs_[7] & 0x3FU;
    thorCtx_.oobHighPrio = false;
    if (planeBDisabled || !pB.active) {
        const uint16_t cornerEntry = sampleThorPlaneTile(primary, 0, 0, workRam_);
        const uint8_t pal = static_cast<uint8_t>((cornerEntry >> 13) & 0x03U);
        const uint16_t tileIdx = cornerEntry & 0x07FFU;
        const uint32_t tileByteBase = static_cast<uint32_t>(tileIdx) * 32U;
        const uint8_t firstPacked = vram_[static_cast<uint16_t>(tileByteBase)];
        const uint8_t c0 = static_cast<uint8_t>(firstPacked >> 4);
        const uint8_t expectedPacked = static_cast<uint8_t>((c0 << 4) | c0);
        bool uniformCorner = true;
        for (uint32_t i = 0; i < 32U; ++i) {
            if (vram_[static_cast<uint16_t>(tileByteBase + i)] != expectedPacked) {
                uniformCorner = false;
                break;
            }
        }
        if (uniformCorner) {
            const uint8_t colorIdx = (c0 != 0U)
                                         ? static_cast<uint8_t>((pal << 4) | c0)
                                         : static_cast<uint8_t>(regs_[7] & 0x3FU);
            const bool shEnabled = (regs_[12] & 0x08U) != 0U;
            const bool highPrio = (c0 != 0U) && ((cornerEntry & 0x8000U) != 0U);
            uint8_t r = 0, g = 0, b = 0;
            decodeMdColor(cram_[colorIdx & 0x3FU], r, g, b);
            if (shEnabled && !highPrio) {
                r >>= 1;
                g >>= 1;
                b >>= 1;
            }
            if (r <= 48U && g <= 48U && b <= 48U) {
                thorCtx_.oobUseDarkColor = true;
                thorCtx_.oobColorIdx = colorIdx;
                thorCtx_.oobHighPrio = highPrio;
            }
        }
    }
}

uint16_t Vdp::sampleSoleilMetatile(uint16_t metaIdx, int fineX16, int fineY16) const {
    const uint32_t subX = static_cast<uint32_t>((fineX16 >> 3) & 1);
    const uint32_t subY = static_cast<uint32_t>((fineY16 >> 3) & 1);
    const uint32_t tileAddr = static_cast<uint32_t>(metaIdx & 0x03FFU) * 8U + (subY * 2U + subX) * 2U;
    if (tileAddr + 1U >= 0x2C00U) {
        return 0;
    }
    return readWramWord(static_cast<uint16_t>(tileAddr));
}

uint16_t Vdp::sampleSoleilMapTile(int worldX,
                                  int worldY,
                                  int mapWidthPx,
                                  int mapHeightPx,
                                  int rowStrideBytes,
                                  uint16_t metatileMask) const {
    const int maxTx = std::max(0, (mapWidthPx >> 4) - 1);
    const int maxTy = std::max(0, (mapHeightPx >> 4) - 1);
    const int tx = std::clamp(worldX >> 4, 0, maxTx);
    const int ty = std::clamp(worldY >> 4, 0, maxTy);
    const uint32_t mapOffset = 0x2C04U + static_cast<uint32_t>(ty * rowStrideBytes + tx * 2);
    if (mapOffset + 1U >= 0x6C04U) {
        return 0;
    }
    const uint16_t metaWord = readWramWord(static_cast<uint16_t>(mapOffset));
    const uint32_t metaIdx = static_cast<uint32_t>(metaWord & metatileMask);
    const uint32_t subX = static_cast<uint32_t>((worldX >> 3) & 1);
    const uint32_t subY = static_cast<uint32_t>((worldY >> 3) & 1);
    const uint32_t tileAddr = metaIdx * 8U + (subY * 2U + subX) * 2U;
    if (tileAddr + 1U >= 0x2C00U) {
        return 0;
    }
    return readWramWord(static_cast<uint16_t>(tileAddr));
}

uint16_t Vdp::sampleSoleilOobTile(int worldX, int worldY) const {
    auto floorDiv16 = [](int v) -> int {
        return (v >= 0) ? (v >> 4) : -((-v + 15) >> 4);
    };

    const int tx = floorDiv16(worldX);
    const int ty = floorDiv16(worldY);
    const int fineX16 = worldX & 15;
    const int fineY16 = worldY & 15;

    switch (mapCtx_.oobMode) {
        case SoleilOobMode::FillExteriorMeta: {
            // Jefes de mazmorra 0x7A (Oruga/Ojo), 0x7D (Manzanas/Corazones) y 0x7E (Arana):
            // En los laterales (16:9) y abajo continuan la roca musgosa exterior (0x002).
            // En la franja superior de 8:7 / 1:1 (ty < 0), reconstruir las filas oficiales del techo
            // de cueva de la mazmorra (026/010/027 -> 004/008/003 -> 002) eliminando el corte brusco.
            if (ty < 0) {
                if (mapCtx_.oobSubMode == 1U && ty == -1 && tx >= 0 && tx < 20) {
                    // 0x7A (ty=0 es 026 010..010 027): falta la fila de remate 004 008..008 003
                    const uint16_t m = (tx == 0) ? 0x004U : ((tx == 19) ? 0x003U : 0x008U);
                    return sampleSoleilMetatile(m, fineX16, fineY16);
                }
                if (mapCtx_.oobSubMode == 2U && tx >= 0 && tx < 20) {
                    // 0x7D (ty=0 es 02E 018..018 02F): faltan las 2 filas 026/010/027 y 004/008/003
                    if (ty == -1) {
                        const uint16_t m = (tx == 0) ? 0x026U : ((tx == 19) ? 0x027U : 0x010U);
                        return sampleSoleilMetatile(m, fineX16, fineY16);
                    }
                    if (ty == -2) {
                        const uint16_t m = (tx == 0) ? 0x004U : ((tx == 19) ? 0x003U : 0x008U);
                        return sampleSoleilMetatile(m, fineX16, fineY16);
                    }
                }
                if (mapCtx_.oobSubMode == 3U && ty == -1 && tx >= 1 && tx <= 18) {
                    // 0x7E (ty=0 es 004 010..010 003): completar la transicion 008 sobre 010
                    return sampleSoleilMetatile(0x008U, fineX16, fineY16);
                }
            }
            return sampleSoleilMapTile(320 + fineX16, fineY16,
                                       mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                       mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
        }

        case SoleilOobMode::BossSpikes: {
            // Jefes Manos (0x7B) y Nota Musical (0x7C):
            // - Laterales en 16:9 (ty == 0 -> 0x020; ty >= 1 -> 0x100 pinchos negros) y abajo (ty >= 14 -> 0x100).
            // - Arriba en 8:7 y 1:1 (ty < 0): completar la parte superior oficial de las dos estatuas
            //   demoniacas (061 062 010 065 066 en cols 3..7 y 12..16) y continuar el muro de cueva
            //   (018 -> 010 -> 008 -> 002) sin cortar las estatuas ni meter pinchos bruscos encima.
            if (ty < 0) {
                uint16_t m = 0x002U;
                const bool statueCenter = (tx == 5 || tx == 14);
                if (ty == -1) {
                    if (tx == 3 || tx == 12) {
                        m = 0x061U;
                    } else if (tx == 4 || tx == 13) {
                        m = 0x062U;
                    } else if (statueCenter) {
                        m = 0x010U;
                    } else if (tx == 6 || tx == 15) {
                        m = 0x065U;
                    } else if (tx == 7 || tx == 16) {
                        m = 0x066U;
                    } else {
                        m = 0x018U;
                    }
                } else if (ty == -2) {
                    m = statueCenter ? 0x008U : 0x010U;
                } else if (ty == -3) {
                    m = statueCenter ? 0x002U : 0x008U;
                }
                return sampleSoleilMetatile(m, fineX16, fineY16);
            }
            if (ty == 0) {
                return sampleSoleilMapTile(fineX16, fineY16,
                                           mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                           mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
            }
            return sampleSoleilMapTile(fineX16, 2 * 16 + fineY16,
                                       mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                       mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
        }

        case SoleilOobMode::PulpoCliff: {
            // Jefe Pulpo (0x39, MapA 0x46): cueva azul limpia arriba (y<=8) y acantilado/suelo
            // verde limpio (col 1 / col 18 a los lados, columna real abajo en 8:7/1:1) abajo (y>=9).
            if (ty <= 8) {
                return sampleSoleilMapTile(fineX16, fineY16,
                                           mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                           mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
            }
            const int srcTx = (worldX < mapCtx_.viewMinX)
                                  ? 1
                                  : ((worldX >= mapCtx_.viewMaxX) ? 18 : tx);
            const int srcTy = std::clamp(ty, 9, 13);
            return sampleSoleilMapTile(srcTx * 16 + fineX16, srcTy * 16 + fineY16,
                                       mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                       mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
        }

        case SoleilOobMode::LeviatanWalls: {
            // Jefe Leviatan (0x58, MapA 0x5D) y sala 0x02:
            // En los laterales (y encima del muro), continuar el muro tallado verde azulado superior
            // (borde superior liso en y=0..7 y bloques tallados 32x16 en y=8..23 repetidos en vertical)
            // para cerrar la sala con muros fisicos sin sensacion de muro invisible.
            if (worldY >= mapCtx_.viewMaxY &&
                worldX >= mapCtx_.viewMinX && worldX < mapCtx_.viewMaxX) {
                return sampleSoleilMapTile(fineX16, 12 * 16 + fineY16,
                                           mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                           mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
            }
            const int srcTx = 1 + (tx & 1);
            const int srcY = (worldY >= 0 && worldY < 8)
                                 ? worldY
                                 : (8 + ((worldY - 8) & 15));
            return sampleSoleilMapTile(srcTx * 16 + fineX16, srcY,
                                       mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                       mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
        }

        case SoleilOobMode::FinalBossCosmic: {
            // Jefe Final (0x7F, MapA 0x68): cielo transparente arriba (y<10) para mostrar Plane B cosmico
            // y continuacion exacta cada 4 metatiles (64px) de los octogonos de cristal azul abajo (y>=10).
            if (ty < 10) {
                return 0U;
            }
            const int srcTx = tx & 3;
            const int srcTy = (ty <= 13) ? ty : (10 + (ty & 3));
            return sampleSoleilMapTile(srcTx * 16 + fineX16, srcTy * 16 + fineY16,
                                       mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                       mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
        }

        case SoleilOobMode::JailDarkBricks:
            // Sala de la carcel (0x2C / 0x88, MapA 0x36): continuar arriba y abajo con los propios
            // ladrillos de piedra de la carcel (metatile 0x005) en tono oscuro elegante (sin negro plano).
            return sampleSoleilMetatile(0x005U, fineX16, fineY16);

        case SoleilOobMode::CabinColumn:
            // Cabanas/arboles de madera (MapA 0x42 y 0x58: 0x35..0x38, 0x4A..0x4D, 0x4F, 0x5B,
            // 0x5E..0x61, 0x6F..0x72): continuar hacia arriba (ty < 0) la columna central (cols 9 y 10)
            // clonando verticalmente 003/004 y mantener el fondo uniforme exterior (000) en el resto.
            if (ty < 0 && (tx == 9 || tx == 10)) {
                return sampleSoleilMetatile((tx == 9) ? 0x003U : 0x004U, fineX16, fineY16);
            }
            return sampleSoleilMetatile(0x000U, fineX16, fineY16);

        case SoleilOobMode::PatosoArena:
            // Arena de jefe Patoso / Marionetas en salas 0x41 (presente) y 0x74 (pasado, MapA 0x4F):
            // A la izquierda del muro oliva (tx < 105) y a la derecha del acantilado (tx >= 128),
            // continuar con tierra/meseta marron uniforme (metatile 0x01D), evitando tanto la roca
            // roja/lianas de la estancia contigua a la izquierda como el acantilado duplicado a la derecha.
            return sampleSoleilMetatile(0x01DU, fineX16, fineY16);

        case SoleilOobMode::MarionetaArena:
            // Arena del jefe Maestro Marioneta en salas 0x42 (presente) y 0x75 (pasado, MapA 0x50):
            // Por encima del muro superior (ty < 0 en 1:1), continuar con ladrillos del muro (0x0DE)
            // con prioridad alta (0x8000) para ocultar al jefe tras el muro sin tapar el HUD.
            // En el resto, continuar con suelo/terreno uniforme (0x01D).
            if (ty < 0) {
                return static_cast<uint16_t>(sampleSoleilMetatile(0x0DEU, fineX16, fineY16) | 0x8000U);
            }
            return sampleSoleilMetatile(0x01DU, fineX16, fineY16);

        case SoleilOobMode::RepeatBorder32Px: {
            // Continuacion organica de los 2 metatiles exteriores (32px) a cada borde:
            // ej. bosque morado de la sala 0x4E (tx=0..1 y tx=18..19) o muros de templo (0x05/0x10).
            const int minTx = mapCtx_.viewMinX >> 4;
            const int maxTx = std::max(minTx + 2, mapCtx_.viewMaxX >> 4);
            const int minTy = mapCtx_.viewMinY >> 4;
            const int maxTy = std::max(minTy + 2, mapCtx_.viewMaxY >> 4);

            int srcTx = tx;
            if (tx < minTx) {
                srcTx = minTx + ((tx - minTx) & 1);
            } else if (tx >= maxTx) {
                srcTx = maxTx - 2 + ((tx - maxTx) & 1);
            }

            int srcTy = ty;
            if (ty < minTy) {
                srcTy = mapCtx_.clampPlaneBVertical ? minTy : (minTy + ((ty - minTy) & 1));
            } else if (ty >= maxTy) {
                srcTy = maxTy - 2 + ((ty - maxTy) & 1);
            }

            return sampleSoleilMapTile(srcTx * 16 + fineX16, srcTy * 16 + fineY16,
                                       mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                       mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
        }

        default:
            return 0U;
    }
}

uint16_t Vdp::sampleSoleilWorldMapPlaneB(int worldX, int worldY) const {
    // Replica exacta de la subrutina 0x002ECE..0x00302A del mapa general de Soleil:
    // dibuja los caminos/rutas amarillas del Plane B desde WRAM $FF6C08 + $FFC800 + ROM $00111400
    // sin depender del envoltorio vertical/horizontal de VRAM (elimina la franja amarilla
    // superior en 8:7/1:1 y el rectangulo amarillo inferior izquierdo en 16:9).
    if (rom_ == nullptr || !rom_->isLoaded() || workRam_ == nullptr) {
        return 0;
    }
    if (worldX < 0 || worldX >= 512 || worldY < 0 || worldY >= 512) {
        return 0;
    }
    if (rom_->bytes().size() < 0x111414U) {
        return 0;
    }

    const int tx = worldX >> 4;
    const int ty = worldY >> 4;
    const uint32_t mapOffset = 0x6C08U + static_cast<uint32_t>(ty * 64 + tx * 2);
    const int16_t metaIdx = static_cast<int16_t>(readWramWord(static_cast<uint16_t>(mapOffset)));
    if (metaIdx < 0 || metaIdx >= 1024) {
        return 0;
    }

    const uint32_t subX = static_cast<uint32_t>((worldX >> 3) & 1);
    const uint32_t subY = static_cast<uint32_t>((worldY >> 3) & 1);
    const uint32_t subIdx = subY * 2U + subX;

    const uint32_t tableBase = 0x111400U + rom_->read32(0x111410U);
    const uint32_t romTileAddr = tableBase + static_cast<uint32_t>(metaIdx) * 8U + subIdx * 2U;
    if (romTileAddr + 1U >= rom_->bytes().size()) {
        return 0;
    }

    uint16_t d4 = rom_->read16(romTileAddr);
    const uint32_t flagOffset = (((mapOffset - 0x6C08U) << 1) & 0x0FFFU) + subIdx;
    const uint8_t d5 = workRam_[static_cast<uint16_t>(0xC800U + flagOffset)];

    // Transformacion 0x002F80..0x00302A segun flags de descubrimiento ($FFC800)
    if (d4 != 0U) {
        if ((d5 & 0x20U) != 0U) {
            d4 = 0U;
        } else {
            const uint16_t tileLow = d4 & 0x03FFU;
            if (tileLow == 0x0204U) {
                if ((d5 & 0x04U) != 0U) {
                    d4 = static_cast<uint16_t>((d4 & 0xFC00U) | 0x0205U);
                }
            } else if (tileLow == 0x0205U) {
                if ((d5 & 0x04U) != 0U) {
                    d4 = static_cast<uint16_t>((d4 & 0xFC00U) | 0x0204U);
                }
            } else if ((d5 & 0x10U) != 0U) {
                d4 &= 0xFC00U;
                if ((d5 & 0x01U) != 0U) {
                    d4 |= 0x0201U;
                } else if ((d5 & 0x04U) != 0U) {
                    d4 |= 0x1201U;
                } else if ((d5 & 0x02U) != 0U) {
                    d4 |= 0x0A00U;
                } else {
                    d4 |= 0x0200U;
                }
            } else if ((d5 & 0x04U) != 0U) {
                d4 |= 0x1000U;
            } else if ((d5 & 0x02U) != 0U) {
                d4 |= 0x0800U;
            }
        }
    }

    return static_cast<uint16_t>(((d4 + 0x0100U) & 0xFFFFU) | 0xE000U);
}

bool Vdp::verifySoleilWorldMapPlaneB(int candCamX,
                                     int candCamY,
                                     uint16_t planeBBase,
                                     int hScrollB,
                                     int vScrollB) const {
    if (rom_ == nullptr || !rom_->isLoaded() || workRam_ == nullptr) {
        return false;
    }
    static constexpr int kSamples[12][2] = {
        {48, 32},  {120, 32},  {200, 32},  {272, 32},
        {48, 96},  {120, 96},  {200, 96},  {272, 96},
        {48, 160}, {120, 160}, {200, 160}, {272, 160}
    };

    int inBounds = 0;
    int matches = 0;
    for (const auto& s : kSamples) {
        const int sx = s[0];
        const int sy = s[1];
        const int wx = candCamX + sx;
        const int wy = candCamY + sy;
        if (wx < 0 || wx >= 512 || wy < 0 || wy >= 512) {
            continue;
        }
        ++inBounds;
        const int vramWorldX = static_cast<int>(static_cast<uint32_t>(sx - hScrollB) & 511U);
        const int vramWorldY = static_cast<int>(static_cast<uint32_t>(sy + vScrollB) & 255U);
        const uint16_t vramEntry = readVramWord(static_cast<uint16_t>(
            planeBBase + ((vramWorldY >> 3) * 64 + (vramWorldX >> 3)) * 2));
        const uint16_t expected = sampleSoleilWorldMapPlaneB(wx, wy);
        // En el mapa del mundo real sampleSoleilWorldMapPlaneB siempre devuelve tiles >= 0xE000.
        // Exigir expected != 0 evita falsos positivos 0x0000 == 0x0000 en la casa inicial cuando
        // WRAM $FF6C08 aun contiene restos de la pantalla de elegir partida y Plane B esta vacio.
        if (expected != 0U && vramEntry == expected) {
            ++matches;
        }
    }

    // En el mapa del mundo, todo Plane B (rutas amarillas + vacio 0xE100) coincide en vivo
    // con sampleSoleilWorldMapPlaneB(); en pueblos/interiores 2x2 normales nunca coincide.
    const int minRequired = std::max(6, (inBounds * 3) / 4);
    return inBounds >= 6 && matches >= minRequired;
}

int Vdp::verifySoleilCandidate(int candCamX,
                               int candCamY,
                               int mapWidthPx,
                               int mapHeightPx,
                               int rowStrideBytes,
                               uint16_t metatileMask,
                               uint16_t planeBase,
                               int actualHScroll,
                               int actualVScroll) const {
    // 12 muestras repartidas en 3 filas (superior, centro, inferior) x 4 columnas:
    // resiste cuadros de dialogo arriba o abajo sin perder deteccion y evita falsos positivos
    // en menus de pausa, inventario o pantalla de guardar.
    static constexpr int kSamples[12][2] = {
        {48, 32},  {120, 32},  {200, 32},  {272, 32},
        {48, 96},  {120, 96},  {200, 96},  {272, 96},
        {48, 160}, {120, 160}, {200, 160}, {272, 160}
    };

    int inBounds = 0;
    int matches = 0;
    int nonZeroMatches = 0;
    for (const auto& s : kSamples) {
        const int sx = s[0];
        const int sy = s[1];
        const int wx = candCamX + sx;
        const int wy = candCamY + sy;
        if (wx < 0 || wx >= mapWidthPx || wy < 0 || wy >= mapHeightPx) {
            continue;
        }
        ++inBounds;
        const int vramWorldX = static_cast<int>(static_cast<uint32_t>(sx - actualHScroll) & 511U);
        const int vramWorldY = static_cast<int>(static_cast<uint32_t>(sy + actualVScroll) & 255U);
        const uint16_t vramEntry = readVramWord(static_cast<uint16_t>(
            planeBase + ((vramWorldY >> 3) * 64 + (vramWorldX >> 3)) * 2));
        const uint16_t wramEntry = sampleSoleilMapTile(
            wx, wy, mapWidthPx, mapHeightPx, rowStrideBytes, metatileMask);
        if (vramEntry == wramEntry) {
            ++matches;
            if (vramEntry != 0U) {
                ++nonZeroMatches;
            }
        }
    }

    const int minRequired = std::max(4, (inBounds + 1) / 2);
    if (inBounds < 4 || matches < minRequired || nonZeroMatches < 2) {
        return -1;
    }
    return matches;
}

void Vdp::computeSoleilOobStyle(uint16_t roomId,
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
                                uint32_t& outSolidRgba) const {
    outMode = SoleilOobMode::Black;
    outSubMode = 0;
    outColorIdx = regs_[7] & 0x3FU;
    outHighPrio = false;
    outUseSolidRgba = false;
    outSolidRgba = 0xFF000000U;

    if (isWorldMap) {
        return;
    }

    auto readMapMeta = [&](int tx, int ty) -> uint16_t {
        const uint32_t off = 0x2C04U + static_cast<uint32_t>(ty * rowStrideBytes + tx * 2);
        if (off + 1U >= 0x6C04U) {
            return 0U;
        }
        return readWramWord(static_cast<uint16_t>(off)) & metatileMask;
    };

    const bool is2x1Map = (mapWidthPx == 512 && mapHeightPx == 256);
    const uint16_t m00 = is2x1Map ? readMapMeta(0, 0) : 0U;
    const uint16_t m10 = is2x1Map ? readMapMeta(1, 0) : 0U;
    const uint16_t m20 = is2x1Map ? readMapMeta(2, 0) : 0U;
    const uint16_t m30 = is2x1Map ? readMapMeta(3, 0) : 0U;
    const uint16_t m20_0 = is2x1Map ? readMapMeta(20, 0) : 0U;

    // 1) Perfiles arquitectonicos a medida para arenas de jefe y salas cerradas en 16:9 / 8:7 / 1:1
    if (roomId == 0x002CU || roomId == 0x0088U ||
        (is2x1Map && m00 == 0x001U && m10 == 0x003U && m20 == 0x052U)) {
        // Sala de la carcel (MapA 0x36, 512x256): continuar arriba y abajo con ladrillos oscuros
        // de la propia carcel en lugar de negro plano o espejado de rejas.
        outMode = SoleilOobMode::JailDarkBricks;
        return;
    }
    if (is2x1Map && m00 == 0x000U &&
        readMapMeta(8, 0) == 0x000U &&
        readMapMeta(9, 0) == 0x003U &&
        readMapMeta(10, 0) == 0x004U &&
        readMapMeta(11, 0) == 0x000U) {
        // Cabanas/arboles de madera con columna central (MapA 0x42 y 0x58: 0x38 y 17 salas mas)
        outMode = SoleilOobMode::CabinColumn;
        return;
    }
    if (roomId == 0x007BU || roomId == 0x007CU ||
        (is2x1Map && m00 == 0x020U && m30 == 0x069U && m20_0 == 0x002U)) {
        outMode = SoleilOobMode::BossSpikes;
        return;
    }
    if ((roomId >= 0x007AU && roomId <= 0x007EU) ||
        (is2x1Map && m20_0 == 0x002U && (m10 == 0x010U || m10 == 0x018U))) {
        outMode = SoleilOobMode::FillExteriorMeta;
        if (m00 == 0x026U && m10 == 0x010U) {
            outSubMode = 1U; // 0x7A (Oruga/Ojo)
        } else if (m00 == 0x02EU && m10 == 0x018U) {
            outSubMode = 2U; // 0x7D (Manzanas/Corazones)
        } else if (m00 == 0x004U && m10 == 0x010U) {
            outSubMode = 3U; // 0x7E (Arana)
        }
        return;
    }
    if (roomId == 0x0039U) {
        outMode = SoleilOobMode::PulpoCliff;
        return;
    }
    if (roomId == 0x0058U || roomId == 0x0002U || roomId == 0x008CU) {
        outMode = SoleilOobMode::LeviatanWalls;
        return;
    }
    if ((roomId == 0x0041U || roomId == 0x0074U) && mapWidthPx == 2048 && viewMinX == 1680) {
        outMode = SoleilOobMode::PatosoArena;
        return;
    }
    if ((roomId == 0x0042U || roomId == 0x0075U) && mapWidthPx == 512) {
        outMode = SoleilOobMode::MarionetaArena;
        return;
    }
    if (roomId == 0x007FU) {
        outMode = SoleilOobMode::FinalBossCosmic;
        return;
    }

    const int minX = std::clamp(viewMinX, 0, std::max(0, mapWidthPx - 1));
    const int minY = std::clamp(viewMinY, 0, std::max(0, mapHeightPx - 1));

    // 2) Tile exterior (minX, minY) 100% uniforme (interiores: casas, cabanas, arboles)
    const uint16_t entry = sampleSoleilMapTile(minX, minY, mapWidthPx, mapHeightPx, rowStrideBytes, metatileMask);
    const uint8_t pal = static_cast<uint8_t>((entry >> 13) & 0x03U);
    const uint16_t tileIdx = entry & 0x07FFU;

    const uint32_t tileByteBase = static_cast<uint32_t>(tileIdx) * 32U;
    const uint8_t firstPacked = vram_[static_cast<uint16_t>(tileByteBase)];
    const uint8_t c0 = static_cast<uint8_t>(firstPacked >> 4);
    const uint8_t expectedPacked = static_cast<uint8_t>((c0 << 4) | c0);

    bool uniformTile = true;
    for (uint32_t i = 0; i < 32U; ++i) {
        if (vram_[static_cast<uint16_t>(tileByteBase + i)] != expectedPacked) {
            uniformTile = false;
            break;
        }
    }

    if (uniformTile) {
        outMode = SoleilOobMode::SolidColor;
        if (c0 != 0U) {
            outColorIdx = static_cast<uint8_t>((pal << 4) | c0);
            outHighPrio = (entry & 0x8000U) != 0U;
        }
        return;
    }

    // 3) Perimetro de color solido uniforme en la pantalla activa (incluye paletas no-cero,
    //    Shadow/Highlight y salas swapped=1): ej. Madre Monstruo / Jefe Corazon (0x81) y
    //    Altar de Cristal / salas oscuras (0x11 / 0x03).
    const int activeW = isH40() ? 320 : 256;
    const int pts[6][2] = {
        {0, 0}, {activeW - 1, 0},
        {0, 112}, {activeW - 1, 112},
        {0, 223}, {activeW - 1, 223}
    };
    uint8_t r0 = 0, g0 = 0, b0 = 0;
    sampleActiveLayerRgb(pts[0][0], pts[0][1], r0, g0, b0);
    bool perimeterUniform = true;
    for (int i = 1; i < 6; ++i) {
        uint8_t r = 0, g = 0, b = 0;
        sampleActiveLayerRgb(pts[i][0], pts[i][1], r, g, b);
        if (r != r0 || g != g0 || b != b0) {
            perimeterUniform = false;
            break;
        }
    }
    if (perimeterUniform) {
        outMode = SoleilOobMode::SolidColor;
        outUseSolidRgba = true;
        outSolidRgba = static_cast<uint32_t>(r0) |
                       (static_cast<uint32_t>(g0) << 8) |
                       (static_cast<uint32_t>(b0) << 16) |
                       0xFF000000U;
        return;
    }

    // 4) Para cualquier otra sala con bordes texturizados (ej. corredor de bosque morado 0x4E,
    //    templos 0x05/0x10, etc.), continuar organicamente los 2 metatiles laterales (32px)
    //    en lugar de mostrar franjas negras tipo 4:3.
    outMode = SoleilOobMode::RepeatBorder32Px;
}

bool Vdp::tryActivateSoleilMap(int mapWidthPx,
                               int mapHeightPx,
                               int rowStrideBytes,
                               uint16_t metatileMask,
                               bool targetPlaneB,
                               bool isWorldMap,
                               uint16_t planeBase,
                               int actualHScroll,
                               int actualVScroll,
                               const SoleilMapContext& prevCtx) {
    const int actualH = (-actualHScroll) & 511;
    const int actualV = actualVScroll & 255;

    int bestScore = -1;
    int bestCamX = 0;
    int bestCamY = 0;

    auto considerCandidate = [&](int candX, int candY) {
        const int score = verifySoleilCandidate(
            candX, candY, mapWidthPx, mapHeightPx, rowStrideBytes, metatileMask,
            planeBase, actualHScroll, actualVScroll);
        if (score > bestScore) {
            bestScore = score;
            bestCamX = candX;
            bestCamY = candY;
        }
    };

    // 1) Si el fotograma anterior ya tenia este mismo mapa activo, probar PRIMERO la prediccion
    //    continua via delta de scroll del VDP, ANTES de inspeccionar $A502/$A4F2/$A4F6.
    //    Esto elimina el parpadeo a negro de 1 fotograma cuando el 68000 envuelve $A502
    //    ($CFxx->$D0xx->$C0xx o $C000->$BFFC->$C07C) justo en la linea 0 a 60 Hz.
    if (prevCtx.active &&
        prevCtx.mapWidthPx == mapWidthPx &&
        prevCtx.mapHeightPx == mapHeightPx &&
        prevCtx.rowStrideBytes == rowStrideBytes &&
        prevCtx.metatileMask == metatileMask &&
        prevCtx.targetPlaneB == targetPlaneB &&
        prevCtx.isWorldMap == isWorldMap) {
        int stepH = (actualH - prevCtx.baseHScroll) & 511;
        if (stepH >= 256) {
            stepH -= 512;
        }
        int stepV = (actualV - prevCtx.baseVScroll) & 255;
        if (stepV >= 128) {
            stepV -= 256;
        }
        if (std::abs(stepH) <= 32 && std::abs(stepV) <= 32) {
            considerCandidate(prevCtx.baseCamX + stepH, prevCtx.baseCamY + stepV);
        }
    }

    // 2) Candidato directo a partir de ($A502, $A4F2, $A4F6) cuando $A502 apunta a planeBase
    const uint16_t vramAddr = readWramWord(0xA502U);
    const int cameraX = static_cast<int>(static_cast<int16_t>(readWramWord(0xA4F2U)));
    const int cameraY = static_cast<int>(static_cast<int16_t>(readWramWord(0xA4F6U)));
    if ((vramAddr & 0xF000U) == planeBase &&
        cameraX >= -64 && cameraX <= mapWidthPx + 32 &&
        cameraY >= -64 && cameraY <= mapHeightPx + 32) {
        const int vramCol = static_cast<int>((vramAddr & 0x007FU) >> 2);
        const int vramRow = static_cast<int>((vramAddr & 0x0FFFU) >> 8);
        const int expectedH = (vramCol * 16 + (cameraX & 15)) & 511;
        const int expectedV = (vramRow * 16 + (cameraY & 15)) & 255;

        int deltaH = (actualH - expectedH) & 511;
        if (deltaH >= 256) {
            deltaH -= 512;
        }
        int deltaV = (actualV - expectedV) & 255;
        if (deltaV >= 128) {
            deltaV -= 256;
        }

        const bool primaryInRange = (std::abs(deltaH) <= 64 && std::abs(deltaV) <= 64);
        const int primaryCamX = cameraX + deltaH;
        const int primaryCamY = cameraY + deltaV;
        if (primaryInRange) {
            considerCandidate(primaryCamX, primaryCamY);
        }

        // 3) Si aun no hubo coincidencia, probar desplazamientos de +/-16px (1 metatile)
        if (bestScore < 0 && primaryInRange) {
            static constexpr int kOffsets[3] = {0, -16, 16};
            for (int oy : kOffsets) {
                for (int ox : kOffsets) {
                    if (ox == 0 && oy == 0) {
                        continue;
                    }
                    considerCandidate(primaryCamX + ox, primaryCamY + oy);
                }
            }
        }
    }

    if (bestScore < 0) {
        return false;
    }

    mapCtx_.active = true;
    mapCtx_.targetPlaneB = targetPlaneB;
    mapCtx_.isWorldMap = isWorldMap;
    mapCtx_.extendPlaneBOnly = false;
    // Flag oficial de Soleil ($FFA524 = 1 en 0x005E56 cuando la sala no tiene mapa Plane B,
    // como la casa inicial e interiores): evita restos de Plane B y su envoltorio vertical en 1:1.
    mapCtx_.planeBDisabled = (!isWorldMap && !targetPlaneB &&
                              rom_ != nullptr && rom_->isLoaded() && rom_->header().isSoleil &&
                              readWramWord(0xA524U) == 0x0001U);
    // Fondos de cielo/horizonte no envolventes en Plane B (2x1 chunks cargados en WRAM $FF6C04):
    // evita que en 8:7 / 1:1 (mdY < 0) el envoltorio de 256px muestre hierba o suelo arriba del cielo.
    // - MapB 0x59 (Salas 0x24/0x47, Torre de Babel / Jefe Cuerda Roxie): ty=15 y ty=0..8 cielo 0x0D7, ty=14 hierba 0x107
    // - MapB 0x1B (Salas 0x14/0x73, Torre): ty=0 cielo 0x102, ty=15 hierba 0x108
    // - MapB 0x04 (Sala 0x27, Palacio del Cielo): ty=0 cielo 0x3C0, ty=15 hierba 0x3F0
    // - MapB 0x2D (Sala 0x22, Puente celeste): ty=0 cielo 0x004, ty=15 mar/suelo 0x043
    // - MapB 0x3B (Salas 0x2F/0x34, Cielo montana): ty=0 cielo 0x100, ty=15 vacio 0x000
    mapCtx_.clampPlaneBVertical = false;
    mapCtx_.planeBSkyShiftY = 0;
    mapCtx_.planeBBottomRowY = 240;
    if (!isWorldMap && !targetPlaneB && !mapCtx_.planeBDisabled &&
        rom_ != nullptr && rom_->isLoaded() && rom_->header().isSoleil &&
        workRam_ != nullptr && workRam_[0x6C04U] == 2U && workRam_[0x6C05U] == 1U) {
        const uint16_t topMeta = readWramWord(0x6C08U) & 0x03FFU;
        const uint16_t row14Meta = readWramWord(0x6F88U) & 0x03FFU;
        const uint16_t botMeta = readWramWord(0x6FC8U) & 0x03FFU;
        if (topMeta == 0x00D7U && row14Meta == 0x0107U && botMeta == 0x00D7U) {
            mapCtx_.clampPlaneBVertical = true;
            mapCtx_.planeBSkyShiftY = 16;   // ty=15 (240..255) pertenece al cielo superior
            mapCtx_.planeBBottomRowY = 224; // ty=14 (224..239) es la hierba inferior
        } else if ((topMeta == 0x0102U && botMeta == 0x0108U) ||
                   (topMeta == 0x0004U && botMeta == 0x0043U) ||
                   (topMeta == 0x0100U && botMeta == 0x0000U)) {
            // Nota: MapB 0x04 (Sala 0x27, top=0x3C0 bot=0x3F0) son nubes continuas envolventes
            // con scroll vertical libre (vB 0..1023), NO debe fijarse verticalmente.
            mapCtx_.clampPlaneBVertical = true;
            mapCtx_.planeBSkyShiftY = 0;
            mapCtx_.planeBBottomRowY = 240;
        }
    }
    // En mapas de bosque con dosel de arboles laterales en Plane A (swapped=1, modo parallax
    // $FFA54A=2, como el Campo de Entrenamiento Rafresa y bosques con Map 1F):
    // Plane A mide 512px (96px arbol izq + 320px hueco central transparente + 96px arbol der)
    // con HScrollA = -(camX / $FFA558). En 16:9 (426px), ese hueco de 320px se queda estrecho
    // y envuelve los arboles dentro del area jugable; ensanchamos el hueco transparente central
    // en (renderW - activeW) y remapeamos el scroll al rango 4:3 para conservar el limite exacto.
    mapCtx_.widenForegroundCanopy = false;
    mapCtx_.widenWindOverlayMode = 0;
    mapCtx_.fgParallaxDiv = 1;
    mapCtx_.fgCamMinX = 0;
    mapCtx_.fgCamMaxX = 0;
    if (!isWorldMap && targetPlaneB &&
        rom_ != nullptr && rom_->isLoaded() && rom_->header().isSoleil &&
        readWramWord(0xA524U) == 0U) {
        const uint16_t specialScroll = readWramWord(0xA56CU);
        if (specialScroll == 4U) {
            // Sala 0x1C (Playa con viento, MapB 0x29): [0..319] transparente, [320..511] bruma/viento.
            mapCtx_.widenWindOverlayMode = 1U;
        } else if (specialScroll == 6U) {
            // Sala 0x57 (Tormenta/viento, MapB 0x6B): [144..207] bruma/viento, resto transparente.
            mapCtx_.widenWindOverlayMode = 2U;
        } else if (specialScroll == 0U &&
                   readWramWord(0xA54AU) == 2U &&
                   (regs_[11] & 0x07U) == 0U) {
            const int div = static_cast<int>(readWramWord(0xA558U));
            const int mapMaxX = mapWidthPx - 320;
            const int rawMinX = static_cast<int>(static_cast<int16_t>(readWramWord(0xA4FAU)));
            const int rawMaxX = static_cast<int>(static_cast<int16_t>(readWramWord(0xA4FCU)));
            if (div >= 2 && div <= 32 && mapMaxX > 0 && rawMaxX >= rawMinX) {
                mapCtx_.widenForegroundCanopy = true;
                mapCtx_.fgParallaxDiv = div;
                mapCtx_.fgCamMinX = std::clamp(rawMinX, 0, mapMaxX);
                mapCtx_.fgCamMaxX = std::clamp(rawMaxX, mapCtx_.fgCamMinX, mapMaxX);
            }
        }
    }
    mapCtx_.mapWidthPx = mapWidthPx;
    mapCtx_.mapHeightPx = mapHeightPx;
    mapCtx_.viewMinX = 0;
    mapCtx_.viewMaxX = mapWidthPx;
    mapCtx_.viewMinY = 0;
    mapCtx_.viewMaxY = mapHeightPx;
    const uint16_t roomId = readWramWord(0xFE76U);
    if (!isWorldMap && rom_ != nullptr && rom_->isLoaded() && rom_->header().isSoleil) {
        // 1) Salas de pantalla unica fija 320x224 ($FFA4DE != 0: casas, cabanas, arboles y arenas
        //    de jefe, mas las 3 salas 2x1 de 320px 0x02/0x03/0x05):
        //    Aunque el buffer WRAM mide 512x256 (2x1 chunks), el contenido util acaba en 320x224
        //    y las columnas 20..31 contienen tiles sobrantes (troncos, muros, cian, hierba).
        // 2) Sub-salas estrechas dentro de mapas grandes (ej. Sala 0x4E con $A4FA=0..$A4FC=0):
        //    Acotar la vista al rango real [$A4FA..$A4FC+320) evita franja negra asimetrica a un
        //    lado y fugas hacia la habitacion contigua en el lado opuesto.
        const bool fixedSingleScreen = (readWramWord(0xA4DEU) != 0U) ||
                                       (roomId == 0x0002U) || (roomId == 0x0003U) ||
                                       (roomId == 0x0005U) || (roomId == 0x008CU);
        if (fixedSingleScreen) {
            mapCtx_.viewMinX = 0;
            mapCtx_.viewMaxX = std::min(mapWidthPx, 320);
            mapCtx_.viewMinY = 0;
            mapCtx_.viewMaxY = std::min(mapHeightPx, 224);
        } else {
            const int mapMaxX = mapWidthPx - 320;
            const int mapMaxY = mapHeightPx - 224;
            const int rawMinX = static_cast<int>(static_cast<int16_t>(readWramWord(0xA4FAU)));
            const int rawMaxX = static_cast<int>(static_cast<int16_t>(readWramWord(0xA4FCU)));
            const int rawMinY = static_cast<int>(static_cast<int16_t>(readWramWord(0xA4FEU)));
            const int rawMaxY = static_cast<int>(static_cast<int16_t>(readWramWord(0xA500U)));
            if (mapMaxX >= 0 && rawMinX >= 0 && rawMaxX >= rawMinX && rawMaxX <= mapMaxX &&
                bestCamX >= rawMinX - 16 && bestCamX <= rawMaxX + 16) {
                mapCtx_.viewMinX = rawMinX;
                mapCtx_.viewMaxX = rawMaxX + 320;
            }
            if (mapMaxY >= 0 && rawMinY >= 0 && rawMaxY >= rawMinY && rawMaxY <= mapMaxY &&
                bestCamY >= rawMinY - 16 && bestCamY <= rawMaxY + 16) {
                mapCtx_.viewMinY = rawMinY;
                mapCtx_.viewMaxY = rawMaxY + 224;
            }
            // Iglesia de Soleil (0x07 presente y 0x85 pasado, MapA 0x0E de 512x1024):
            // La nave superior acaba en ty=24 (y=384..399), pero en ty=30..31 (y=480..511, cols 22..30)
            // hay restos de muro de otra estancia que asomaban en la esquina inferior derecha en 16:9.
            // Comprobar exclusivamente la firma directa de MapA 0x0E en WRAM evita tanto el destello al
            // salir (cuando $FE76 ya paso a 0x0001) como el destello al entrar (cuando $FE76 ya paso a
            // 0x0007 mientras el mapa 1024x1024 de Pueblo Soleil aun esta en pantalla durante el fundido).
            const bool isChurchMap0E =
                (mapWidthPx == 512 && mapHeightPx == 1024 && rowStrideBytes == 64 &&
                 (readWramWord(0x2C04U) & metatileMask) == 0x000U &&
                 (readWramWord(static_cast<uint16_t>(0x2C04U + 24U * 64U + 6U * 2U)) & metatileMask) == 0x009U &&
                 (readWramWord(static_cast<uint16_t>(0x2C04U + 24U * 64U + 7U * 2U)) & metatileMask) == 0x0B3U &&
                 (readWramWord(static_cast<uint16_t>(0x2C04U + 30U * 64U + 22U * 2U)) & metatileMask) == 0x008U);
            if (isChurchMap0E && bestCamY < 480) {
                mapCtx_.viewMaxY = std::min(mapCtx_.viewMaxY, 464);
            }
            // Arena de Patoso / Marionetas en salas 0x41 (presente) y 0x74 (pasado, MapA 0x4F 2048x1024):
            // Al comenzar el combate, el script 0x02B7B8 bloquea la camara en (0x06B0, 0x02F0) = (1712, 752),
            // lo que recortaba viewMinX=1712 y viewMaxX=2032 causando puerta estirada a la izquierda y
            // acantilado duplicado a la derecha. Fijar [1680..2048) muestra el muro oliva real (tx=105..106)
            // y el acantilado unico real (tx=125..127), rellenando el exterior con tierra marron 0x01D.
            if ((roomId == 0x0041U || roomId == 0x0074U) && mapWidthPx == 2048 &&
                bestCamX >= 1680 && bestCamY >= 700) {
                mapCtx_.viewMinX = 1680;
                mapCtx_.viewMaxX = 2048;
                mapCtx_.viewMinY = 0;
                mapCtx_.viewMaxY = mapHeightPx;
            }
            // Arena de Maestro Marioneta en salas 0x42 (presente) y 0x75 (pasado, MapA 0x50 512x512):
            // Al iniciar el combate, 0x028EB0 bloquea la camara en (176, 32); conservar la vista completa
            // del mapa [0..512)x[0..512) evita cualquier cambio visual brusco al empezar/acabar el jefe.
            if ((roomId == 0x0042U || roomId == 0x0075U) && mapWidthPx == 512 && mapHeightPx == 512) {
                mapCtx_.viewMinX = 0;
                mapCtx_.viewMaxX = 512;
                mapCtx_.viewMinY = 0;
                mapCtx_.viewMaxY = 512;
            }
        }
    }
    mapCtx_.rowStrideBytes = rowStrideBytes;
    mapCtx_.metatileMask = metatileMask;
    mapCtx_.baseCamX = bestCamX;
    mapCtx_.baseCamY = bestCamY;
    mapCtx_.baseHScroll = actualH;
    mapCtx_.baseVScroll = actualV;
    computeSoleilOobStyle(roomId, mapWidthPx, mapHeightPx, rowStrideBytes, metatileMask,
                          mapCtx_.viewMinX, mapCtx_.viewMaxX, mapCtx_.viewMinY, mapCtx_.viewMaxY,
                          isWorldMap,
                          mapCtx_.oobMode, mapCtx_.oobSubMode, mapCtx_.oobColorIdx, mapCtx_.oobHighPrio,
                          mapCtx_.oobUseSolidRgba, mapCtx_.oobSolidRgba);
    return true;
}

void Vdp::sampleActiveLayerRgb(int mdX, int mdY, uint8_t& outR, uint8_t& outG, uint8_t& outB) const {
    const bool h40 = isH40();
    const int activeW = h40 ? 320 : 256;
    const int sx = std::clamp(mdX, 0, activeW - 1);
    const int sy = std::clamp(mdY, 0, 223);

    const bool shEnabled = (regs_[12] & 0x08U) != 0U;
    uint8_t colorIdx = regs_[7] & 0x3FU;
    uint8_t prio = 0;
    uint8_t sh = shEnabled ? 0 : 1;

    const int planeWTiles = ((regs_[16] & 0x03U) == 0x03U) ? 128 : (((regs_[16] & 0x03U) == 0x01U) ? 64 : 32);
    const int planeHTiles = (((regs_[16] >> 4) & 0x03U) == 0x03U) ? 128 : ((((regs_[16] >> 4) & 0x03U) == 0x01U) ? 64 : 32);
    const uint32_t planeWMask = static_cast<uint32_t>(planeWTiles * 8 - 1);
    const uint32_t planeHMask = static_cast<uint32_t>(planeHTiles * 8 - 1);

    const uint16_t planeABase = static_cast<uint16_t>((regs_[2] & 0x38U) << 10);
    const uint16_t planeBBase = static_cast<uint16_t>((regs_[4] & 0x07U) << 13);
    const uint16_t windowBase = h40 ? static_cast<uint16_t>((regs_[3] & 0x3CU) << 10)
                                    : static_cast<uint16_t>((regs_[3] & 0x3EU) << 10);
    const int windowWTiles = h40 ? 64 : 32;

    const uint16_t hScrollBase = static_cast<uint16_t>((regs_[13] & 0x3FU) << 10);
    uint16_t hScrollOff = 0;
    switch (regs_[11] & 0x03U) {
        case 0x00: hScrollOff = 0; break;
        case 0x01: hScrollOff = static_cast<uint16_t>((sy & 7) * 4); break;
        case 0x02: hScrollOff = static_cast<uint16_t>((sy & ~7) * 4); break;
        case 0x03: hScrollOff = static_cast<uint16_t>(sy * 4); break;
        default: break;
    }
    const int hScrollA = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff)) & 0x03FFU);
    const int hScrollB = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff + 2U)) & 0x03FFU);
    const bool vScrollPer2Cell = (regs_[11] & 0x04U) != 0U;
    const int maxColPair = (activeW >> 4) - 1;
    const int colPair = std::clamp(sx >> 4, 0, maxColPair);

    auto sampleEntry = [&](uint16_t entry, int fineX, int fineY, uint8_t lowPrio, uint8_t highPrioVal) {
        const bool highPrio = (entry & 0x8000U) != 0U;
        if (shEnabled && highPrio) {
            sh = 1;
        }
        const uint8_t pal = static_cast<uint8_t>((entry >> 13) & 0x03U);
        const bool vFlip = (entry & 0x1000U) != 0U;
        const bool hFlip = (entry & 0x0800U) != 0U;
        const uint16_t tileIdx = entry & 0x07FFU;
        const int py = vFlip ? (7 - fineY) : fineY;
        const int px = hFlip ? (7 - fineX) : fineX;
        const uint8_t packed = vram_[static_cast<uint16_t>(tileIdx * 32U + py * 4U + (px >> 1))];
        const uint8_t cIdx = (px & 1) == 0 ? static_cast<uint8_t>(packed >> 4)
                                           : static_cast<uint8_t>(packed & 0x0FU);
        if (cIdx != 0U) {
            const uint8_t newPrio = highPrio ? highPrioVal : lowPrio;
            if (newPrio >= prio) {
                colorIdx = static_cast<uint8_t>((pal << 4) | cIdx);
                prio = newPrio;
            }
        }
    };

    // Plane B
    const int vScrollB = vScrollPer2Cell
                             ? static_cast<int>(vsram_[(colPair * 2 + 1) % 40] & 0x03FFU)
                             : static_cast<int>(vsram_[1] & 0x03FFU);
    const int worldXB = static_cast<int>(static_cast<uint32_t>(sx - hScrollB) & planeWMask);
    const int worldYB = static_cast<int>(static_cast<uint32_t>(sy + vScrollB) & planeHMask);
    const uint16_t entryB = readVramWord(static_cast<uint16_t>(
        planeBBase + ((worldYB >> 3) * planeWTiles + (worldXB >> 3)) * 2));
    sampleEntry(entryB, worldXB & 7, worldYB & 7, 1, 4);

    // Plane A / Window
    const int winHPos = static_cast<int>(regs_[17] & 0x1FU) * 16;
    const bool winRight = (regs_[17] & 0x80U) != 0U;
    const int winVPos = static_cast<int>(regs_[18] & 0x1FU) * 8;
    const bool winDown = (regs_[18] & 0x80U) != 0U;
    const bool inWinV = winDown ? (sy >= winVPos) : (sy < winVPos);
    const bool inWinH = winRight ? (sx >= winHPos) : (sx < winHPos);
    if (inWinV || inWinH) {
        const uint16_t entryW = readVramWord(static_cast<uint16_t>(
            windowBase + ((sy >> 3) * windowWTiles + (sx >> 3)) * 2));
        sampleEntry(entryW, sx & 7, sy & 7, 2, 5);
    } else {
        const int vScrollA = vScrollPer2Cell
                                 ? static_cast<int>(vsram_[(colPair * 2) % 40] & 0x03FFU)
                                 : static_cast<int>(vsram_[0] & 0x03FFU);
        const int worldXA = static_cast<int>(static_cast<uint32_t>(sx - hScrollA) & planeWMask);
        const int worldYA = static_cast<int>(static_cast<uint32_t>(sy + vScrollA) & planeHMask);
        const uint16_t entryA = readVramWord(static_cast<uint16_t>(
            planeABase + ((worldYA >> 3) * planeWTiles + (worldXA >> 3)) * 2));
        sampleEntry(entryA, worldXA & 7, worldYA & 7, 2, 5);
    }

    decodeMdColor(cram_[colorIdx & 0x3FU], outR, outG, outB);
    if (shEnabled) {
        if (sh == 0) {
            outR >>= 1;
            outG >>= 1;
            outB >>= 1;
        } else if (sh == 2) {
            outR = static_cast<uint8_t>(128 + (outR >> 1));
            outG = static_cast<uint8_t>(128 + (outG >> 1));
            outB = static_cast<uint8_t>(128 + (outB >> 1));
        }
    }
}

void Vdp::detectUniformBorderColor() {
    borderRgb_ = {0, 0, 0};
    const int activeW = isH40() ? 320 : 256;
    const int pts[6][2] = {
        {0, 0}, {activeW - 1, 0},
        {0, 112}, {activeW - 1, 112},
        {0, 223}, {activeW - 1, 223}
    };
    uint8_t r0 = 0, g0 = 0, b0 = 0;
    sampleActiveLayerRgb(pts[0][0], pts[0][1], r0, g0, b0);
    for (int i = 1; i < 6; ++i) {
        uint8_t r = 0, g = 0, b = 0;
        sampleActiveLayerRgb(pts[i][0], pts[i][1], r, g, b);
        if (r != r0 || g != g0 || b != b0) {
            return;
        }
    }
    borderRgb_ = {r0, g0, b0};
}

void Vdp::detectPauseMenuWall(uint16_t windowBase, int windowWTiles) {
    // Detectar el menu de pausa/inventario/guardar de Soleil en Window:
    // busca 2 filas separadoras de ladrillos (separadas 4 tiles en vertical)
    // identicas en columnas 5..12 con periodo horizontal de 4 tiles y textura real.
    for (int r = 5; r <= 14; ++r) {
        bool match = true;
        std::array<uint16_t, 4> pattern{};
        for (int i = 0; i < 4; ++i) {
            const uint16_t e0 = readVramWord(static_cast<uint16_t>(windowBase + (r * windowWTiles + (5 + i)) * 2));
            const uint16_t e1 = readVramWord(static_cast<uint16_t>(windowBase + (r * windowWTiles + (9 + i)) * 2));
            const uint16_t e2 = readVramWord(static_cast<uint16_t>(windowBase + ((r + 4) * windowWTiles + (5 + i)) * 2));
            const uint16_t e3 = readVramWord(static_cast<uint16_t>(windowBase + ((r + 4) * windowWTiles + (9 + i)) * 2));
            if (e0 != e1 || e0 != e2 || e0 != e3) {
                match = false;
                break;
            }
            pattern[static_cast<size_t>(i)] = e0;
        }
        if (!match) {
            continue;
        }

        // Comprobar que los 4 tiles del patron tienen textura real (>= 2 colores en cada tile)
        // para elegir siempre la fila de ladrillos tallados y nunca una fila de huecos vacios.
        bool allTextured = true;
        for (int i = 0; i < 4; ++i) {
            const uint16_t tileIdx = pattern[static_cast<size_t>(i)] & 0x07FFU;
            bool tileTextured = false;
            uint8_t firstColor = 0xFFU;
            for (int py = 0; py < 8 && !tileTextured; ++py) {
                for (int px = 0; px < 8; px += 2) {
                    const uint8_t packed = vram_[static_cast<uint16_t>(tileIdx * 32U + py * 4U + (px >> 1))];
                    const uint8_t c0 = static_cast<uint8_t>(packed >> 4);
                    const uint8_t c1 = static_cast<uint8_t>(packed & 0x0FU);
                    if (firstColor == 0xFFU) {
                        firstColor = c0;
                    }
                    if (c0 != firstColor || c1 != firstColor) {
                        tileTextured = true;
                        break;
                    }
                }
            }
            if (!tileTextured) {
                allTextured = false;
                break;
            }
        }
        if (allTextured) {
            menuWallMode_ = MenuWallMode::PauseBricks;
            menuWallTiles_ = pattern;
            menuWallScrollX_ = 0;
            menuWallScrollY_ = 0;
            return;
        }
    }
}

void Vdp::detectFileSelectWall(uint16_t planeBBase, int planeWTiles, int planeHTiles, int hScrollB, int vScrollB) {
    // Detectar pantalla de elegir partida / introducir nombre:
    // Plane B dibuja una cuadricula uniforme de bloques biselados 2x2 (16x16 px) en el centro
    // (6x6 tiles = 3x3 bloques) mientras el texto va en Plane A.
    if ((regs_[11] & 0x07U) != 0U) {
        return; // Solo en scroll de pantalla completa (evita efectos de ondas de la intro)
    }
    const int tileWMask = planeWTiles - 1;
    const int tileHMask = planeHTiles - 1;
    const int baseCol = (((96 - hScrollB) >> 3) & tileWMask);
    const int baseRow = (((64 + vScrollB) >> 3) & tileHMask);

    std::array<uint16_t, 4> pattern{};
    for (int dr = 0; dr < 2; ++dr) {
        for (int dc = 0; dc < 2; ++dc) {
            const int r = (baseRow + dr) & tileHMask;
            const int c = (baseCol + dc) & tileWMask;
            const uint16_t entry = readVramWord(static_cast<uint16_t>(
                planeBBase + (r * planeWTiles + c) * 2));
            pattern[static_cast<size_t>((r & 1) * 2 + (c & 1))] = entry;
        }
    }

    for (int dr = 0; dr < 6; ++dr) {
        for (int dc = 0; dc < 6; ++dc) {
            const int r = (baseRow + dr) & tileHMask;
            const int c = (baseCol + dc) & tileWMask;
            const uint16_t entry = readVramWord(static_cast<uint16_t>(
                planeBBase + (r * planeWTiles + c) * 2));
            if (entry != pattern[static_cast<size_t>((r & 1) * 2 + (c & 1))]) {
                return;
            }
        }
    }

    // Verificar textura real (>= 2 colores distintos) para no activarlo en fondos lisos/vacios
    bool hasTexture = false;
    uint8_t firstColor = 0xFFU;
    for (int i = 0; i < 4 && !hasTexture; ++i) {
        const uint16_t tileIdx = pattern[static_cast<size_t>(i)] & 0x07FFU;
        for (int py = 0; py < 8 && !hasTexture; ++py) {
            for (int px = 0; px < 8; px += 2) {
                const uint8_t packed = vram_[static_cast<uint16_t>(tileIdx * 32U + py * 4U + (px >> 1))];
                const uint8_t c0 = static_cast<uint8_t>(packed >> 4);
                const uint8_t c1 = static_cast<uint8_t>(packed & 0x0FU);
                if (firstColor == 0xFFU) {
                    firstColor = c0;
                }
                if (c0 != firstColor || c1 != firstColor) {
                    hasTexture = true;
                    break;
                }
            }
        }
    }
    if (hasTexture) {
        menuWallMode_ = MenuWallMode::FileSelectGrid;
        menuWallTiles_ = pattern;
        menuWallScrollX_ = hScrollB;
        menuWallScrollY_ = vScrollB;

        // Comprobar si el marco dorado original deja 1 tile negro vacio en fila 0, fila 27 y col 0
        // (como en la pantalla de elegir partida de Soleil, que ocupa 312x208 desplazada a la derecha):
        // si es asi, expandimos el marco 1 tile a los bordes exactos de 320x224 para que 4:3 llene
        // la pantalla completa centrado y 16:9 / 8:7 / 1:1 sean 100% simetricos.
        if (hScrollB == 0 && vScrollB == 0 && planeWTiles >= 40 && planeHTiles >= 28) {
            const uint16_t emptyCorner = readVramWord(planeBBase);
            const uint16_t row0Mid = readVramWord(static_cast<uint16_t>(planeBBase + 10 * 2));
            const uint16_t row27Mid = readVramWord(static_cast<uint16_t>(planeBBase + (27 * planeWTiles + 10) * 2));
            const uint16_t col0Mid = readVramWord(static_cast<uint16_t>(planeBBase + (10 * planeWTiles) * 2));
            const uint16_t row1Mid = readVramWord(static_cast<uint16_t>(planeBBase + (1 * planeWTiles + 10) * 2));
            const uint16_t col1Mid = readVramWord(static_cast<uint16_t>(planeBBase + (10 * planeWTiles + 1) * 2));
            const uint16_t col39Mid = readVramWord(static_cast<uint16_t>(planeBBase + (10 * planeWTiles + 39) * 2));
            fileSelectExpandFrame_ = (row0Mid == emptyCorner && row27Mid == emptyCorner && col0Mid == emptyCorner &&
                                      row1Mid != emptyCorner && col1Mid != emptyCorner && col39Mid != emptyCorner);
        }
    }
}

void Vdp::remapFileSelectPlaneBTile(int tx, int ty, int& outSrcTx, int& outSrcTy) {
    // Expande el marco original (Cols 1..39 x Rows 1..26) a toda la pantalla 4:3 (Cols 0..39 x Rows 0..27)
    // manteniendo intacta toda la cuadricula interior, el texto (Plane A) y el sprite del heroe.
    if (ty == 0) {
        outSrcTy = 1;
        outSrcTx = (tx <= 3) ? (tx + 1) : ((tx == 4) ? 6 : tx);
        return;
    }
    if (ty == 1) {
        if (tx <= 3) {
            outSrcTx = tx + 1;
            outSrcTy = 2;
        } else if (tx >= 36) {
            outSrcTx = tx;
            outSrcTy = 2;
        } else {
            outSrcTx = 10;
            outSrcTy = 2; // Relleno granate liso interior
        }
        return;
    }
    if (ty == 2) {
        if (tx <= 1) {
            outSrcTx = tx + 1;
            outSrcTy = 3;
        } else if (tx >= 38) {
            outSrcTx = tx;
            outSrcTy = 3;
        } else {
            outSrcTx = 10;
            outSrcTy = 2;
        }
        return;
    }
    if (ty == 3) {
        if (tx == 0) {
            outSrcTx = 1;
            outSrcTy = 4;
        } else if (tx == 39) {
            outSrcTx = 39;
            outSrcTy = 4;
        } else {
            outSrcTx = 10;
            outSrcTy = 2;
        }
        return;
    }
    if (ty == 27) {
        outSrcTy = 26;
        outSrcTx = (tx <= 1) ? (tx + 1) : ((tx == 2) ? 4 : tx);
        return;
    }
    if (ty >= 23 && ty <= 26) {
        if (tx == 0) {
            outSrcTx = 1;
            outSrcTy = ty - 1;
        } else if (tx == 39) {
            outSrcTx = 39;
            outSrcTy = ty - 1;
        } else if (tx == 1 || ty == 26) {
            outSrcTx = 10;
            outSrcTy = 2;
        } else {
            outSrcTx = tx;
            outSrcTy = ty;
        }
        return;
    }
    // Filas centrales (ty = 4..22)
    if (tx == 0) {
        outSrcTx = 1;
        outSrcTy = ((ty & 1) != 0) ? 5 : 6;
    } else if (tx == 1) {
        outSrcTx = 10;
        outSrcTy = 2;
    } else if (tx == 39) {
        outSrcTx = 39;
        outSrcTy = ((ty & 1) != 0) ? 5 : 6;
    } else {
        outSrcTx = tx;
        outSrcTy = ty;
    }
}

void Vdp::renderMenuWallPixel(int mdX, int mdY, uint8_t& outR, uint8_t& outG, uint8_t& outB) const {
    const int worldX = (menuWallMode_ == MenuWallMode::FileSelectGrid) ? (mdX - menuWallScrollX_) : mdX;
    const int worldY = (menuWallMode_ == MenuWallMode::FileSelectGrid) ? (mdY + menuWallScrollY_) : mdY;
    const int tileX = (worldX >= 0) ? (worldX >> 3) : -((-worldX + 7) >> 3);
    const int tileY = (worldY >= 0) ? (worldY >> 3) : -((-worldY + 7) >> 3);
    const int fineX = worldX - tileX * 8;
    const int fineY = worldY - tileY * 8;

    const int patIdx = (menuWallMode_ == MenuWallMode::FileSelectGrid)
                           ? (((tileY & 1) * 2) + (tileX & 1))
                           : ((tileX + ((tileY & 1) * 2)) & 3);
    const uint16_t entry = menuWallTiles_[static_cast<size_t>(patIdx)];
    const uint8_t pal = static_cast<uint8_t>((entry >> 13) & 0x03U);
    const bool vFlip = (entry & 0x1000U) != 0U;
    const bool hFlip = (entry & 0x0800U) != 0U;
    const uint16_t tileIdx = entry & 0x07FFU;

    const int py = vFlip ? (7 - fineY) : fineY;
    const int px = hFlip ? (7 - fineX) : fineX;
    const uint8_t packed = vram_[static_cast<uint16_t>(tileIdx * 32U + py * 4U + (px >> 1))];
    const uint8_t cIdx = (px & 1) == 0 ? static_cast<uint8_t>(packed >> 4)
                                       : static_cast<uint8_t>(packed & 0x0FU);

    const uint8_t fullColor = (cIdx != 0U) ? static_cast<uint8_t>((pal << 4) | cIdx)
                                           : static_cast<uint8_t>(regs_[7] & 0x3FU);
    decodeMdColor(cram_[fullColor & 0x3FU], outR, outG, outB);

    // Sombreado sutil para que el marco original del menu destaque en primer plano:
    // ~78% en los ladrillos oscuros de pausa y ~62% en la cuadricula granate del selector de partida.
    const int shade = (menuWallMode_ == MenuWallMode::FileSelectGrid) ? 158 : 200;
    outR = static_cast<uint8_t>((static_cast<int>(outR) * shade) >> 8);
    outG = static_cast<uint8_t>((static_cast<int>(outG) * shade) >> 8);
    outB = static_cast<uint8_t>((static_cast<int>(outB) * shade) >> 8);
}

uint16_t Vdp::sampleLightCrusaderTile(uint16_t gridAddr,
                                      int worldX,
                                      int worldY,
                                      const uint8_t* wramSrc) const {
    if (wramSrc == nullptr || worldX < 0 || worldX >= 2048 || worldY < 0 || worldY >= 1024) {
        return 0;
    }
    auto readWord = [&](uint16_t addr) -> uint16_t {
        return static_cast<uint16_t>((static_cast<uint16_t>(wramSrc[addr]) << 8) |
                                     wramSrc[static_cast<uint16_t>(addr + 1U)]);
    };
    const int gx = (worldX >> 7) & 15;
    const int gy = (worldY >> 6) & 15;
    const uint8_t chunkId = wramSrc[static_cast<uint16_t>(gridAddr + static_cast<uint16_t>(gy * 16 + gx))];
    const int rowInChunk = (worldY >> 3) & 7;
    const int pairInChunk = (worldX >> 4) & 7;
    const uint16_t chunkEntryAddr = static_cast<uint16_t>(
        0x1000U + static_cast<uint16_t>(chunkId) * 128U +
        static_cast<uint16_t>(rowInChunk * 16 + pairInChunk * 2));
    const int16_t pairOff = static_cast<int16_t>(readWord(chunkEntryAddr) & 0xFFFEU);
    const int half = ((worldX & 8) != 0) ? 2 : 0;
    const uint16_t tileWordAddr = static_cast<uint16_t>((0x5000 + static_cast<int>(pairOff) + half) & 0xFFFF);
    return readWord(tileWordAddr);
}

int Vdp::verifyLightCrusaderPlane(uint16_t gridAddr,
                                  int candCamX,
                                  int candCamY,
                                  uint16_t planeBase,
                                  int actualHScroll,
                                  int actualVScroll,
                                  bool allowZeroNonZero,
                                  bool strictFallback,
                                  const uint8_t* wramSrc) const {
    static constexpr int kSampleX[5] = {24, 96, 160, 224, 296};
    static constexpr int kSampleY[4] = {48, 96, 144, 192};

    int matches = 0;
    int nonZero = 0;
    for (int sy : kSampleY) {
        const int vramY = (sy + actualVScroll) & 255;
        const int vramRow = vramY >> 3;
        for (int sx : kSampleX) {
            const int vramX = (sx - actualHScroll) & 511;
            const int vramCol = vramX >> 3;
            const uint16_t actual = readVramWord(static_cast<uint16_t>(
                planeBase + (vramRow * 64 + vramCol) * 2));
            const uint16_t expected = sampleLightCrusaderTile(gridAddr, candCamX + sx, candCamY + sy, wramSrc);
            if (actual == expected) {
                ++matches;
                if (expected != 0U) {
                    ++nonZero;
                }
            }
        }
    }
    if (strictFallback) {
        if (matches < 16 || nonZero < 3) {
            return -1;
        }
        return matches * 16 + nonZero;
    }
    if (matches < 12) {
        return -1;
    }
    if (nonZero < 2) {
        if (allowZeroNonZero) {
            if (matches < 18) {
                return -1;
            }
        } else if (nonZero < 1 || matches < 18) {
            return -1;
        }
    }
    return matches * 16 + nonZero;
}

void Vdp::computeLightCrusaderBottomMask(int originXA,
                                         int baseYA,
                                         int originXB,
                                         int baseYB,
                                         const uint8_t* wramSrc) const {
    lcCtx_.bottomReachable.fill(0);
    lcCtx_.bottomMaskComputed = true;
    if (wramSrc == nullptr || (!lcCtx_.planeBActive && !lcCtx_.planeAActive)) {
        return;
    }

    constexpr int kCols = 40;
    constexpr int kSeedRows = 4; // mdY = 192..223
    constexpr int kExtRows = 8;  // mdY = 224..287
    constexpr int kTotalRows = kSeedRows + kExtRows; // 12 filas (480 celdas)

    uint8_t nonEmpty[kTotalRows * kCols]{};
    uint8_t visited[kTotalRows * kCols]{};
    uint16_t queue[kTotalRows * kCols]{};
    int qHead = 0;
    int qTail = 0;

    auto cellHasTile = [&](int cx, int ry) -> bool {
        const int my0 = 192 + ry * 8;
        const int my1 = my0 + 7;
        const int mx0 = cx * 8;
        const int mx1 = mx0 + 7;
        if (lcCtx_.planeBActive) {
            const int wyB0 = baseYB + my0;
            const int wyB1 = baseYB + my1;
            if (!isVramTileBlank(sampleLightCrusaderTile(0x0E00U, originXB + mx0, wyB0, wramSrc)) ||
                !isVramTileBlank(sampleLightCrusaderTile(0x0E00U, originXB + mx1, wyB0, wramSrc)) ||
                !isVramTileBlank(sampleLightCrusaderTile(0x0E00U, originXB + mx0, wyB1, wramSrc)) ||
                !isVramTileBlank(sampleLightCrusaderTile(0x0E00U, originXB + mx1, wyB1, wramSrc))) {
                return true;
            }
        }
        if (lcCtx_.planeAActive) {
            const int wyA0 = baseYA + my0;
            const int wyA1 = baseYA + my1;
            if (!isVramTileBlank(sampleLightCrusaderTile(0x0F00U, originXA + mx0, wyA0, wramSrc)) ||
                !isVramTileBlank(sampleLightCrusaderTile(0x0F00U, originXA + mx1, wyA0, wramSrc)) ||
                !isVramTileBlank(sampleLightCrusaderTile(0x0F00U, originXA + mx0, wyA1, wramSrc)) ||
                !isVramTileBlank(sampleLightCrusaderTile(0x0F00U, originXA + mx1, wyA1, wramSrc))) {
                return true;
            }
        }
        return false;
    };

    for (int ry = 0; ry < kTotalRows; ++ry) {
        for (int cx = 0; cx < kCols; ++cx) {
            if (cellHasTile(cx, ry)) {
                const int idx = ry * kCols + cx;
                nonEmpty[idx] = 1;
                if (ry < kSeedRows) {
                    visited[idx] = 1;
                    queue[qTail++] = static_cast<uint16_t>(idx);
                }
            }
        }
    }

    while (qHead < qTail) {
        const int cur = queue[qHead++];
        const int cy = cur / kCols;
        const int cx = cur - cy * kCols;
        for (int dy = -1; dy <= 1; ++dy) {
            const int ny = cy + dy;
            if (ny < 0 || ny >= kTotalRows) {
                continue;
            }
            for (int dx = -1; dx <= 1; ++dx) {
                if (dx == 0 && dy == 0) {
                    continue;
                }
                const int nx = cx + dx;
                if (nx < 0 || nx >= kCols) {
                    continue;
                }
                const int nIdx = ny * kCols + nx;
                if (nonEmpty[nIdx] && !visited[nIdx]) {
                    visited[nIdx] = 1;
                    queue[qTail++] = static_cast<uint16_t>(nIdx);
                }
            }
        }
    }

    for (int ry = kSeedRows; ry < kTotalRows; ++ry) {
        for (int cx = 0; cx < kCols; ++cx) {
            lcCtx_.bottomReachable[(ry - kSeedRows) * kCols + cx] = visited[ry * kCols + cx];
        }
    }
}

bool Vdp::tryActivateLightCrusaderPlane(uint16_t gridAddr,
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
                                        int& outVScroll) const {
    if (wramSrc == nullptr) {
        return false;
    }
    const int actualH = (-actualHScroll) & 511;
    const int actualV = actualVScroll & 255;

    int bestScore = -1;
    int bestCamX = 0;
    int bestCamY = 0;

    auto consider = [&](int candX, int candY, bool allowZero, bool strictFallback = false) {
        const int wx = candX & 2047;
        const int wy = candY & 1023;
        const int score = verifyLightCrusaderPlane(
            gridAddr, wx, wy, planeBase, actualHScroll, actualVScroll,
            allowZero, strictFallback, wramSrc);
        if (score > bestScore) {
            bestScore = score;
            bestCamX = wx;
            bestCamY = wy;
        }
    };

    // Ajuste de bits bajos a actualH / actualV para absorber temblores de pantalla ($FFEFF6) o retraso de 1 frame.
    auto considerAligned = [&](int rawX, int rawY, bool allowZero) {
        int dH = (actualH - (rawX & 511)) & 511;
        if (dH >= 256) dH -= 512;
        int dV = (actualV - (rawY & 255)) & 255;
        if (dV >= 128) dV -= 256;
        consider(rawX + dH, rawY + dV, allowZero);
    };

    // 0) Si Plane B ya se verifico, probar su misma camara alineada a este plano EN PRIMER LUGAR:
    //    en salas donde Plane A esta vacio en los 20 puntos centrales (ej. P0-05 con jardineras solo
    //    en el borde derecho de 16:9), esto evita que un cuadrante vacio antiguo de prevCamX/wramCamX
    //    empate a 20/20 con ceros y oculte los objetos de Plane A en el borde.
    if (hasRefCam) {
        considerAligned(refCamX, refCamY, allowZeroNonZero);
    }

    // 1) Continuidad desde el fotograma anterior via delta de scroll del VDP
    if (prevActive) {
        int stepH = (actualH - prevHScroll) & 511;
        if (stepH >= 256) stepH -= 512;
        int stepV = (actualV - prevVScroll) & 255;
        if (stepV >= 128) stepV -= 256;
        if (std::abs(stepH) <= 128 && std::abs(stepV) <= 128) {
            consider(prevCamX + stepH, prevCamY + stepV, allowZeroNonZero);
        }
    }

    // 2) Candidato directo desde los registros de camara de Light Crusader
    considerAligned(wramCamX, wramCamY, allowZeroNonZero);

    // 3) Candidato secundario desde ($FFC8BC + 0x0480, $FFC8BE + 0x01E0) (0x005A44)
    if (bestScore < 0) {
        const auto readSrcWord = [&](uint16_t addr) -> uint16_t {
            return static_cast<uint16_t>((static_cast<uint16_t>(wramSrc[addr]) << 8) |
                                         wramSrc[static_cast<uint16_t>(addr + 1U)]);
        };
        const int baseX = static_cast<int>(static_cast<int16_t>(readSrcWord(0xC8BCU))) + 0x0480;
        const int baseY = static_cast<int>(static_cast<int16_t>(readSrcWord(0xC8BEU))) + 0x01E0;
        considerAligned(baseX, baseY, allowZeroNonZero);
    }

    // 4) Fallback de cuadrante completo (4x4 = 16 candidatos en 2048x1024): exige coincidencia estricta
    //    (>=16/20 y >=3 tiles no vacios) para no engancharse jamas a un cuadrante falso o vacio.
    if (bestScore < 0) {
        for (int qy = 0; qy < 4; ++qy) {
            for (int qx = 0; qx < 4; ++qx) {
                consider(qx * 512 + actualH, qy * 256 + actualV, false, true);
            }
        }
    }

    if (bestScore < 0) {
        return false;
    }

    outCamX = bestCamX;
    outCamY = bestCamY;
    outHScroll = actualH;
    outVScroll = actualV;
    return true;
}

void Vdp::prepareLightCrusaderFrameContext(const LightCrusaderMapContext& prevLcCtx) {
    if (!isH40() || workRam_ == nullptr) {
        detectUniformBorderColor();
        return;
    }

    const uint16_t mainMode = readWramWord(0xEA04U);
    if (mainMode != 0x001CU && mainMode != 0x0020U) {
        detectUniformBorderColor();
        return;
    }

    const int planeWTiles = ((regs_[16] & 0x03U) == 0x03U) ? 128 : (((regs_[16] & 0x03U) == 0x01U) ? 64 : 32);
    const int planeHTiles = (((regs_[16] >> 4) & 0x03U) == 0x03U) ? 128 : ((((regs_[16] >> 4) & 0x03U) == 0x01U) ? 64 : 32);
    if (planeWTiles != 64 || planeHTiles != 32 || (regs_[11] & 0x04U) != 0U) {
        detectUniformBorderColor();
        return;
    }

    // Si Window cubre toda la pantalla (inventario, pausa, equipamiento, mapa, tienda),
    // mantener 4:3 limpio centrado.
    const int winHPos = static_cast<int>(regs_[17] & 0x1FU) * 16;
    const bool winRight = (regs_[17] & 0x80U) != 0U;
    const int winVPos = static_cast<int>(regs_[18] & 0x1FU) * 8;
    const bool winDown = (regs_[18] & 0x80U) != 0U;
    const bool fullScreenWindow =
        (!winDown && winVPos >= 224) || (winDown && winVPos == 0) ||
        (!winRight && winHPos >= 320) || (winRight && winHPos == 0);
    if (fullScreenWindow) {
        detectUniformBorderColor();
        return;
    }

    const uint16_t planeABase = static_cast<uint16_t>((regs_[2] & 0x38U) << 10);
    const uint16_t planeBBase = static_cast<uint16_t>((regs_[4] & 0x07U) << 13);
    const uint16_t hScrollBase = static_cast<uint16_t>((regs_[13] & 0x3FU) << 10);
    constexpr int kMidY = 112;
    uint16_t hScrollOff = 0;
    switch (regs_[11] & 0x03U) {
        case 0x00: hScrollOff = 0; break;
        case 0x01: hScrollOff = static_cast<uint16_t>((kMidY & 7) * 4); break;
        case 0x02: hScrollOff = static_cast<uint16_t>((kMidY & ~7) * 4); break;
        case 0x03: hScrollOff = static_cast<uint16_t>(kMidY * 4); break;
        default: break;
    }
    const int hScrollA = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff)) & 0x03FFU);
    const int hScrollB = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff + 2U)) & 0x03FFU);
    const int vScrollA = static_cast<int>(vsram_[0] & 0x03FFU);
    const int vScrollB = static_cast<int>(vsram_[1] & 0x03FFU);

    const int wramCamXA = static_cast<int>(readWramWord(0xEA22U));
    const int wramCamYA = static_cast<int>(readWramWord(0xEA26U));
    const int wramCamXB = static_cast<int>(readWramWord(0xEA3AU));
    const int wramCamYB = static_cast<int>(readWramWord(0xEA3EU));
    const uint8_t ea06 = static_cast<uint8_t>(readWramWord(0xEA06U) & 0xFFU);
    const bool hasGameplayTopHud = (!winDown && winVPos == 32 && !winRight && winHPos == 0);

    // Maquina de estados de cambio de sala en Light Crusader ($FFEA06):
    // - 0x02 / 0x2A: inicia fundido de salida y descomprime ya la sala nueva en WRAM ($006FEE)
    //   mientras VRAM sigue mostrando la sala saliente.
    // - 0x04 / 0x2C: espera fin de fundido de salida (VRAM = sala saliente, WRAM = sala nueva).
    // - 0x00 / 0x06 / 0x20 / 0x28 / 0x2E (o display off): carga VRAM de la sala nueva con pantalla negra.
    // - 0x08..0x12: sala nueva ya en VRAM y WRAM.
    const bool isLoadingState = ((regs_[1] & 0x40U) == 0U) ||
                                (ea06 == 0x00U || ea06 == 0x06U || ea06 == 0x20U ||
                                 ea06 == 0x28U || ea06 == 0x2EU);
    const bool isFadeOutState = (ea06 == 0x02U || ea06 == 0x04U ||
                                 ea06 == 0x2AU || ea06 == 0x2CU);

    if (isLoadingState) {
        lcHasSavedWram_ = false;
        if (hasGameplayTopHud) {
            lcCtx_.active = true;
            lcCtx_.hasTopHud = true;
            return;
        }
        detectUniformBorderColor();
        return;
    }

    // 1) En juego normal y entrada de sala (NO durante fundido de salida 0x02/0x04/0x2A/0x2C):
    //    verificar Plane B ($E000 -> $FFFF0E00) contra la WRAM viva.
    //    Omitir este paso durante el fundido de salida impide que la sala entrante en workRam_
    //    sobrescriba lcSavedWram_ por falsa coincidencia de zonas negras (costura en mdX=8 / mdY<32).
    if (!isFadeOutState) {
        lcCtx_.planeBActive = tryActivateLightCrusaderPlane(
            0x0E00U, planeBBase, hScrollB, vScrollB, wramCamXB, wramCamYB,
            prevLcCtx.planeBActive, prevLcCtx.baseCamXB, prevLcCtx.baseCamYB,
            prevLcCtx.baseHScrollB, prevLcCtx.baseVScrollB,
            false, false, 0, 0,
            workRam_,
            lcCtx_.baseCamXB, lcCtx_.baseCamYB, lcCtx_.baseHScrollB, lcCtx_.baseVScrollB);

        if (lcCtx_.planeBActive) {
            std::memcpy(lcSavedWram_.data(), workRam_, lcSavedWram_.size());
            lcHasSavedWram_ = true;

            // Probar siempre primero si Plane A coincide con el mapa completo WRAM $FFFF0F00
            // (cubre salas normales y tambien jefes tipo Tanque P5-38 que usan $FFFF0F00 con scroll propio).
            // Si no coincide y Plane A tiene scroll independiente (Escorpion P4-2C con H-Int $C7B0 o Masa
            // P5-2A con 0x0055DC), renderizar directamente desde VRAM (planeABase) suprimiendo lineas aparcadas.
            const bool planeAIndependent =
                (wramCamXA != wramCamXB) || (wramCamYA != wramCamYB);
            const int candCamXA = planeAIndependent ? (wramCamXA & 2047) : wramCamXA;
            const int candCamYA = planeAIndependent ? (wramCamYA & 1023) : wramCamYA;
            lcCtx_.planeAActive = tryActivateLightCrusaderPlane(
                0x0F00U, planeABase, hScrollA, vScrollA, candCamXA, candCamYA,
                prevLcCtx.planeAActive, prevLcCtx.baseCamXA, prevLcCtx.baseCamYA,
                prevLcCtx.baseHScrollA, prevLcCtx.baseVScrollA,
                !planeAIndependent, !planeAIndependent, lcCtx_.baseCamXB, lcCtx_.baseCamYB,
                workRam_,
                lcCtx_.baseCamXA, lcCtx_.baseCamYA, lcCtx_.baseHScrollA, lcCtx_.baseVScrollA);

            if (!lcCtx_.planeAActive && planeAIndependent) {
                lcCtx_.planeABossVram = true;
                const bool isHIntBoss = ((regs_[11] & 0x03U) == 0U) &&
                                        (wramCamXA == 0xFF00 || wramCamXA == 0xFEC0);
                const bool isDragon = isHIntBoss && (wramCamXA == 0xFEC0);
                lcCtx_.planeABossHInt = isHIntBoss;
                lcCtx_.planeABossDragon = isDragon;
                const uint16_t e882 = readWramWord(0xE882U);
                if (isDragon) {
                    const uint16_t c7b0 = readWramWord(0xC7B0U);
                    const int signedH = static_cast<int>(static_cast<int16_t>(readWramWord(0xC7B2U)));
                    const int signedY = static_cast<int>(static_cast<int16_t>(readWramWord(0xEA26U)));
                    lcCtx_.planeABossHidden = (e882 == 0U) || (c7b0 == 0U && (signedH & 0x03FF) == 0x0140);
                    lcCtx_.bossParkedH = 0x0140;
                    lcCtx_.bossRealH = signedH;
                    lcCtx_.bossRealY = signedY;
                } else if (isHIntBoss) {
                    const uint16_t c7b0 = readWramWord(0xC7B0U);
                    const int realH = static_cast<int>(readWramWord(0xC7B2U) & 0x03FFU);
                    lcCtx_.planeABossHidden = (e882 == 0U) || (c7b0 == 0U && realH == 0x0100);
                    lcCtx_.bossParkedH = 0x0100;
                    lcCtx_.bossRealH = realH;
                    lcCtx_.bossRealY = 0;
                } else {
                    const uint16_t e874 = readWramWord(0xE874U);
                    const uint8_t e878 = workRam_[0xE878U];
                    lcCtx_.planeABossHidden = (e882 == 0U) || ((e878 & 0x80U) == 0U);
                    lcCtx_.bossParkedH = static_cast<int>((e874 + 0x00E0U) & 0x03FFU);
                    lcCtx_.bossRealH = static_cast<int>((-static_cast<int>(static_cast<int16_t>(wramCamXA))) & 0x03FF);
                    lcCtx_.bossRealY = 0;
                }
            } else {
                lcCtx_.planeABossVram = false;
                lcCtx_.planeABossHidden = false;
                lcCtx_.planeABossHInt = false;
                lcCtx_.planeABossDragon = false;
            }

            lcCtx_.active = true;
            lcCtx_.hasTopHud = hasGameplayTopHud;
            return;
        }
    }

    // 2) Durante fundido de salida (0x02/0x04/0x2A/0x2C), Light Crusader ya descomprimio la sala nueva
    //    en WRAM ($FFFF0E00+) mientras la sala saliente sigue fundiendose en VRAM: usar exclusivamente
    //    la instantanea lcSavedWram_ mantiene el fundido 100% a pantalla completa sin costuras.
    if (lcHasSavedWram_) {
        const auto readSavedWord = [&](uint16_t addr) -> uint16_t {
            return static_cast<uint16_t>((static_cast<uint16_t>(lcSavedWram_[addr]) << 8) |
                                         lcSavedWram_[static_cast<uint16_t>(addr + 1U)]);
        };
        const int savedCamXA = static_cast<int>(readSavedWord(0xEA22U));
        const int savedCamYA = static_cast<int>(readSavedWord(0xEA26U));
        const int savedCamXB = static_cast<int>(readSavedWord(0xEA3AU));
        const int savedCamYB = static_cast<int>(readSavedWord(0xEA3EU));

        lcCtx_.planeBActive = tryActivateLightCrusaderPlane(
            0x0E00U, planeBBase, hScrollB, vScrollB, savedCamXB, savedCamYB,
            prevLcCtx.planeBActive, prevLcCtx.baseCamXB, prevLcCtx.baseCamYB,
            prevLcCtx.baseHScrollB, prevLcCtx.baseVScrollB,
            false, false, 0, 0,
            lcSavedWram_.data(),
            lcCtx_.baseCamXB, lcCtx_.baseCamYB, lcCtx_.baseHScrollB, lcCtx_.baseVScrollB);

        if (lcCtx_.planeBActive) {
            const bool savedPlaneAIndependent =
                (savedCamXA != savedCamXB) || (savedCamYA != savedCamYB) || prevLcCtx.planeABossVram;
            if (savedPlaneAIndependent) {
                lcCtx_.planeAActive = false;
                lcCtx_.planeABossVram = true;
                lcCtx_.planeABossHidden = prevLcCtx.planeABossHidden;
                lcCtx_.planeABossHInt = prevLcCtx.planeABossHInt;
                lcCtx_.planeABossDragon = prevLcCtx.planeABossDragon;
                lcCtx_.bossParkedH = prevLcCtx.bossParkedH;
                lcCtx_.bossRealH = prevLcCtx.bossRealH;
                lcCtx_.bossRealY = prevLcCtx.bossRealY;
            } else {
                lcCtx_.planeAActive = tryActivateLightCrusaderPlane(
                    0x0F00U, planeABase, hScrollA, vScrollA, savedCamXA, savedCamYA,
                    prevLcCtx.planeAActive, prevLcCtx.baseCamXA, prevLcCtx.baseCamYA,
                    prevLcCtx.baseHScrollA, prevLcCtx.baseVScrollA,
                    true, true, lcCtx_.baseCamXB, lcCtx_.baseCamYB,
                    lcSavedWram_.data(),
                    lcCtx_.baseCamXA, lcCtx_.baseCamYA, lcCtx_.baseHScrollA, lcCtx_.baseVScrollA);
                lcCtx_.planeABossVram = false;
            }

            lcCtx_.active = true;
            lcCtx_.hasTopHud = hasGameplayTopHud;
            return;
        }
    }

    // 3) Si VRAM esta a medio cargar con HUD superior activo, mantener el HUD anclado arriba y pintar
    //    negro limpio fuera de 4:3 (sin arrastrar instantaneas de la sala anterior).
    if (hasGameplayTopHud) {
        lcCtx_.active = true;
        lcCtx_.hasTopHud = true;
        return;
    }

    detectUniformBorderColor();
}

void Vdp::prepareFrameMapContext() {
    const SoleilMapContext prevCtx = mapCtx_;
    const ThorMapContext prevThorCtx = thorCtx_;
    const LightCrusaderMapContext prevLcCtx = lcCtx_;
    mapCtx_ = {};
    thorCtx_ = {};
    lcCtx_ = {};
    menuWallMode_ = MenuWallMode::None;
    fileSelectExpandFrame_ = false;
    menuWallScrollX_ = 0;
    menuWallScrollY_ = 0;
    borderRgb_ = {0, 0, 0};
    if (workRam_ == nullptr || (regs_[1] & 0x40U) == 0U) {
        return;
    }

    if (rom_ == nullptr || !rom_->isLoaded()) {
        detectUniformBorderColor();
        return;
    }
    if (rom_->header().gameId == GameId::StoryOfThor) {
        prepareThorFrameContext(prevThorCtx);
        return;
    }
    if (rom_->header().gameId == GameId::LightCrusader) {
        prepareLightCrusaderFrameContext(prevLcCtx);
        return;
    }
    if (!rom_->header().isSoleil) {
        detectUniformBorderColor();
        return;
    }

    if (!isH40()) {
        // Pantallas H32 (titulo, destello inicial, logo SEGA): si los bordes son de un color
        // uniforme (ej. destello blanco/gris o fondo negro), extender ese color a toda la pantalla.
        detectUniformBorderColor();
        return;
    }

    // Si la capa Window cubre toda la pantalla 320x224 (como en el menu de inventario/guardar,
    // donde Soleil fija R18 = 0x1F sin borrar el mapa anterior de Plane A VRAM/WRAM),
    // desactivar la extension de mapa y, si es el menu de pausa, rellenar con muro de ladrillos.
    const int winHPos = static_cast<int>(regs_[17] & 0x1FU) * 16;
    const bool winRight = (regs_[17] & 0x80U) != 0U;
    const int winVPos = static_cast<int>(regs_[18] & 0x1FU) * 8;
    const bool winDown = (regs_[18] & 0x80U) != 0U;
    const bool fullScreenWindow =
        (!winDown && winVPos >= 224) || (winDown && winVPos == 0) ||
        (!winRight && winHPos >= 320) || (winRight && winHPos == 0);
    if (fullScreenWindow) {
        const uint16_t windowBase = static_cast<uint16_t>((regs_[3] & 0x3CU) << 10);
        detectPauseMenuWall(windowBase, 64);
        if (menuWallMode_ == MenuWallMode::None) {
            detectUniformBorderColor();
        }
        return;
    }

    const int planeWTiles = ((regs_[16] & 0x03U) == 0x03U) ? 128 : (((regs_[16] & 0x03U) == 0x01U) ? 64 : 32);
    const int planeHTiles = (((regs_[16] >> 4) & 0x03U) == 0x03U) ? 128 : ((((regs_[16] >> 4) & 0x03U) == 0x01U) ? 64 : 32);
    if ((regs_[11] & 0x04U) != 0U) {
        // Arena del jefe Baron (Sala 0x78, A56C=7, R11=0x04):
        // Plane A inclina la isla de arena con VScroll por columna de 2 celdas dentro de 320x224,
        // mientras Plane B dibuja un oceano infinito continuo (MapB 0x61) con VScroll uniforme.
        // Extendemos Plane B a todo 16:9 / 8:7 / 1:1 eliminando franjas negras y parpadeo celeste.
        if (planeWTiles == 64 && planeHTiles == 32 &&
            readWramWord(0xA56CU) == 7U &&
            readWramWord(0xA524U) == 0U &&
            readWramWord(0xA4DCU) == 0U) {
            mapCtx_.active = true;
            mapCtx_.extendPlaneBOnly = true;
            mapCtx_.viewMinX = 0;
            mapCtx_.viewMaxX = 320;
            mapCtx_.viewMinY = 0;
            mapCtx_.viewMaxY = 224;
            return;
        }
        detectUniformBorderColor();
        return; // Solo en scroll vertical de pantalla completa
    }

    if (planeWTiles != 64 || planeHTiles != 32) {
        detectUniformBorderColor();
        return;
    }

    const uint16_t planeABase = static_cast<uint16_t>((regs_[2] & 0x38U) << 10);
    const uint16_t planeBBase = static_cast<uint16_t>((regs_[4] & 0x07U) << 13);
    const bool swapped = (readWramWord(0xA4DCU) != 0U);
    const uint16_t planeBase = swapped ? planeBBase : planeABase;

    const uint16_t hScrollBase = static_cast<uint16_t>((regs_[13] & 0x3FU) << 10);
    constexpr int kMidY = 112;
    uint16_t hScrollOff = 0;
    switch (regs_[11] & 0x03U) {
        case 0x00: hScrollOff = 0; break;
        case 0x01: hScrollOff = static_cast<uint16_t>((kMidY & 7) * 4); break;
        case 0x02: hScrollOff = static_cast<uint16_t>((kMidY & ~7) * 4); break;
        case 0x03: hScrollOff = static_cast<uint16_t>(kMidY * 4); break;
        default: break;
    }
    const int hScrollA = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff)) & 0x03FFU);
    const int hScrollB = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff + 2U)) & 0x03FFU);
    const int vScrollA = static_cast<int>(vsram_[0] & 0x03FFU);
    const int vScrollB = static_cast<int>(vsram_[1] & 0x03FFU);
    const int actualHScroll = swapped ? hScrollB : hScrollA;
    const int actualVScroll = swapped ? vScrollB : vScrollA;

    // 1) Mapa del mundo (32x32 metatiles = 512x512 px; Plane A=$FF2C04, Plane B=$FF6C08):
    //    Se comprueba ANTES que los mapas normales porque el mapa del mundo no sobreescribe
    //    $A508/$A50A/$A518/$A51C (al salir de Soleil siguen valiendo 2x2 y antes capturaban
    //    el mapa general como mapa normal, dejando isWorldMap=false y envolviendo Plane B VRAM).
    //    Exigir coincidencia en vivo de Plane B contra sampleSoleilWorldMapPlaneB() evita
    //    cualquier falso positivo en pueblos o interiores 2x2 normales.
    if (readWramWord(0xA524U) == 0U && hScrollA == hScrollB && vScrollA == vScrollB &&
        tryActivateSoleilMap(512, 512, 64, 0x3FFFU, false, true, planeABase,
                             hScrollA, vScrollA, prevCtx)) {
        if (verifySoleilWorldMapPlaneB(mapCtx_.baseCamX, mapCtx_.baseCamY,
                                       planeBBase, hScrollB, vScrollB)) {
            return;
        }
        mapCtx_ = {};
    }

    // 2) Mapas jugables principales (pueblos, valles, mazmorras, casas)
    //    Nota: no descartamos por $A4E0 temporalmente != 0 (usado en eventos breves) porque
    //    verifySoleilCandidate ya verifica 12 tiles en vivo contra VRAM.
    const int wChunks = static_cast<int>(readWramWord(0xA508U));
    const int hChunks = static_cast<int>(readWramWord(0xA50AU));
    const int rowStride = static_cast<int>(readWramWord(0xA518U));
    const int hMinus1 = static_cast<int>(readWramWord(0xA51CU));
    if (wChunks >= 1 && wChunks <= 16 &&
        hChunks >= 1 && hChunks <= 16 &&
        (wChunks * hChunks) <= 32 &&
        rowStride == (wChunks << 5) &&
        hMinus1 == ((hChunks << 4) - 1)) {
        if (tryActivateSoleilMap(wChunks << 8, hChunks << 8, rowStride, 0x03FFU,
                                 swapped, false, planeBase, actualHScroll, actualVScroll, prevCtx)) {
            return;
        }
    }

    // 3) Pantalla de elegir partida / introducir nombre (cuadricula granate 2x2 en Plane B)
    detectFileSelectWall(planeBBase, planeWTiles, planeHTiles, hScrollB, vScrollB);
    if (menuWallMode_ == MenuWallMode::None) {
        detectUniformBorderColor();
    }
}

void Vdp::writeVramWord(uint16_t addr, uint16_t value) {
    const uint16_t aligned = static_cast<uint16_t>(addr & 0xFFFEU);
    vram_[aligned] = static_cast<uint8_t>(value >> 8);
    vram_[static_cast<uint16_t>(aligned + 1U)] = static_cast<uint8_t>(value & 0xFFU);
}

void Vdp::writeCramColor(uint8_t index, uint16_t mdColor9Bit) {
    const uint8_t idx = index & 0x3FU;
    const uint16_t color = mdColor9Bit & 0x0EEEU;
    cram_[idx] = color;

    uint8_t r = 0, g = 0, b = 0;
    decodeMdColor(color, r, g, b);
    const uint8_t sr = static_cast<uint8_t>(r >> 1);
    const uint8_t sg = static_cast<uint8_t>(g >> 1);
    const uint8_t sb = static_cast<uint8_t>(b >> 1);
    const uint8_t hr = static_cast<uint8_t>(128U + sr);
    const uint8_t hg = static_cast<uint8_t>(128U + sg);
    const uint8_t hb = static_cast<uint8_t>(128U + sb);

    cramRgba_[0][idx] = static_cast<uint32_t>(sr) | (static_cast<uint32_t>(sg) << 8) |
                        (static_cast<uint32_t>(sb) << 16) | 0xFF000000U;
    cramRgba_[1][idx] = static_cast<uint32_t>(r) | (static_cast<uint32_t>(g) << 8) |
                        (static_cast<uint32_t>(b) << 16) | 0xFF000000U;
    cramRgba_[2][idx] = static_cast<uint32_t>(hr) | (static_cast<uint32_t>(hg) << 8) |
                        (static_cast<uint32_t>(hb) << 16) | 0xFF000000U;
}

void Vdp::advanceAddress() {
    addressReg_ = static_cast<uint16_t>(addressReg_ + regs_[15]);
}

void Vdp::clearFramebuffer(uint8_t* rgbaOut, int outW, int outH) const {
    if (rgbaOut != nullptr && outW > 0 && outH > 0) {
        const size_t total = static_cast<size_t>(outW) * static_cast<size_t>(outH);
        const uint32_t opaqueBlack = 0xFF000000U;
        for (size_t i = 0; i < total; ++i) {
            std::memcpy(rgbaOut + i * 4U, &opaqueBlack, 4U);
        }
    }
}

void Vdp::onFrameStart(uint8_t* rgbaOut, int outW, int outH) {
    (void)rgbaOut;
    (void)outW;
    (void)outH;
    hIntCounter_ = regs_[10];
}

void Vdp::onActiveScanlineEnd(int scanline) {
    if (scanline == 0) {
        hIntCounter_ = regs_[10];
    }
    --hIntCounter_;
    if (hIntCounter_ < 0) {
        hIntCounter_ = regs_[10];
        if ((regs_[0] & 0x10U) != 0U && cpu_ != nullptr) {
            cpu_->requestIrq(4);
        }
    }
}

void Vdp::onVBlankStart() {
    vblankActive_ = true;
    vIntFlag_ = true;
    hIntCounter_ = regs_[10];
    if ((regs_[1] & 0x20U) != 0U && cpu_ != nullptr) {
        cpu_->requestIrq(6);
    }
}

uint16_t Vdp::readData16() {
    controlLatch_ = false;
    uint16_t result = 0;

    switch (commandCode_ & 0x0FU) {
        case 0x00: // VRAM read
            result = readVramWord(addressReg_);
            break;
        case 0x08: // CRAM read
            result = cram_[(addressReg_ >> 1) & 0x3FU];
            break;
        case 0x04: { // VSRAM read
            const uint16_t idx = static_cast<uint16_t>((addressReg_ >> 1) & 0x3FU);
            result = (idx < vsram_.size()) ? vsram_[idx] : 0;
            break;
        }
        default:
            break;
    }

    advanceAddress();
    return result;
}

uint16_t Vdp::readControl16() {
    controlLatch_ = false;
    uint16_t status = 0x3600U; // Bits fijos + FIFO vacia (bit 9)
    if (palMode_) {
        status |= 0x0001U;
    }
    if (hblankActive_) {
        status |= 0x0004U;
    }
    if (vblankActive_) {
        status |= 0x0008U;
    }
    if (vIntFlag_) {
        status |= 0x0080U;
        vIntFlag_ = false;
    }
    return status;
}

uint16_t Vdp::readHvCounter16() const {
    int v = currentScanline_;
    if (palMode_) {
        if (v > 0x102) {
            v -= 56;
        }
    } else {
        if (v > 0xEA) {
            v -= 6;
        }
    }
    const uint8_t vByte = static_cast<uint8_t>(v & 0xFF);
    const uint8_t hByte = hblankActive_ ? 0xB8U : 0x30U;
    return static_cast<uint16_t>((static_cast<uint16_t>(vByte) << 8) | hByte);
}

void Vdp::writeData16(uint16_t value) {
    controlLatch_ = false;

    if (dmaFillPending_) {
        dmaFillPending_ = false;
        const uint8_t fillByte = static_cast<uint8_t>(value >> 8);
        uint32_t length = static_cast<uint32_t>(regs_[19]) | (static_cast<uint32_t>(regs_[20]) << 8);
        if (length == 0) {
            length = 0x10000U;
        }
        // Hardware real de Mega Drive: escribe la palabra inicial completa y luego rellena
        // 'length' bytes avanzando addressReg_ antes de cada byte (evita omitir el ultimo byte).
        if ((addressReg_ & 1U) != 0U) {
            writeVramWord(addressReg_, static_cast<uint16_t>((value << 8) | (value >> 8)));
        } else {
            writeVramWord(addressReg_, value);
        }
        for (uint32_t i = 0; i < length; ++i) {
            advanceAddress();
            vram_[static_cast<uint16_t>(addressReg_ ^ 1U)] = fillByte;
        }
        regs_[19] = 0;
        regs_[20] = 0;
        return;
    }

    switch (commandCode_ & 0x0FU) {
        case 0x01: // VRAM write
            if ((addressReg_ & 1U) != 0U) {
                const uint16_t swapped = static_cast<uint16_t>((value << 8) | (value >> 8));
                writeVramWord(addressReg_, swapped);
            } else {
                writeVramWord(addressReg_, value);
            }
            break;
        case 0x03: // CRAM write
            writeCramColor(static_cast<uint8_t>((addressReg_ >> 1) & 0x3FU), value);
            break;
        case 0x05: { // VSRAM write
            const uint16_t idx = static_cast<uint16_t>((addressReg_ >> 1) & 0x3FU);
            if (idx < vsram_.size()) {
                vsram_[idx] = value & 0x03FFU;
            }
            break;
        }
        default:
            break;
    }

    advanceAddress();
}

void Vdp::writeControl16(uint16_t value, MemoryBus& bus) {
    if (!controlLatch_) {
        // Escritura directa a registro VDP: bits 15..14 == 10
        if ((value & 0xC000U) == 0x8000U) {
            const uint8_t regIdx = static_cast<uint8_t>((value >> 8) & 0x1FU);
            const uint8_t regVal = static_cast<uint8_t>(value & 0xFFU);
            if (regIdx < regs_.size()) {
                const uint8_t prev = regs_[regIdx];
                regs_[regIdx] = regVal;

                // Si se activa V-Int mientras ya estaba pendiente, disparar IRQ 6
                if (regIdx == 1 && (prev & 0x20U) == 0U && (regVal & 0x20U) != 0U &&
                    vIntFlag_ && cpu_ != nullptr) {
                    cpu_->requestIrq(6);
                }
            }
            commandCode_ = 0;
            return;
        }
        firstControlWord_ = value;
        controlLatch_ = true;
        return;
    }

    controlLatch_ = false;
    dmaFillPending_ = false;
    const uint32_t cmd = (static_cast<uint32_t>(firstControlWord_) << 16) | value;
    commandCode_ = static_cast<uint8_t>(((cmd >> 30) & 0x03U) | ((cmd >> 2) & 0x3CU));
    addressReg_ = static_cast<uint16_t>(((cmd >> 16) & 0x3FFFU) | ((cmd & 0x03U) << 14));

    const bool dmaEnabled = (regs_[1] & 0x10U) != 0U;
    const bool dmaTriggered = (commandCode_ & 0x20U) != 0U;
    if (dmaEnabled && dmaTriggered) {
        executeDma(bus);
    }
}

void Vdp::executeDma(MemoryBus& bus) {
    const uint8_t dmaMode = static_cast<uint8_t>((regs_[23] >> 6) & 0x03U);
    if (dmaMode == 0x02U) {
        dmaFillPending_ = true;
        return;
    }

    uint32_t length = static_cast<uint32_t>(regs_[19]) | (static_cast<uint32_t>(regs_[20]) << 8);
    if (length == 0) {
        length = 0x10000U;
    }

    if (dmaMode == 0x03U) {
        // VRAM Copy
        uint16_t srcAddr = static_cast<uint16_t>(regs_[21]) |
                           static_cast<uint16_t>(static_cast<uint16_t>(regs_[22]) << 8);
        for (uint32_t i = 0; i < length; ++i) {
            vram_[static_cast<uint16_t>(addressReg_ ^ 1U)] = vram_[static_cast<uint16_t>(srcAddr ^ 1U)];
            ++srcAddr;
            advanceAddress();
        }
        regs_[21] = static_cast<uint8_t>(srcAddr & 0xFFU);
        regs_[22] = static_cast<uint8_t>((srcAddr >> 8) & 0xFFU);
    } else {
        // 68K -> VRAM / CRAM / VSRAM DMA
        uint32_t srcWordAddr =
            static_cast<uint32_t>(regs_[21]) |
            (static_cast<uint32_t>(regs_[22]) << 8) |
            (static_cast<uint32_t>(regs_[23] & 0x7FU) << 16);

        for (uint32_t i = 0; i < length; ++i) {
            const uint32_t byteAddr = (srcWordAddr << 1) & 0x00FFFFFFU;
            const uint16_t word = bus.read16(byteAddr);
            switch (commandCode_ & 0x0FU) {
                case 0x01:
                    if ((addressReg_ & 1U) != 0U) {
                        writeVramWord(addressReg_, static_cast<uint16_t>((word << 8) | (word >> 8)));
                    } else {
                        writeVramWord(addressReg_, word);
                    }
                    break;
                case 0x03:
                    writeCramColor(static_cast<uint8_t>((addressReg_ >> 1) & 0x3FU), word);
                    break;
                case 0x05: {
                    const uint16_t idx = static_cast<uint16_t>((addressReg_ >> 1) & 0x3FU);
                    if (idx < vsram_.size()) {
                        vsram_[idx] = word & 0x03FFU;
                    }
                    break;
                }
                default:
                    break;
            }
            srcWordAddr = (srcWordAddr & 0xFF0000U) | ((srcWordAddr + 1U) & 0x00FFFFU);
            advanceAddress();
        }
        regs_[21] = static_cast<uint8_t>(srcWordAddr & 0xFFU);
        regs_[22] = static_cast<uint8_t>((srcWordAddr >> 8) & 0xFFU);
    }

    regs_[19] = 0;
    regs_[20] = 0;
}

void Vdp::decodeMdColor(uint16_t mdColor, uint8_t& r, uint8_t& g, uint8_t& b) {
    static constexpr uint8_t kLut[8] = {0, 36, 73, 109, 146, 182, 219, 255};
    const uint8_t r3 = static_cast<uint8_t>((mdColor >> 1) & 0x07U);
    const uint8_t g3 = static_cast<uint8_t>((mdColor >> 5) & 0x07U);
    const uint8_t b3 = static_cast<uint8_t>((mdColor >> 9) & 0x07U);
    r = kLut[r3];
    g = kLut[g3];
    b = kLut[b3];
}

void Vdp::renderScanline(int mdY, uint8_t* rgbaOut, int outW, int outH) const {
    if (rgbaOut == nullptr || outW <= 0 || outH <= 0) {
        return;
    }

    const int offsetY = (outH - 224) / 2;
    const int dstY = mdY + offsetY;
    if (dstY < 0 || dstY >= outH) {
        return;
    }

    constexpr int kMaxOutW = 512;
    const int renderW = std::min(outW, kMaxOutW);

    const bool h40 = isH40();
    const int activeW = h40 ? 320 : 256;
    const int offsetX = (renderW - activeW) / 2;
    const bool inActiveY = (mdY >= 0 && mdY < 224);
    const bool isExtended = (renderW > activeW) || (outH > 224);
    const bool useSoleilExt = isExtended && mapCtx_.active;
    const bool useThorExt = isExtended && thorCtx_.active;
    const bool useLcExt = isExtended && lcCtx_.active;
    const bool maskMenusTo43 = isExtended && !mapCtx_.active && !thorCtx_.active && !lcCtx_.active;

    uint8_t* rowOut = rgbaOut + static_cast<size_t>(dstY) * static_cast<size_t>(outW) * 4U;

    // En menus, inventario, guardar, logos o pantallas estaticas (!mapCtx_.active):
    // nunca dibujar basura de VRAM fuera del area 4:3; usar muro de tiles en pausa/selector
    // de partida o el color de fondo uniforme (ej. destello de titulo o negro limpio).
    if (maskMenusTo43 && !inActiveY) {
        if (menuWallMode_ != MenuWallMode::None) {
            for (int dstX = 0; dstX < renderW; ++dstX) {
                uint8_t r = 0, g = 0, b = 0;
                renderMenuWallPixel(dstX - offsetX, mdY, r, g, b);
                rowOut[dstX * 4 + 0] = r;
                rowOut[dstX * 4 + 1] = g;
                rowOut[dstX * 4 + 2] = b;
                rowOut[dstX * 4 + 3] = 255;
            }
        } else {
            // Aplicar la disolucion suave de 16 px SOLO en la intro narrativa del espiritu
            // ($FF10AE == 0x0010), dejando bordes negros limpios en titulo (0x0004) y diario (0x0008).
            const bool thorSoftEdge = (rom_ != nullptr && rom_->isLoaded() &&
                                       rom_->header().gameId == GameId::StoryOfThor &&
                                       (regs_[1] & 0x40U) != 0U &&
                                       workRam_ != nullptr &&
                                       readWramWord(0x10AEU) == 0x0010U);
            const int edgeDist = (mdY < 0) ? (-mdY) : (mdY - 223);
            if (thorSoftEdge && edgeDist >= 1 && edgeDist <= 16) {
                const int edgeY = (mdY < 0) ? 0 : 223;
                const int w = (16 - edgeDist) * (16 - edgeDist); // 225..0 (suave disolucion cuadratica)
                const int br = static_cast<int>(borderRgb_[0]);
                const int bg = static_cast<int>(borderRgb_[1]);
                const int bb = static_cast<int>(borderRgb_[2]);
                for (int dstX = 0; dstX < renderW; ++dstX) {
                    const int mdX = dstX - offsetX;
                    if (mdX >= 0 && mdX < activeW) {
                        uint8_t er = 0, eg = 0, eb = 0;
                        sampleActiveLayerRgb(mdX, edgeY, er, eg, eb);
                        rowOut[dstX * 4 + 0] = static_cast<uint8_t>(br + ((static_cast<int>(er) - br) * w) / 256);
                        rowOut[dstX * 4 + 1] = static_cast<uint8_t>(bg + ((static_cast<int>(eg) - bg) * w) / 256);
                        rowOut[dstX * 4 + 2] = static_cast<uint8_t>(bb + ((static_cast<int>(eb) - bb) * w) / 256);
                        rowOut[dstX * 4 + 3] = 255;
                    } else {
                        rowOut[dstX * 4 + 0] = borderRgb_[0];
                        rowOut[dstX * 4 + 1] = borderRgb_[1];
                        rowOut[dstX * 4 + 2] = borderRgb_[2];
                        rowOut[dstX * 4 + 3] = 255;
                    }
                }
            } else {
                const uint32_t borderRgba = static_cast<uint32_t>(borderRgb_[0]) |
                                            (static_cast<uint32_t>(borderRgb_[1]) << 8) |
                                            (static_cast<uint32_t>(borderRgb_[2]) << 16) |
                                            0xFF000000U;
                for (int dstX = 0; dstX < renderW; ++dstX) {
                    std::memcpy(rowOut + dstX * 4, &borderRgba, 4U);
                }
            }
        }
        return;
    }

    const uint8_t bgColorIdx = regs_[7] & 0x3FU;

    // Si el display esta apagado (R1 bit 6 = 0), pintar el color de fondo uniforme.
    // En The Story of Thor durante partida ($FF10AE == 0x08/0x0C), el fin de fundido ($00230C)
    // restaura la paleta a brillo completo en $FF134E..$FF13CA justo antes de apagar el display
    // y cambiar R7 ($00D886): pintar negro puro evita el destello de color en transiciones de zona.
    if ((regs_[1] & 0x40U) == 0U) {
        uint32_t bgRgba = cramRgba_[1][bgColorIdx];
        if (rom_ != nullptr && rom_->isLoaded() && workRam_ != nullptr) {
            if (rom_->header().gameId == GameId::StoryOfThor) {
                const uint16_t mainState = readWramWord(0x10AEU);
                if (mainState == 0x0008U || mainState == 0x000CU) {
                    bgRgba = 0xFF000000U;
                }
            } else if (rom_->header().gameId == GameId::LightCrusader) {
                const uint16_t mainMode = readWramWord(0xEA04U);
                if (mainMode == 0x001CU || mainMode == 0x0020U) {
                    bgRgba = 0xFF000000U;
                }
            }
        }
        for (int dstX = 0; dstX < renderW; ++dstX) {
            std::memcpy(rowOut + dstX * 4, &bgRgba, 4U);
        }
        return;
    }

    // Buffers de linea para prioridades exactas del VDP a lo largo de todo renderW:
    // prio: 0=backdrop, 1=B_low, 2=A_low, 3=Spr_low, 4=B_high, 5=A_high, 6=Spr_high
    uint8_t colBuf[kMaxOutW];
    uint8_t prioBuf[kMaxOutW];
    uint8_t shBuf[kMaxOutW]; // 0 = sombra, 1 = normal, 2 = brillo (para Shadow/Highlight)
    bool sprOpaque[kMaxOutW];
    bool sprIsHud[kMaxOutW];

    const bool shEnabled = (regs_[12] & 0x08U) != 0U;
    for (int dstX = 0; dstX < renderW; ++dstX) {
        colBuf[dstX] = bgColorIdx;
        prioBuf[dstX] = 0;
        shBuf[dstX] = shEnabled ? 0 : 1;
        sprOpaque[dstX] = false;
        sprIsHud[dstX] = false;
    }

    // Dimensiones de los planos (R16)
    const int planeWTiles = ((regs_[16] & 0x03U) == 0x03U) ? 128 : (((regs_[16] & 0x03U) == 0x01U) ? 64 : 32);
    const int planeHTiles = (((regs_[16] >> 4) & 0x03U) == 0x03U) ? 128 : ((((regs_[16] >> 4) & 0x03U) == 0x01U) ? 64 : 32);
    const int planeWPx = planeWTiles * 8;
    const int planeHPx = planeHTiles * 8;
    const uint32_t planeWMask = static_cast<uint32_t>(planeWPx - 1);
    const uint32_t planeHMask = static_cast<uint32_t>(planeHPx - 1);

    // Solo expandir horizontalmente fuera de [0, activeW) cuando hay mapa activo de Soleil, Thor o Light Crusader
    // (evita basura o clonados en menus de pausa/inventario/guardar, pantalla de titulo y logos).
    const bool extendH = (useSoleilExt || useThorExt || useLcExt) && (planeWPx > activeW);

    const uint16_t planeABase = static_cast<uint16_t>((regs_[2] & 0x38U) << 10);
    const uint16_t planeBBase = static_cast<uint16_t>((regs_[4] & 0x07U) << 13);
    const uint16_t windowBase = h40 ? static_cast<uint16_t>((regs_[3] & 0x3CU) << 10)
                                    : static_cast<uint16_t>((regs_[3] & 0x3EU) << 10);
    const int windowWTiles = h40 ? 64 : 32;

    // HScroll para esta scanline (R11 bits 1..0). En Soleil Playa/Tormenta con viento (0x1C / 0x57),
    // envolver mdY modulo 224 para que las franjas superior e inferior de 1:1 y 8:7 animen el viento
    // igual que la zona central en lugar de quedar fijadas en la linea 0 / 223.
    const uint16_t hScrollBase = static_cast<uint16_t>((regs_[13] & 0x3FU) << 10);
    const bool wrapSoleilWindHScroll =
        useSoleilExt && (mapCtx_.widenWindOverlayMode != 0U) && ((regs_[11] & 0x03U) == 0x03U);
    const int hScrollY = wrapSoleilWindHScroll
                             ? (((mdY % 224) + 224) % 224)
                             : std::clamp(mdY, 0, 223);
    uint16_t hScrollOff = 0;
    switch (regs_[11] & 0x03U) {
        case 0x00: hScrollOff = 0; break;
        case 0x01: hScrollOff = static_cast<uint16_t>((hScrollY & 7) * 4); break;
        case 0x02: hScrollOff = static_cast<uint16_t>((hScrollY & ~7) * 4); break;
        case 0x03: hScrollOff = static_cast<uint16_t>(hScrollY * 4); break;
        default: break;
    }
    const int hScrollA = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff)) & 0x03FFU);
    const int hScrollB = static_cast<int>(readVramWord(static_cast<uint16_t>(hScrollBase + hScrollOff + 2U)) & 0x03FFU);
    const bool vScrollPer2Cell = (regs_[11] & 0x04U) != 0U;
    const int maxColPair = (activeW >> 4) - 1;

    // Configuracion de la capa Window (R17 / R18), restringida al area activa 4:3
    // En Light Crusader extendido (8:7 / 1:1), anclamos el HUD superior de 32 px arriba del todo (dstY = 0..31).
    const int winHPos = static_cast<int>(regs_[17] & 0x1FU) * 16;
    const bool winRight = (regs_[17] & 0x80U) != 0U;
    const int winVPos = static_cast<int>(regs_[18] & 0x1FU) * 8;
    const bool winDown = (regs_[18] & 0x80U) != 0U;
    const bool lcTopHudLine = useLcExt && lcCtx_.hasTopHud && (dstY >= 0 && dstY < 32);
    const bool inWinV = (useLcExt && lcCtx_.hasTopHud)
                            ? lcTopHudLine
                            : (inActiveY && (winDown ? (mdY >= winVPos) : (mdY < winVPos)));

    // Origenes de mapa WRAM por scanline para Light Crusader ($FFFF0E00 Plane B / $FFFF0F00 Plane A)
    // Leer siempre desde lcSavedWram_ (instantanea tomada en linea 0) evita parpadeos/vueltas a 4:3
    // cuando el 68000 empieza a descomprimir la sala siguiente en WRAM durante el cambio de sala.
    const uint8_t* const lcWram = lcHasSavedWram_ ? lcSavedWram_.data() : workRam_;
    int lcOriginXA = 0;
    int lcBaseYA = 0;
    int lcWorldYA = 0;
    int lcOriginXB = 0;
    int lcBaseYB = 0;
    int lcWorldYB = 0;
    if (useLcExt) {
        if (lcCtx_.planeAActive) {
            const int actualHA = (-hScrollA) & 511;
            const int actualVA = static_cast<int>(vsram_[0] & 0x03FFU) & 255;
            int dH = (actualHA - lcCtx_.baseHScrollA) & 511;
            if (dH >= 256) dH -= 512;
            int dV = (actualVA - lcCtx_.baseVScrollA) & 255;
            if (dV >= 128) dV -= 256;
            lcOriginXA = lcCtx_.baseCamXA + dH;
            lcBaseYA = lcCtx_.baseCamYA + dV;
            lcWorldYA = lcBaseYA + mdY;
        }
        if (lcCtx_.planeBActive) {
            const int actualHB = (-hScrollB) & 511;
            const int actualVB = static_cast<int>(vsram_[1] & 0x03FFU) & 255;
            int dH = (actualHB - lcCtx_.baseHScrollB) & 511;
            if (dH >= 256) dH -= 512;
            int dV = (actualVB - lcCtx_.baseVScrollB) & 255;
            if (dV >= 128) dV -= 256;
            lcOriginXB = lcCtx_.baseCamXB + dH;
            lcBaseYB = lcCtx_.baseCamYB + dV;
            lcWorldYB = lcBaseYB + mdY;
        }
        if (mdY >= 224 && mdY < 288 && !lcCtx_.bottomMaskComputed &&
            (lcCtx_.planeBActive || lcCtx_.planeAActive)) {
            computeLightCrusaderBottomMask(lcOriginXA, lcBaseYA, lcOriginXB, lcBaseYB, lcWram);
        }
    }

    // Extension directa desde el mapa completo de Soleil en WRAM ($FF2C04 + $FF0000)
    // para las zonas fuera del area 320x224 original y costuras de streaming de VRAM.
    const bool useWramMapExt = useSoleilExt && !mapCtx_.extendPlaneBOnly;
    const bool fixTopScrollSeam = useWramMapExt && (outH > 224) && (mdY >= 0 && mdY < 8);
    const bool checkTopScrollSeam = useWramMapExt && (outH > 224) && (mdY >= 8 && mdY < 16);
    const bool checkHorizScrollSeam = useWramMapExt && (renderW > activeW);
    int soleilOriginX = 0;
    int soleilWorldY = 0;
    if (useWramMapExt) {
        const int activeHScroll = mapCtx_.targetPlaneB ? hScrollB : hScrollA;
        const int activeVScroll = mapCtx_.targetPlaneB
                                      ? static_cast<int>(vsram_[1] & 0x03FFU)
                                      : static_cast<int>(vsram_[0] & 0x03FFU);
        const int actualH = (-activeHScroll) & 511;
        const int actualV = activeVScroll & 255;
        int deltaH = (actualH - mapCtx_.baseHScroll) & 511;
        if (deltaH >= 256) {
            deltaH -= 512;
        }
        int deltaV = (actualV - mapCtx_.baseVScroll) & 255;
        if (deltaV >= 128) {
            deltaV -= 256;
        }
        soleilOriginX = mapCtx_.baseCamX + deltaH;
        soleilWorldY = mapCtx_.baseCamY + deltaV + mdY;
    }

    auto isOutsideSoleilMap = [&](int mdX) -> bool {
        if (!useWramMapExt) {
            return false;
        }
        const int wx = soleilOriginX + mdX;
        return (wx < mapCtx_.viewMinX || wx >= mapCtx_.viewMaxX ||
                soleilWorldY < mapCtx_.viewMinY || soleilWorldY >= mapCtx_.viewMaxY);
    };

    // Origenes de mapa WRAM por scanline para The Story of Thor (completamente independiente de Soleil).
    // Leer siempre de thorSavedWram_ (instantanea tomada en la linea 0) evita desgarros/parpadeos si el
    // 68000 dispara un cambio de zona a mitad de fotograma y sobrescribe $FF3FA8+ ($00D660).
    const uint8_t* const thorWram = thorSavedWram_.data();
    int thorOriginXA = 0;
    int thorWorldYA = 0;
    int thorOriginXB = 0;
    int thorWorldYB = 0;
    if (thorCtx_.active) {
        if (thorCtx_.planeA.active) {
            const int actualHA = (-hScrollA) & 511;
            const int actualVA = static_cast<int>(vsram_[0] & 0x03FFU) & 255;
            int dH = (actualHA - thorCtx_.planeA.baseHScroll) & 511;
            if (dH >= 256) dH -= 512;
            int dV = (actualVA - thorCtx_.planeA.baseVScroll) & 255;
            if (dV >= 128) dV -= 256;
            thorOriginXA = thorCtx_.planeA.baseCamX + dH;
            thorWorldYA = thorCtx_.planeA.baseCamY + dV + mdY;
        }
        if (thorCtx_.planeB.active) {
            const int actualHB = (-hScrollB) & 511;
            const int actualVB = static_cast<int>(vsram_[1] & 0x03FFU) & 255;
            int dH = (actualHB - thorCtx_.planeB.baseHScroll) & 511;
            if (dH >= 256) dH -= 512;
            int dV = (actualVB - thorCtx_.planeB.baseVScroll) & 255;
            if (dV >= 128) dV -= 256;
            thorOriginXB = thorCtx_.planeB.baseCamX + dH;
            thorWorldYB = thorCtx_.planeB.baseCamY + dV + mdY;
        }
    }

    constexpr int kThorFadeOut = 28;
    constexpr int kThorFadeIn = 4;
    constexpr int kThorFadeSpan = kThorFadeOut + kThorFadeIn; // 32 px

    const int thorPriOriginX = thorCtx_.primaryIsPlaneB ? thorOriginXB : thorOriginXA;
    const int thorPriWorldY = thorCtx_.primaryIsPlaneB ? thorWorldYB : thorWorldYA;
    const int thorPriBaseCamY = thorPriWorldY - mdY;

    const bool thorFadeLeft = useThorExt && !thorCtx_.openLeftPlaneB && !thorCtx_.solidLeft &&
                              !thorCtx_.extend0C06Sides &&
                              ((thorPriOriginX - offsetX) < thorCtx_.viewMinX);
    const bool thorFadeRight = useThorExt && !thorCtx_.openRightPlaneB && !thorCtx_.extendRightBay16 &&
                               !thorCtx_.solidRight && !thorCtx_.extend0C06Sides &&
                               ((thorPriOriginX + (renderW - 1 - offsetX)) >= thorCtx_.viewMaxX);
    const bool thorFadeTop = useThorExt && !thorCtx_.solidTop && !(thorCtx_.openTopPlaneB && outH > 224) &&
                             ((thorPriBaseCamY - offsetY) < thorCtx_.viewMinY);
    const bool thorFadeBottom = useThorExt && !thorCtx_.solidBottom && !thorCtx_.clampBottomNoFade &&
                                ((thorPriBaseCamY + (outH - 1 - offsetY)) >= thorCtx_.viewMaxY);

    // En bordes verticales OOB (8:7 / 1:1), fijar la fila limite exacta (bT arriba, bB-1 abajo)
    // en lugar de reflejar verticalmente, evitando reflejos invertidos de jefes (0C-15, 0B-0F)
    // o suelos/acantilados al disolver suavemente hacia el borde.
    int thorSampleMdY = mdY;
    bool thorLineHardOobY = false;
    bool thorLineOobY = false;
    if (useThorExt) {
        if (thorPriWorldY < thorCtx_.viewMinY) {
            thorLineOobY = true;
            const int distY = thorCtx_.viewMinY - thorPriWorldY;
            if (thorCtx_.openTopPlaneB && outH > 224) {
                thorSampleMdY = thorCtx_.viewMinY - thorPriBaseCamY;
            } else if (thorCtx_.solidTop || distY > kThorFadeOut) {
                thorLineHardOobY = true;
            } else {
                thorSampleMdY = thorCtx_.viewMinY - thorPriBaseCamY;
            }
        } else if (thorPriWorldY >= thorCtx_.viewMaxY) {
            thorLineOobY = true;
            const int distY = thorPriWorldY - thorCtx_.viewMaxY + 1;
            if (thorCtx_.solidBottom || (!thorCtx_.clampBottomNoFade && distY > kThorFadeOut)) {
                thorLineHardOobY = true;
            } else if (thorCtx_.clampBottomNoFade) {
                const int relY = (thorPriWorldY - thorCtx_.viewMaxY) & 7;
                thorSampleMdY = (thorCtx_.viewMaxY - 8 + relY) - thorPriBaseCamY;
            } else {
                thorSampleMdY = thorCtx_.viewMaxY - 1 - thorPriBaseCamY;
            }
        }
    }
    const int thorSampleWorldYA = thorWorldYA + (thorSampleMdY - mdY);
    int thorSampleWorldYB = thorWorldYB + (thorSampleMdY - mdY);
    if (useThorExt && outH > 224) {
        if (thorCtx_.stretchTopPlaneB0012 && offsetY > 0) {
            constexpr int kAnchorY = 104;
            if (thorSampleWorldYB < kAnchorY) {
                thorSampleWorldYB = std::max(0, ((thorSampleWorldYB + offsetY) * kAnchorY) / (kAnchorY + offsetY));
            }
        } else if (thorCtx_.clampTopPlaneB && thorSampleWorldYB < 0) {
            thorSampleWorldYB = thorCtx_.clampTopPlaneBTile ? (thorSampleWorldYB & 7) : 0;
        }
    }

    auto evalThorCol = [&](int mdX, bool isPlaneB, int& outSampleMdX) -> bool {
        if (thorLineHardOobY) {
            return false;
        }
        const int priWx = thorPriOriginX + mdX;
        if (priWx < thorCtx_.viewMinX) {
            if (thorCtx_.solidLeft) {
                return false;
            }
            if (thorCtx_.extend0C06Sides && !thorLineOobY) {
                const int bL = thorCtx_.viewMinX - thorPriOriginX;
                const int rel = (mdX - bL) & 15;
                outSampleMdX = bL + rel;
                return true;
            }
            if (thorCtx_.openLeftPlaneB && !thorLineOobY) {
                if (!isPlaneB) {
                    return false;
                }
                outSampleMdX = mdX;
                return true;
            }
            const int distX = thorCtx_.viewMinX - priWx;
            if (distX > kThorFadeOut) {
                return false;
            }
            const int bL = thorCtx_.viewMinX - thorPriOriginX;
            outSampleMdX = std::clamp(2 * bL - 1 - mdX,
                                      thorCtx_.viewMinX - thorPriOriginX,
                                      thorCtx_.viewMaxX - 1 - thorPriOriginX);
            return true;
        }
        if (priWx >= thorCtx_.viewMaxX) {
            if (thorCtx_.solidRight) {
                return false;
            }
            if (thorCtx_.extend0C06Sides && !thorLineOobY) {
                const int bR = thorCtx_.viewMaxX - thorPriOriginX;
                const int rel = (mdX - bR) & 15;
                outSampleMdX = bR - 16 + rel;
                return true;
            }
            if (thorCtx_.extendRightBay16 && !thorLineOobY) {
                outSampleMdX = mdX;
                return true;
            }
            if (thorCtx_.openRightPlaneB && !thorLineOobY) {
                if (!isPlaneB) {
                    return false;
                }
                outSampleMdX = mdX;
                return true;
            }
            const int distX = priWx - thorCtx_.viewMaxX + 1;
            if (distX > kThorFadeOut) {
                return false;
            }
            const int bR = thorCtx_.viewMaxX - thorPriOriginX;
            outSampleMdX = std::clamp(2 * bR - 1 - mdX,
                                      thorCtx_.viewMinX - thorPriOriginX,
                                      thorCtx_.viewMaxX - 1 - thorPriOriginX);
            return true;
        }
        outSampleMdX = mdX;
        return true;
    };

    // En zonas extendidas fuera de los limites reales de la sala activa ([viewMinX, viewMaxX) x
    // [viewMinY, viewMaxY)), rellenar con el color solido de borde o continuar tiles organicamente.
    const bool oobHasTiles = useWramMapExt &&
                             (mapCtx_.oobMode != SoleilOobMode::Black) &&
                             (mapCtx_.oobMode != SoleilOobMode::SolidColor);
    const bool oobIsFinalBoss = useWramMapExt && (mapCtx_.oobMode == SoleilOobMode::FinalBossCosmic);
    if (useWramMapExt && mapCtx_.oobMode == SoleilOobMode::SolidColor && !mapCtx_.oobUseSolidRgba) {
        for (int dstX = 0; dstX < renderW; ++dstX) {
            const int mdX = dstX - offsetX;
            const bool inActiveArea = (mdX >= 0 && mdX < activeW) && inActiveY;
            if (!inActiveArea && isOutsideSoleilMap(mdX)) {
                colBuf[dstX] = mapCtx_.oobColorIdx;
                prioBuf[dstX] = 0;
                shBuf[dstX] = (shEnabled && !mapCtx_.oobHighPrio) ? 0 : 1;
            }
        }
    }

    auto patchStreamedSeamIfNeeded = [&](int mdX, uint16_t& entry, int& fineX, int& fineY) {
        const int wx = soleilOriginX + mdX;
        if (wx < 0 || wx >= mapCtx_.mapWidthPx ||
            soleilWorldY < 0 || soleilWorldY >= mapCtx_.mapHeightPx) {
            return;
        }
        bool seamHit = false;
        if (checkTopScrollSeam) {
            if (soleilWorldY + 256 < mapCtx_.mapHeightPx &&
                entry == sampleSoleilMapTile(wx, soleilWorldY + 256, mapCtx_.mapWidthPx,
                                             mapCtx_.mapHeightPx, mapCtx_.rowStrideBytes,
                                             mapCtx_.metatileMask)) {
                seamHit = true;
            } else if (soleilWorldY - 256 >= 0 &&
                       entry == sampleSoleilMapTile(wx, soleilWorldY - 256, mapCtx_.mapWidthPx,
                                                    mapCtx_.mapHeightPx, mapCtx_.rowStrideBytes,
                                                    mapCtx_.metatileMask)) {
                seamHit = true;
            }
        }
        if (!seamHit && checkHorizScrollSeam && (mdX < 16 || mdX >= activeW - 16)) {
            if (wx + 512 < mapCtx_.mapWidthPx &&
                entry == sampleSoleilMapTile(wx + 512, soleilWorldY, mapCtx_.mapWidthPx,
                                             mapCtx_.mapHeightPx, mapCtx_.rowStrideBytes,
                                             mapCtx_.metatileMask)) {
                seamHit = true;
            } else if (wx - 512 >= 0 &&
                       entry == sampleSoleilMapTile(wx - 512, soleilWorldY, mapCtx_.mapWidthPx,
                                                    mapCtx_.mapHeightPx, mapCtx_.rowStrideBytes,
                                                    mapCtx_.metatileMask)) {
                seamHit = true;
            }
        }
        if (seamHit) {
            entry = sampleSoleilMapTile(wx, soleilWorldY, mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                                        mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
            fineX = wx & 7;
            fineY = soleilWorldY & 7;
        }
    };

    // 1) Plane B (omitido cuando Soleil desactiva Plane B con $FFA524=1 o Thor con ($FF1765 & 1)==0)
    if (!(mapCtx_.active && mapCtx_.planeBDisabled) &&
        !(thorCtx_.active && thorCtx_.planeBDisabled)) {
        uint32_t cachedKeyB = 0xFFFFFFFFU;
        uint16_t cachedEntryB = 0;
        const int fixedVScrollB = static_cast<int>(vsram_[1] & 0x03FFU);

        for (int dstX = 0; dstX < renderW; ++dstX) {
            const int mdX = dstX - offsetX;
            const bool inActiveX = (mdX >= 0 && mdX < activeW);
            if (!extendH && !inActiveX) {
                continue;
            }

            const bool inActiveArea = inActiveX && inActiveY;
            if (useLcExt && !inActiveArea && !lcCtx_.planeBActive) {
                continue;
            }
            if (useLcExt && lcCtx_.bottomMaskComputed && mdY >= 224 && mdY < 288 && mdX >= 0 && mdX < 320 &&
                !lcCtx_.bottomReachable[((mdY - 224) >> 3) * 40 + (mdX >> 3)]) {
                continue;
            }
            const bool lcInTopHudB = lcTopHudLine && inActiveX;
            const bool thorOobX = useThorExt &&
                                  ((thorPriOriginX + mdX) < thorCtx_.viewMinX ||
                                   (thorPriOriginX + mdX) >= thorCtx_.viewMaxX);
            int thorSampleMdX = mdX;
            if (useThorExt && (!inActiveArea || thorOobX)) {
                if ((!thorCtx_.planeB.active && !thorCtx_.planeBStaticWrap) ||
                    !evalThorCol(mdX, true, thorSampleMdX)) {
                    continue;
                }
            }
            const bool oobPixel = !inActiveArea && isOutsideSoleilMap(mdX);
            const bool oobAllowSkyB = oobPixel && mapCtx_.clampPlaneBVertical;
            if (oobPixel && !oobIsFinalBoss && !oobAllowSkyB && !(oobHasTiles && mapCtx_.targetPlaneB)) {
                continue;
            }

            uint16_t entry = 0;
            int fineX = 0;
            int fineY = 0;

            if (useThorExt && thorCtx_.planeB.active &&
                (!inActiveArea || thorOobX || mdX < 8 || mdX >= activeW - 8 || mdY < 8 || mdY >= 216 ||
                 (thorCtx_.stretchTopPlaneB0012 && outH > 224 && mdY < 104))) {
                int wx = thorOriginXB + thorSampleMdX;
                if (thorCtx_.extendRightBay16 && wx >= thorCtx_.viewMaxX) {
                    wx = thorCtx_.viewMaxX - 128 + ((wx - thorCtx_.viewMaxX) & 127);
                }
                const uint32_t key = 0x60000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyB) {
                    cachedKeyB = key;
                    cachedEntryB = sampleThorPlaneTile(thorCtx_.planeB, wx, thorSampleWorldYB, thorWram);
                }
                entry = cachedEntryB;
                fineX = wx & 7;
                fineY = thorSampleWorldYB & 7;
            } else if (useLcExt && lcCtx_.planeBActive && !lcInTopHudB &&
                       (!inActiveArea || mdY < 32 || mdX < 8 || mdX >= activeW - 8 || mdY >= 216)) {
                const int wx = lcOriginXB + mdX;
                const uint32_t key = 0x70000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyB) {
                    cachedKeyB = key;
                    cachedEntryB = sampleLightCrusaderTile(0x0E00U, wx, lcWorldYB, lcWram);
                }
                entry = cachedEntryB;
                fineX = wx & 7;
                fineY = lcWorldYB & 7;
            } else if (oobIsFinalBoss && oobPixel) {
                // Sala 0x7F (Jefe Final): Plane B (ladrillos cosmicos) se extiende a la derecha
                // y se espeja simetricamente a la izquierda para llenar 16:9 sin franjas negras.
                const bool mirrorLeft = (mdX < 0);
                const int srcMdX = mirrorLeft ? (319 - mdX) : mdX;
                const int worldX = static_cast<int>(static_cast<uint32_t>(srcMdX - hScrollB) & planeWMask);
                const int worldY = static_cast<int>(static_cast<uint32_t>(mdY + fixedVScrollB) & planeHMask);
                const uint16_t entryAddr = static_cast<uint16_t>(
                    planeBBase + ((worldY >> 3) * planeWTiles + (worldX >> 3)) * 2);
                entry = readVramWord(entryAddr);
                fineX = mirrorLeft ? (7 - (worldX & 7)) : (worldX & 7);
                fineY = worldY & 7;
            } else if (oobHasTiles && mapCtx_.targetPlaneB && oobPixel) {
                const int wx = soleilOriginX + mdX;
                const uint32_t key = 0x50000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyB) {
                    cachedKeyB = key;
                    cachedEntryB = sampleSoleilOobTile(wx, soleilWorldY);
                }
                entry = cachedEntryB;
                fineX = wx & 7;
                fineY = soleilWorldY & 7;
            } else if (useSoleilExt && mapCtx_.isWorldMap && !mapCtx_.targetPlaneB) {
                // Mapa general Plane B (caminos/rutas amarillas): leer directo desde WRAM $FF6C08 + ROM
                // en toda la scanline para eliminar las franjas amarillas ($FF7408=0x0000),
                // los caminos clonados por envoltorio de 256px en VRAM y cualquier costura de scroll.
                const int wx = soleilOriginX + mdX;
                const uint32_t key = 0x10000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyB) {
                    cachedKeyB = key;
                    cachedEntryB = sampleSoleilWorldMapPlaneB(wx, soleilWorldY);
                }
                entry = cachedEntryB;
                fineX = wx & 7;
                fineY = soleilWorldY & 7;
            } else if (useSoleilExt && mapCtx_.targetPlaneB && (!inActiveArea || fixTopScrollSeam)) {
                const int wx = soleilOriginX + mdX;
                const uint32_t key = 0x20000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyB) {
                    cachedKeyB = key;
                    cachedEntryB = sampleSoleilMapTile(
                        wx, soleilWorldY, mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                        mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
                }
                entry = cachedEntryB;
                fineX = wx & 7;
                fineY = soleilWorldY & 7;
            } else if (fileSelectExpandFrame_ && inActiveArea) {
                const uint32_t key = 0x30000000U | static_cast<uint32_t>(mdX >> 3);
                if (key != cachedKeyB) {
                    int srcTx = 0;
                    int srcTy = 0;
                    remapFileSelectPlaneBTile(mdX >> 3, mdY >> 3, srcTx, srcTy);
                    const uint16_t entryAddr = static_cast<uint16_t>(
                        planeBBase + (srcTy * planeWTiles + srcTx) * 2);
                    cachedKeyB = key;
                    cachedEntryB = readVramWord(entryAddr);
                }
                entry = cachedEntryB;
                fineX = mdX & 7;
                fineY = mdY & 7;
            } else {
                const int vramMdX = useThorExt ? thorSampleMdX : mdX;
                const int vramMdY = useThorExt ? thorSampleMdY : mdY;
                const int vScrollB = (vScrollPer2Cell && !mapCtx_.extendPlaneBOnly)
                                         ? static_cast<int>(vsram_[(std::clamp(vramMdX >> 4, 0, maxColPair) * 2 + 1) % 40] & 0x03FFU)
                                         : fixedVScrollB;
                const int worldX = static_cast<int>(static_cast<uint32_t>(vramMdX - hScrollB) & planeWMask);
                int worldY = static_cast<int>(static_cast<uint32_t>(vramMdY + vScrollB) & planeHMask);
                if (useThorExt && outH > 224 && (thorCtx_.stretchTopPlaneB0012 || thorCtx_.clampTopPlaneB)) {
                    const int wrappedVScrollB = vScrollB & static_cast<int>(planeHMask);
                    const int signedVScrollB =
                        (wrappedVScrollB >= (planeHPx - 64)) ? (wrappedVScrollB - planeHPx) : wrappedVScrollB;
                    const int rawY = vramMdY + signedVScrollB;
                    if (thorCtx_.stretchTopPlaneB0012 && offsetY > 0) {
                        constexpr int kAnchorY = 104;
                        if (rawY < kAnchorY) {
                            worldY = std::max(0, ((rawY + offsetY) * kAnchorY) / (kAnchorY + offsetY));
                        }
                    } else if (thorCtx_.clampTopPlaneB && vramMdY < 0 && rawY < 0) {
                        worldY = thorCtx_.clampTopPlaneBTile ? (vramMdY & 7) : 0;
                    }
                }
                if (mapCtx_.clampPlaneBVertical) {
                    const int wrappedVScrollB = vScrollB & static_cast<int>(planeHMask);
                    const int relVScrollB = (wrappedVScrollB + mapCtx_.planeBSkyShiftY) & static_cast<int>(planeHMask);
                    // Interpretar desplazamientos cercanos al limite inferior (p. ej. 192..255) como
                    // scroll negativo (-64..-1), evitando cortes/envolturas ciclicas en el cielo de 0x27.
                    const int signedVScrollB =
                        (relVScrollB >= (planeHPx - 64)) ? (relVScrollB - planeHPx) : relVScrollB;
                    const int rawRelY = mdY + signedVScrollB;
                    if (mdY < 0 && rawRelY < 0) {
                        // Continuar el cielo de la fila superior (y=0) sin envolver hacia la hierba/suelo inferior
                        worldY = 0;
                    } else if (mdY >= 224 && rawRelY >= planeHPx) {
                        // Continuar la fila inferior de hierba/suelo sin volver al cielo superior
                        worldY = mapCtx_.planeBBottomRowY + (rawRelY & 15);
                    }
                }
                const uint16_t entryAddr = static_cast<uint16_t>(
                    planeBBase + ((worldY >> 3) * planeWTiles + (worldX >> 3)) * 2);

                const bool maybeSeam = useSoleilExt && mapCtx_.targetPlaneB && inActiveArea &&
                                       (checkTopScrollSeam || (checkHorizScrollSeam && (mdX < 16 || mdX >= activeW - 16)));
                if (!maybeSeam) {
                    const uint32_t key = 0x40000000U | static_cast<uint32_t>(entryAddr);
                    if (key != cachedKeyB) {
                        cachedKeyB = key;
                        cachedEntryB = readVramWord(entryAddr);
                    }
                    entry = cachedEntryB;
                    fineX = worldX & 7;
                    fineY = worldY & 7;
                } else {
                    entry = readVramWord(entryAddr);
                    fineX = worldX & 7;
                    fineY = worldY & 7;
                    patchStreamedSeamIfNeeded(mdX, entry, fineX, fineY);
                }
            }

            const bool highPrio = (entry & 0x8000U) != 0U;
            if (shEnabled && highPrio) {
                shBuf[dstX] = 1;
            }

            const uint8_t pal = static_cast<uint8_t>((entry >> 13) & 0x03U);
            const bool vFlip = (entry & 0x1000U) != 0U;
            const bool hFlip = (entry & 0x0800U) != 0U;
            const uint16_t tileIdx = entry & 0x07FFU;

            const int py = vFlip ? (7 - fineY) : fineY;
            const int px = hFlip ? (7 - fineX) : fineX;
            const uint8_t packed = vram_[static_cast<uint16_t>(tileIdx * 32U + py * 4U + (px >> 1))];
            const uint8_t colorIdx = (px & 1) == 0 ? static_cast<uint8_t>(packed >> 4)
                                                   : static_cast<uint8_t>(packed & 0x0FU);

            if (colorIdx != 0) {
                colBuf[dstX] = static_cast<uint8_t>((pal << 4) | colorIdx);
                prioBuf[dstX] = highPrio ? 4 : 1;
            }
        }
    }

    // 2) Plane A / Window
    {
        uint32_t cachedKeyA = 0xFFFFFFFFU;
        uint16_t cachedEntryA = 0;
        const int fixedVScrollA = static_cast<int>(vsram_[0] & 0x03FFU);

        // Solo en 16:9 (renderW > activeW): ensanchar el hueco central transparente de los
        // arboles laterales en primer plano (Map 1F, 512px) para que mantengan exactamente el
        // mismo limite sobre el area jugable que en 4:3, sin tocar 4:3, 8:7 ni 1:1.
        const bool widenCanopyA = useWramMapExt && mapCtx_.widenForegroundCanopy &&
                                  (renderW > activeW) && (planeWPx == 512);
        const bool widenWindA = useWramMapExt && (mapCtx_.widenWindOverlayMode != 0U) &&
                                (renderW > activeW) && (planeWPx == 512);
        int canopyExtraW = 0;
        int canopyScrollX = 0;
        if (widenCanopyA) {
            canopyExtraW = renderW - activeW;
            const int effMin = mapCtx_.fgCamMinX + offsetX;
            const int effMax = mapCtx_.fgCamMaxX - offsetX;
            const int span43 = mapCtx_.fgCamMaxX - mapCtx_.fgCamMinX;
            const int spanExt = effMax - effMin;
            int equivCamX = (mapCtx_.fgCamMinX + mapCtx_.fgCamMaxX) / 2;
            if (spanExt > 0) {
                const int clampedCam = std::clamp(soleilOriginX, effMin, effMax);
                equivCamX = mapCtx_.fgCamMinX + static_cast<int>(
                    (static_cast<int64_t>(clampedCam - effMin) * span43 + spanExt / 2) / spanExt);
            }
            canopyScrollX = equivCamX / mapCtx_.fgParallaxDiv;
        }

        for (int dstX = 0; dstX < renderW; ++dstX) {
            const int mdX = dstX - offsetX;
            const bool inActiveX = (mdX >= 0 && mdX < activeW);
            if (!extendH && !inActiveX) {
                continue;
            }

            const bool inActiveArea = inActiveX && inActiveY;
            const bool thorOobX = useThorExt &&
                                  ((thorPriOriginX + mdX) < thorCtx_.viewMinX ||
                                   (thorPriOriginX + mdX) >= thorCtx_.viewMaxX);
            int thorSampleMdX = mdX;
            if (useThorExt && (!inActiveArea || thorOobX)) {
                if (thorCtx_.planeADisabled ||
                    (thorCtx_.openTopPlaneB && outH > 224 && thorPriWorldY < thorCtx_.viewMinY) ||
                    (!thorCtx_.planeA.active && !thorCtx_.planeAStaticWrap && !thorCtx_.extendRightBay16) ||
                    !evalThorCol(mdX, false, thorSampleMdX)) {
                    continue;
                }
            }
            const bool oobPixel = !inActiveArea && isOutsideSoleilMap(mdX);
            if (!inActiveArea && mapCtx_.extendPlaneBOnly) {
                continue;
            }
            if (oobPixel && !(oobHasTiles && !mapCtx_.targetPlaneB)) {
                continue;
            }

            const bool lcInTopHudA = lcTopHudLine && inActiveX;
            const bool inWinH = inActiveArea && (winRight ? (mdX >= winHPos) : (mdX < winHPos));
            const bool useWindow = lcInTopHudA || (inActiveArea && (inWinV || inWinH));
            if (useLcExt && !useWindow && !inActiveArea && !lcCtx_.planeAActive && !lcCtx_.planeABossVram) {
                continue;
            }
            const int effHScrollA = (useLcExt && lcCtx_.planeABossVram && lcCtx_.planeABossDragon)
                                        ? lcCtx_.bossRealH
                                        : ((useLcExt && lcCtx_.planeABossVram && lcCtx_.planeABossHInt &&
                                            mdY < 32 && hScrollA == lcCtx_.bossParkedH &&
                                            workRam_ != nullptr && readWramWord(0xC7B0U) > 0U &&
                                            readWramWord(0xC7B0U) <= 4U)
                                               ? lcCtx_.bossRealH
                                               : hScrollA);
            if (useLcExt && !useWindow && lcCtx_.planeABossVram) {
                if (lcCtx_.planeABossHidden) {
                    continue;
                }
                if (lcCtx_.planeABossDragon) {
                    // Jefe Dragon (P5-31): usar coordenadas sin envoltorio [0..320) x [0..208)
                    // directamente desde $C7B2 y $EA26, evitando tanto cortes superiores como el
                    // envoltorio vertical de 256 px hacia la parte baja de la sala.
                    const int rawY = mdY + lcCtx_.bossRealY;
                    const int rawX = mdX - lcCtx_.bossRealH;
                    if (rawY < 0 || rawY >= 208 || rawX < 0 || rawX >= 320 || prioBuf[dstX] == 0U) {
                        continue;
                    }
                } else {
                    if (effHScrollA == lcCtx_.bossParkedH) {
                        int dH = (lcCtx_.bossParkedH - lcCtx_.bossRealH) & 511;
                        if (dH >= 256) dH -= 512;
                        if (std::abs(dH) > 24) {
                            continue;
                        }
                    }
                    if (prioBuf[dstX] == 0U) {
                        continue;
                    }
                }
            }
            if (useLcExt && !useWindow && !lcCtx_.planeABossVram && lcCtx_.bottomMaskComputed &&
                mdY >= 224 && mdY < 288 && mdX >= 0 && mdX < 320 &&
                !lcCtx_.bottomReachable[((mdY - 224) >> 3) * 40 + (mdX >> 3)]) {
                continue;
            }
            if (thorCtx_.active && thorCtx_.planeADisabled && !useWindow) {
                continue;
            }

            uint16_t entry = 0;
            int fineX = 0;
            int fineY = 0;

            if (useThorExt && !useWindow && thorCtx_.planeA.active &&
                (!inActiveArea || thorOobX || mdX < 8 || mdX >= activeW - 8 || mdY < 8 || mdY >= 216)) {
                const int wx = thorOriginXA + thorSampleMdX;
                const uint32_t key = 0x80000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyA) {
                    cachedKeyA = key;
                    cachedEntryA = sampleThorPlaneTile(thorCtx_.planeA, wx, thorSampleWorldYA, thorWram);
                }
                entry = cachedEntryA;
                fineX = wx & 7;
                fineY = thorSampleWorldYA & 7;
            } else if (useLcExt && !useWindow && lcCtx_.planeAActive &&
                       (!inActiveArea || mdY < 32 || mdX < 8 || mdX >= activeW - 8 || mdY >= 216)) {
                const int wx = lcOriginXA + mdX;
                const uint32_t key = 0x90000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyA) {
                    cachedKeyA = key;
                    cachedEntryA = sampleLightCrusaderTile(0x0F00U, wx, lcWorldYA, lcWram);
                }
                entry = cachedEntryA;
                fineX = wx & 7;
                fineY = lcWorldYA & 7;
            } else if (oobHasTiles && !mapCtx_.targetPlaneB && oobPixel) {
                const int wx = soleilOriginX + mdX;
                const uint32_t key = 0x70000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyA) {
                    cachedKeyA = key;
                    cachedEntryA = sampleSoleilOobTile(wx, soleilWorldY);
                }
                entry = cachedEntryA;
                fineX = wx & 7;
                fineY = soleilWorldY & 7;
            } else if (useWindow) {
                const int winX = mdX;
                const int winY = lcInTopHudA ? dstY : mdY;
                const uint16_t entryAddr = static_cast<uint16_t>(
                    windowBase + ((winY >> 3) * windowWTiles + (winX >> 3)) * 2);
                const uint32_t key = 0x10000000U | static_cast<uint32_t>(entryAddr);
                if (key != cachedKeyA) {
                    cachedKeyA = key;
                    cachedEntryA = readVramWord(entryAddr);
                }
                entry = cachedEntryA;
                fineX = winX & 7;
                fineY = winY & 7;
            } else if (useWramMapExt && !mapCtx_.targetPlaneB && (!inActiveArea || fixTopScrollSeam)) {
                const int wx = soleilOriginX + mdX;
                const uint32_t key = 0x20000000U | (static_cast<uint32_t>(wx >> 3) & 0x0FFFFFFFU);
                if (key != cachedKeyA) {
                    cachedKeyA = key;
                    cachedEntryA = sampleSoleilMapTile(
                        wx, soleilWorldY, mapCtx_.mapWidthPx, mapCtx_.mapHeightPx,
                        mapCtx_.rowStrideBytes, mapCtx_.metatileMask);
                }
                entry = cachedEntryA;
                if (mapCtx_.oobMode == SoleilOobMode::MarionetaArena && outH > 224 &&
                    (soleilWorldY < 16 || soleilWorldY >= 256)) {
                    // En 8:7 y 1:1, dar prioridad alta a los muros superior e inferior fuera del
                    // cuadro 4:3 (respetando el hueco de la puerta en tx=22..23) para que el jefe
                    // y la marioneta queden ocultos tras los ladrillos sin tapar el HUD.
                    const int tx = wx >> 4;
                    if (soleilWorldY < 16 || (tx != 22 && tx != 23)) {
                        entry |= 0x8000U;
                    }
                }
                fineX = wx & 7;
                fineY = soleilWorldY & 7;
            } else if (widenCanopyA) {
                const int virtX = dstX + canopyScrollX;
                int worldX = -1;
                if (virtX >= 0 && virtX < 256) {
                    worldX = virtX;
                } else if (virtX >= 256 + canopyExtraW && virtX < 512 + canopyExtraW) {
                    worldX = virtX - canopyExtraW;
                }
                if (worldX < 0) {
                    continue;
                }
                const int worldY = static_cast<int>(static_cast<uint32_t>(mdY + fixedVScrollA) & planeHMask);
                const uint16_t entryAddr = static_cast<uint16_t>(
                    planeABase + ((worldY >> 3) * planeWTiles + (worldX >> 3)) * 2);
                const uint32_t key = 0x50000000U | static_cast<uint32_t>(entryAddr);
                if (key != cachedKeyA) {
                    cachedKeyA = key;
                    cachedEntryA = readVramWord(entryAddr);
                }
                entry = cachedEntryA;
                fineX = worldX & 7;
                fineY = worldY & 7;
            } else if (widenWindA) {
                const int extraW = renderW - activeW;
                const int period = 512 + extraW;
                int worldX = -1;
                if (mapCtx_.widenWindOverlayMode == 1U) {
                    // Sala 0x1C (Playa con viento, A56C=4, MapB 0x29):
                    // Ensancha el hueco transparente [0..319] a [0..319+extraW] para que la bruma
                    // estacionada no asome por los laterales en 16:9 y el viento barra sin saltos.
                    const int scaledScroll = ((hScrollA & 511) * period) / 512;
                    int virtX = (dstX - scaledScroll) % period;
                    if (virtX < 0) {
                        virtX += period;
                    }
                    if (virtX >= 320 + extraW) {
                        worldX = virtX - extraW;
                    }
                } else if (mapCtx_.widenWindOverlayMode == 2U) {
                    // Sala 0x57 (Tormenta/viento, A56C=6, MapB 0x6B):
                    // [144..207] bruma/viento (64px) y resto (448px) transparente en reposo hScrollA=256.
                    const int rotScroll = (hScrollA + 208) & 511;
                    const int scaledScroll = (rotScroll * period) / 512;
                    int virtX = (dstX - scaledScroll) % period;
                    if (virtX < 0) {
                        virtX += period;
                    }
                    if (virtX >= 448 + extraW) {
                        worldX = (virtX - extraW - 448 + 144) & 511;
                    }
                }
                if (worldX < 0) {
                    continue;
                }
                const int worldY = static_cast<int>(static_cast<uint32_t>(mdY + fixedVScrollA) & planeHMask);
                const uint16_t entryAddr = static_cast<uint16_t>(
                    planeABase + ((worldY >> 3) * planeWTiles + (worldX >> 3)) * 2);
                const uint32_t key = 0x60000000U | static_cast<uint32_t>(entryAddr);
                if (key != cachedKeyA) {
                    cachedKeyA = key;
                    cachedEntryA = readVramWord(entryAddr);
                }
                entry = cachedEntryA;
                fineX = worldX & 7;
                fineY = worldY & 7;
            } else {
                const int vramMdX = useThorExt ? thorSampleMdX : mdX;
                const int vramMdY = useThorExt ? thorSampleMdY : mdY;
                const int vScrollA = vScrollPer2Cell
                                         ? static_cast<int>(vsram_[(std::clamp(vramMdX >> 4, 0, maxColPair) * 2) % 40] & 0x03FFU)
                                         : fixedVScrollA;
                const int worldX = static_cast<int>(static_cast<uint32_t>(vramMdX - effHScrollA) & planeWMask);
                const int worldY = static_cast<int>(static_cast<uint32_t>(vramMdY + vScrollA) & planeHMask);
                const uint16_t entryAddr = static_cast<uint16_t>(
                    planeABase + ((worldY >> 3) * planeWTiles + (worldX >> 3)) * 2);

                const bool maybeSeam = useSoleilExt && !mapCtx_.targetPlaneB && inActiveArea &&
                                       (checkTopScrollSeam || (checkHorizScrollSeam && (mdX < 16 || mdX >= activeW - 16)));
                if (!maybeSeam) {
                    const uint32_t key = 0x40000000U | static_cast<uint32_t>(entryAddr);
                    if (key != cachedKeyA) {
                        cachedKeyA = key;
                        cachedEntryA = readVramWord(entryAddr);
                    }
                    entry = cachedEntryA;
                    fineX = worldX & 7;
                    fineY = worldY & 7;
                } else {
                    entry = readVramWord(entryAddr);
                    fineX = worldX & 7;
                    fineY = worldY & 7;
                    patchStreamedSeamIfNeeded(mdX, entry, fineX, fineY);
                }
            }

            const bool highPrio = (entry & 0x8000U) != 0U;
            if (shEnabled && highPrio) {
                shBuf[dstX] = 1;
            }

            const uint8_t pal = static_cast<uint8_t>((entry >> 13) & 0x03U);
            const bool vFlip = (entry & 0x1000U) != 0U;
            const bool hFlip = (entry & 0x0800U) != 0U;
            const uint16_t tileIdx = entry & 0x07FFU;

            const int py = vFlip ? (7 - fineY) : fineY;
            const int px = hFlip ? (7 - fineX) : fineX;
            const uint8_t packed = vram_[static_cast<uint16_t>(tileIdx * 32U + py * 4U + (px >> 1))];
            const uint8_t colorIdx = (px & 1) == 0 ? static_cast<uint8_t>(packed >> 4)
                                                   : static_cast<uint8_t>(packed & 0x0FU);

            if (colorIdx != 0) {
                const uint8_t newPrio = highPrio ? 5 : 2;
                if (newPrio >= prioBuf[dstX]) {
                    colBuf[dstX] = static_cast<uint8_t>((pal << 4) | colorIdx);
                    prioBuf[dstX] = newPrio;
                }
            }
        }
    }

    // 3) Sprites de esta scanline (manteniendo mascara oficial X = 0 y ampliando limites en modos extendidos)
    // En The Story of Thor (tabla SAT extendida a 127 sprites), permitir hasta 127 sprites por
    // fotograma y por linea para evitar que desaparezcan puertas/antorchas en jefes (Golem de piedra).
    const bool isThorGame = (rom_ != nullptr && rom_->isLoaded() &&
                             rom_->header().gameId == GameId::StoryOfThor);
    const uint16_t satBase = h40 ? static_cast<uint16_t>((regs_[5] & 0x7EU) << 9)
                                 : static_cast<uint16_t>((regs_[5] & 0x7FU) << 9);
    const int maxSpritesTotal = isThorGame ? 127 : (h40 ? 80 : 64);
    const int maxSpritesPerLine = (isExtended || isThorGame) ? maxSpritesTotal : (h40 ? 20 : 16);
    const int maxSpriteDots = (isExtended || isThorGame) ? (maxSpritesTotal * 32) : activeW;

    // En The Story of Thor en 16:9 (renderW > activeW), anclar el HUD vertical (barras HP/SP,
    // icono de espiritu/arma y barra de jefe) a los extremos izquierdo/derecho usando la propia
    // coordenada X real de cada sprite en SAT (siempre en [-24..16] a la izq o [288..328] a la der).
    // Evita el desfase de 1 frame con $FF185A en el salto 0x0000 <-> 0x0158 de VBlank ($00239C),
    // sin tocar 4:3, 8:7 ni 1:1.
    const bool thorWidenHud = useThorExt && (renderW > activeW) && (offsetX > 0);

    int spritesOnLine = 0;
    int spriteDots = 0;
    bool seenNonZeroX = false;
    bool sprShadowOnPixel[kMaxOutW]{};
    uint8_t spriteIdx = 0;

    for (int count = 0; count < maxSpritesTotal; ++count) {
        const uint16_t base = static_cast<uint16_t>(satBase + spriteIdx * 8U);
        const uint16_t word0 = readVramWord(base);
        const uint16_t word1 = readVramWord(static_cast<uint16_t>(base + 2U));
        const uint16_t word2 = readVramWord(static_cast<uint16_t>(base + 4U));
        const uint16_t word3 = readVramWord(static_cast<uint16_t>(base + 6U));

        const bool interlace2 = (regs_[12] & 0x06U) == 0x06U;
        const int sprYHardware = static_cast<int>(word0 & 0x01FFU) - 128;
        int sprY = interlace2 ? (static_cast<int>(word0 & 0x03FFU) - 256) : sprYHardware;
        if (useLcExt && !interlace2 && (mdY < 0 || mdY >= 224)) {
            // En hardware real Mega Drive, bits 9..15 de word0 se ignoran (solo 9 bits: 0..511).
            // Algunos jefes multiparte (ej. escorpion de P4-2C) dejan bits altos en word0 esperando
            // el enmascarado de 9 bits; dentro de mdY = 0..223 usamos siempre sprYHardware (100% fiel
            // a 4:3) y solo evitamos envoltorios en las franjas extendidas verticales (8:7 / 1:1).
            const int signedY = static_cast<int>(static_cast<int16_t>(word0));
            if ((mdY >= 224 && signedY < 0 && signedY >= -160) ||
                (mdY < 0 && signedY >= 512 && signedY < 640)) {
                sprY = signedY - 128;
            }
        }
        const int sizeH = static_cast<int>((word1 >> 10) & 0x03U) + 1;
        const int sizeV = static_cast<int>((word1 >> 8) & 0x03U) + 1;
        const uint8_t nextLink = static_cast<uint8_t>(word1 & 0x7FU);
        const int heightPx = sizeV * 8;

        if (mdY >= sprY && mdY < sprY + heightPx) {
            if (spritesOnLine >= maxSpritesPerLine || spriteDots >= maxSpriteDots) {
                break;
            }
            ++spritesOnLine;

            const int rawX = static_cast<int>(word3 & 0x03FFU);
            if (rawX == 0) {
                // En Light Crusader extendido (16:9, 8:7, 1:1), el juego coloca Sprite 0+1 (Y=0, 32px, X=0)
                // para ocultar sprites bajo el HUD 4:3 en mdY=0..31. Ignoramos esa mascara fija aqui y
                // recortamos los sprites directamente en el rectangulo real del HUD (lcTopHudLine && inActiveX),
                // evitando que columnas/NPCs se corten arriba en 1:1/8:7 y en las esquinas superiores de 16:9.
                const bool isLcHudMask = useLcExt && lcCtx_.hasTopHud &&
                                         spriteIdx == 1U && sprY == 0 && heightPx == 32 && word2 == 0U;
                if (!isLcHudMask && seenNonZeroX) {
                    break; // Mascara oficial de sprites X=0
                }
            } else {
                seenNonZeroX = true;
                int sprX = rawX - 128;
                const int widthPx = sizeH * 8;
                const bool highPrio = (word2 & 0x8000U) != 0U;
                const uint8_t pal = static_cast<uint8_t>((word2 >> 13) & 0x03U);
                const bool vFlip = (word2 & 0x1000U) != 0U;
                const bool hFlip = (word2 & 0x0800U) != 0U;
                const uint16_t baseTile = word2 & 0x07FFU;

                const bool isThorHudSpr = useThorExt && highPrio &&
                                          ((baseTile >= 0x0781U && baseTile <= 0x07A7U) || baseTile == 0x05C7U);
                if (thorWidenHud && isThorHudSpr) {
                    // Anclar solo sprites del HUD lateral real ([-24..16] izq, [288..328] der),
                    // sin partir textos centrados que reutilizan la misma zona de tiles (ej. "PRESS" / "START BUTTON" en modo demo).
                    if (sprX <= 40) {
                        sprX -= offsetX;
                    } else if (sprX >= 272) {
                        sprX += offsetX;
                    }
                }

                const int sy = mdY - sprY;
                const int sampleY = vFlip ? (heightPx - 1 - sy) : sy;
                const int tileRow = sampleY >> 3;
                const int fineY = sampleY & 7;

                for (int sx = 0; sx < widthPx; ++sx) {
                    if (spriteDots >= maxSpriteDots) {
                        break;
                    }
                    ++spriteDots;

                    const int mdX = sprX + sx;
                    const int dstX = offsetX + mdX;
                    if (dstX < 0 || dstX >= renderW || sprOpaque[dstX]) {
                        continue;
                    }
                    if (!extendH && (mdX < 0 || mdX >= activeW)) {
                        continue;
                    }
                    if (lcTopHudLine && mdX >= 0 && mdX < activeW) {
                        continue;
                    }

                    const int sampleX = hFlip ? (widthPx - 1 - sx) : sx;
                    const int tileCol = sampleX >> 3;
                    const int fineX = sampleX & 7;

                    const uint16_t tileIdx = static_cast<uint16_t>(baseTile + tileCol * sizeV + tileRow);
                    const uint8_t packed = vram_[static_cast<uint16_t>(tileIdx * 32U + fineY * 4U + (fineX >> 1))];
                    const uint8_t colorIdx = (fineX & 1) == 0 ? static_cast<uint8_t>(packed >> 4)
                                                              : static_cast<uint8_t>(packed & 0x0FU);
                    if (colorIdx == 0) {
                        continue;
                    }

                    const uint8_t fullColor = static_cast<uint8_t>((pal << 4) | colorIdx);

                    // Operadores Shadow/Highlight en paleta 3 colores 14 y 15:
                    // Nunca marcan sprOpaque[dstX] = true para no ocultar un sprite real situado
                    // detras en la tabla SAT (p. ej. sombras de personajes en mdY < 0 en 1:1 / 8:7).
                    if (shEnabled && fullColor == 0x3EU) {
                        if (shBuf[dstX] < 2) {
                            ++shBuf[dstX];
                        }
                        continue;
                    }
                    if (shEnabled && fullColor == 0x3FU) {
                        if (shBuf[dstX] > 0) {
                            --shBuf[dstX];
                        }
                        sprShadowOnPixel[dstX] = true;
                        continue;
                    }

                    sprOpaque[dstX] = true;
                    if (isThorHudSpr) {
                        sprIsHud[dstX] = true;
                    }

                    const uint8_t newPrio = highPrio ? 6 : 3;
                    if (newPrio >= prioBuf[dstX]) {
                        colBuf[dstX] = fullColor;
                        prioBuf[dstX] = newPrio;
                        if (shEnabled && (highPrio || colorIdx == 0x0EU ||
                                          (useSoleilExt && mdY < 0 && sprShadowOnPixel[dstX]))) {
                            shBuf[dstX] = 1;
                        }
                    }
                }
            }
        }

        if (nextLink == 0 || nextLink >= maxSpritesTotal) {
            break;
        }
        spriteIdx = nextLink;
    }

    // 4) Escribir RGBA8888 final de la linea completa usando LUT CRAM precalculada
    const uint32_t borderRgba = static_cast<uint32_t>(borderRgb_[0]) |
                                (static_cast<uint32_t>(borderRgb_[1]) << 8) |
                                (static_cast<uint32_t>(borderRgb_[2]) << 16) |
                                0xFF000000U;
    const uint32_t opaqueBlack = 0xFF000000U;
    const uint8_t thorOobSh = (shEnabled && !thorCtx_.oobHighPrio) ? 0U : 1U;
    uint32_t thorOobRgba = thorCtx_.oobUseSolidRgba
                               ? thorCtx_.oobSolidRgba
                               : (thorCtx_.oobUseDarkColor
                                      ? cramRgba_[thorOobSh][thorCtx_.oobColorIdx & 0x3FU]
                                      : opaqueBlack);
    // Durante fundidos a blanco en The Story of Thor (p. ej. al derrotar al jefe final Agito),
    // toda la paleta de sprites/HUD (CRAM 49..63) sube desde negro hacia blanco puro: acompanar
    // el color objetivo OOB al unisono evita la franja negra/degradado feo en 1:1, 8:7 y 16:9.
    if (useThorExt) {
        uint8_t whiteMinR = 255U;
        uint8_t whiteMinG = 255U;
        uint8_t whiteMinB = 255U;
        for (int ci = 49; ci < 64; ++ci) {
            const uint32_t c = cramRgba_[1][ci];
            whiteMinR = std::min<uint8_t>(whiteMinR, static_cast<uint8_t>(c & 0xFFU));
            whiteMinG = std::min<uint8_t>(whiteMinG, static_cast<uint8_t>((c >> 8) & 0xFFU));
            whiteMinB = std::min<uint8_t>(whiteMinB, static_cast<uint8_t>((c >> 16) & 0xFFU));
        }
        if (std::min(whiteMinR, std::min(whiteMinG, whiteMinB)) >= 36U) {
            const uint8_t orR = std::max<uint8_t>(static_cast<uint8_t>(thorOobRgba & 0xFFU), whiteMinR);
            const uint8_t orG = std::max<uint8_t>(static_cast<uint8_t>((thorOobRgba >> 8) & 0xFFU), whiteMinG);
            const uint8_t orB = std::max<uint8_t>(static_cast<uint8_t>((thorOobRgba >> 16) & 0xFFU), whiteMinB);
            thorOobRgba = static_cast<uint32_t>(orR) |
                          (static_cast<uint32_t>(orG) << 8) |
                          (static_cast<uint32_t>(orB) << 16) |
                          0xFF000000U;
        }
    }
    const bool thorAnyFade = thorFadeLeft || thorFadeRight || thorFadeTop || thorFadeBottom;
    const bool thorAnySolid = thorCtx_.solidLeft || thorCtx_.solidRight || thorCtx_.solidTop || thorCtx_.solidBottom;
    const bool checkFileSelectCorner = maskMenusTo43 && menuWallMode_ == MenuWallMode::FileSelectGrid &&
                                       (mdY < 16 || mdY >= 208);

    // Traduccion al castellano de la franja inferior del HUD de Light Crusader ("VIDA JUGADOR", "MAGIA",
    // "VIDA ENEMIGO") cuando el idioma en partida esta en Espanol ($FFFFF1 == 3). Borra las 7 lineas
    // completas de la franja roja (hudWinY = 25..31) y dibuja una fuente nitida 5x5 centrada en 26..30
    // con el tono mas luminoso vivo de la paleta del HUD (acompana fundidos en 4:3, 16:9, 8:7 y 1:1).
    if (rom_ != nullptr && rom_->header().gameId == GameId::LightCrusader && workRam_ != nullptr &&
        workRam_[0xFFF1U] == 3U && !winDown && winVPos == 32 && !winRight && winHPos == 0) {
        const uint16_t lcMode = readWramWord(0xEA04U);
        const int hudWinY = (useLcExt && lcCtx_.hasTopHud) ? dstY : mdY;
        const bool onHudBarRow = (lcMode == 0x001CU || lcMode == 0x0020U) &&
                                 (hudWinY >= 25 && hudWinY <= 31) &&
                                 (offsetX >= 0 && offsetX + 320 <= renderW);
        if (onHudBarRow) {
            const uint8_t redIdx = colBuf[offsetX + 4];
            for (int mx = 8; mx < 312; ++mx) {
                colBuf[offsetX + mx] = redIdx;
            }
            if (hudWinY >= 26 && hudWinY <= 30) {
                const uint8_t palBase = static_cast<uint8_t>(redIdx & 0x30U);
                uint8_t inkIdx = static_cast<uint8_t>(palBase + 1U);
                int bestLum = -1;
                for (int i = 1; i < 16; ++i) {
                    const uint8_t idx = static_cast<uint8_t>(palBase + i);
                    const uint32_t rgba = cramRgba_[1][idx];
                    const int lum = static_cast<int>(rgba & 0xFFU) +
                                    static_cast<int>((rgba >> 8) & 0xFFU) +
                                    static_cast<int>((rgba >> 16) & 0xFFU);
                    if (lum > bestLum) {
                        bestLum = lum;
                        inkIdx = idx;
                    }
                }
                const int row = hudWinY - 26; // 0..4
                auto glyphRow = [&](char ch) -> uint8_t {
                    // 5x5 bitmap nitido (bits 4..0 -> izquierda a derecha)
                    static constexpr uint8_t kA[5] = {0x0E, 0x11, 0x1F, 0x11, 0x11};
                    static constexpr uint8_t kD[5] = {0x1E, 0x11, 0x11, 0x11, 0x1E};
                    static constexpr uint8_t kE[5] = {0x1F, 0x10, 0x1E, 0x10, 0x1F};
                    static constexpr uint8_t kG[5] = {0x0F, 0x10, 0x17, 0x11, 0x0E};
                    static constexpr uint8_t kI[5] = {0x1F, 0x04, 0x04, 0x04, 0x1F};
                    static constexpr uint8_t kJ[5] = {0x07, 0x02, 0x02, 0x12, 0x0C};
                    static constexpr uint8_t kM[5] = {0x11, 0x1B, 0x15, 0x11, 0x11};
                    static constexpr uint8_t kN[5] = {0x11, 0x19, 0x15, 0x13, 0x11};
                    static constexpr uint8_t kO[5] = {0x0E, 0x11, 0x11, 0x11, 0x0E};
                    static constexpr uint8_t kR[5] = {0x1E, 0x11, 0x1E, 0x14, 0x13};
                    static constexpr uint8_t kU[5] = {0x11, 0x11, 0x11, 0x11, 0x0E};
                    static constexpr uint8_t kV[5] = {0x11, 0x11, 0x11, 0x0A, 0x04};
                    switch (ch) {
                        case 'A': return kA[row];
                        case 'D': return kD[row];
                        case 'E': return kE[row];
                        case 'G': return kG[row];
                        case 'I': return kI[row];
                        case 'J': return kJ[row];
                        case 'M': return kM[row];
                        case 'N': return kN[row];
                        case 'O': return kO[row];
                        case 'R': return kR[row];
                        case 'U': return kU[row];
                        case 'V': return kV[row];
                        default:  return 0x00U;
                    }
                };
                auto drawLabel = [&](int startMdX, const char* text) {
                    int cx = startMdX;
                    for (const char* p = text; *p != '\0'; ++p) {
                        const uint8_t bits = glyphRow(*p);
                        for (int bx = 0; bx < 5; ++bx) {
                            if ((bits & (0x10U >> bx)) != 0U) {
                                colBuf[offsetX + cx + bx] = inkIdx;
                            }
                        }
                        cx += 6;
                    }
                };
                drawLabel(29,  "VIDA JUGADOR");
                drawLabel(146, "MAGIA");
                drawLabel(221, "VIDA ENEMIGO");
            }
        }
    }

    for (int dstX = 0; dstX < renderW; ++dstX) {
        const int mdX = dstX - offsetX;
        if (maskMenusTo43 && (mdX < 0 || mdX >= activeW)) {
            if (menuWallMode_ != MenuWallMode::None) {
                uint8_t r = 0, g = 0, b = 0;
                renderMenuWallPixel(mdX, mdY, r, g, b);
                rowOut[dstX * 4 + 0] = r;
                rowOut[dstX * 4 + 1] = g;
                rowOut[dstX * 4 + 2] = b;
                rowOut[dstX * 4 + 3] = 255;
            } else {
                std::memcpy(rowOut + dstX * 4, &borderRgba, 4U);
            }
            continue;
        }

        if (useThorExt && (thorAnySolid || thorAnyFade || thorCtx_.clampBottomNoFade)) {
            const int priWx = thorPriOriginX + mdX;
            const bool thorBottomSideSolid =
                thorCtx_.clampBottomNoFade &&
                thorCtx_.bottomRepeatMaxX > thorCtx_.bottomRepeatMinX &&
                thorPriWorldY >= thorCtx_.viewMaxY &&
                (priWx < thorCtx_.bottomRepeatMinX || priWx >= thorCtx_.bottomRepeatMaxX);
            if ((thorAnySolid || thorBottomSideSolid) && !sprIsHud[dstX] &&
                ((thorCtx_.solidLeft && priWx < thorCtx_.viewMinX) ||
                 (thorCtx_.solidRight && priWx >= thorCtx_.viewMaxX) ||
                 (thorCtx_.solidTop && thorPriWorldY < thorCtx_.viewMinY) ||
                 (thorCtx_.solidBottom && thorPriWorldY >= thorCtx_.viewMaxY) ||
                 thorBottomSideSolid)) {
                std::memcpy(rowOut + dstX * 4, &thorOobRgba, 4U);
                continue;
            }
            if (thorAnyFade && !sprOpaque[dstX]) {
                int wX = 256;
                if (thorFadeLeft && priWx < thorCtx_.viewMinX + kThorFadeIn) {
                    const int d = (thorCtx_.viewMinX + kThorFadeIn) - priWx;
                    const int t = std::clamp(kThorFadeSpan - d, 0, kThorFadeSpan);
                    wX = (t * t) >> 2;
                } else if (thorFadeRight && priWx >= thorCtx_.viewMaxX - kThorFadeIn) {
                    const int d = priWx - (thorCtx_.viewMaxX - kThorFadeIn) + 1;
                    const int t = std::clamp(kThorFadeSpan - d, 0, kThorFadeSpan);
                    wX = (t * t) >> 2;
                }
                int wY = 256;
                if (thorFadeTop && thorPriWorldY < thorCtx_.viewMinY + kThorFadeIn) {
                    const int d = (thorCtx_.viewMinY + kThorFadeIn) - thorPriWorldY;
                    const int t = std::clamp(kThorFadeSpan - d, 0, kThorFadeSpan);
                    wY = (t * t) >> 2;
                } else if (thorFadeBottom && thorPriWorldY >= thorCtx_.viewMaxY - kThorFadeIn) {
                    const int d = thorPriWorldY - (thorCtx_.viewMaxY - kThorFadeIn) + 1;
                    const int t = std::clamp(kThorFadeSpan - d, 0, kThorFadeSpan);
                    wY = (t * t) >> 2;
                }
                const int w = (wX * wY) >> 8;
                if (w <= 0) {
                    std::memcpy(rowOut + dstX * 4, &thorOobRgba, 4U);
                    continue;
                }
                if (w < 256) {
                    const uint8_t shLevel = shEnabled ? shBuf[dstX] : 1U;
                    const uint32_t srcRgba = cramRgba_[shLevel][colBuf[dstX] & 0x3FU];
                    const int sr = static_cast<int>(srcRgba & 0xFFU);
                    const int sg = static_cast<int>((srcRgba >> 8) & 0xFFU);
                    const int sb = static_cast<int>((srcRgba >> 16) & 0xFFU);
                    const int tr = static_cast<int>(thorOobRgba & 0xFFU);
                    const int tg = static_cast<int>((thorOobRgba >> 8) & 0xFFU);
                    const int tb = static_cast<int>((thorOobRgba >> 16) & 0xFFU);
                    rowOut[dstX * 4 + 0] = static_cast<uint8_t>(tr + ((sr - tr) * w) / 256);
                    rowOut[dstX * 4 + 1] = static_cast<uint8_t>(tg + ((sg - tg) * w) / 256);
                    rowOut[dstX * 4 + 2] = static_cast<uint8_t>(tb + ((sb - tb) * w) / 256);
                    rowOut[dstX * 4 + 3] = 255;
                    continue;
                }
            }
        }

        if (useWramMapExt && prioBuf[dstX] == 0 &&
            !((mdX >= 0 && mdX < activeW) && inActiveY) && isOutsideSoleilMap(mdX)) {
            if (mapCtx_.oobMode == SoleilOobMode::Black) {
                std::memcpy(rowOut + dstX * 4, &opaqueBlack, 4U);
                continue;
            }
            if (mapCtx_.oobMode == SoleilOobMode::SolidColor && mapCtx_.oobUseSolidRgba) {
                std::memcpy(rowOut + dstX * 4, &mapCtx_.oobSolidRgba, 4U);
                continue;
            }
        }

        // En las esquinas exteriores redondeadas de las hojas verdes del selector de partida,
        // rellenar los pocos pixeles transparentes (prioBuf == 0) con la cuadricula granate exterior.
        if (checkFileSelectCorner && prioBuf[dstX] == 0 && (mdX < 16 || mdX >= activeW - 16)) {
            uint8_t r = 0, g = 0, b = 0;
            renderMenuWallPixel(mdX, mdY, r, g, b);
            rowOut[dstX * 4 + 0] = r;
            rowOut[dstX * 4 + 1] = g;
            rowOut[dstX * 4 + 2] = b;
            rowOut[dstX * 4 + 3] = 255;
            continue;
        }

        uint8_t shLevel = shEnabled ? shBuf[dstX] : 1U;
        if (useWramMapExt && mapCtx_.oobMode == SoleilOobMode::JailDarkBricks &&
            !sprOpaque[dstX] && !((mdX >= 0 && mdX < activeW) && inActiveY) && isOutsideSoleilMap(mdX)) {
            shLevel = 0U; // Tono oscuro (50%) de los propios ladrillos de la carcel (sin oscurecer el HUD)
        }
        const uint32_t rgba = cramRgba_[shLevel][colBuf[dstX] & 0x3FU];

        // Opcion A (The Story of Thor): haz de luz calida muy sutil en el suelo de salidas inferiores
        // (solo en 4:3 y 16:9 donde outH <= 224; en 8:7 y 1:1 los 16 px de puerta ya son visibles,
        // y nunca sobre Ali, espiritus, enemigos ni HUD).
        if (outH <= 224 && thorCtx_.active && thorCtx_.bottomExitCount > 0 && !sprOpaque[dstX] &&
            thorPriWorldY >= thorCtx_.viewMinY && thorPriWorldY < thorCtx_.viewMaxY) {
            constexpr int kGlowH = 22;
            const int priWx = thorPriOriginX + mdX;
            int glowAlpha = 0;
            for (int e = 0; e < thorCtx_.bottomExitCount; ++e) {
                const ThorBottomExit& ex = thorCtx_.bottomExits[static_cast<size_t>(e)];
                const int dyFromBot = ex.yBottom - 1 - thorPriWorldY;
                if (dyFromBot >= 0 && dyFromBot < kGlowH && priWx >= ex.xMin && priWx < ex.xMax) {
                    const int vT = kGlowH - dyFromBot; // 1..22 (mas intenso pegado al borde inferior)
                    const int vWeight = (vT * vT * 256) / (kGlowH * kGlowH);
                    const int edgeDist = std::min(priWx - ex.xMin, ex.xMax - 1 - priWx);
                    const int hWeight = (edgeDist < 6) ? (((edgeDist + 1) * 256) / 7) : 256;
                    // Respiracion lenta y sutil (pulso ~32%..46% en el borde inferior)
                    const int phase = static_cast<int>(thorAnimTick_ & 127U);
                    const int tri = (phase < 64) ? phase : (127 - phase); // 0..63
                    const int maxAlpha = 82 + (tri * 36) / 63;            // 82..118 (~32%..46%)
                    const int a = (vWeight * hWeight * maxAlpha) >> 16;
                    if (a > glowAlpha) {
                        glowAlpha = a;
                    }
                }
            }
            if (glowAlpha > 0) {
                const int sr = static_cast<int>(rgba & 0xFFU);
                const int sg = static_cast<int>((rgba >> 8) & 0xFFU);
                const int sb = static_cast<int>((rgba >> 16) & 0xFFU);
                // Luz calida dorada-marfil (#FFF0B8) mezclada suavemente con el suelo
                rowOut[dstX * 4 + 0] = static_cast<uint8_t>(sr + ((255 - sr) * glowAlpha) / 256);
                rowOut[dstX * 4 + 1] = static_cast<uint8_t>(sg + ((240 - sg) * glowAlpha) / 256);
                rowOut[dstX * 4 + 2] = static_cast<uint8_t>(sb + ((184 - sb) * glowAlpha) / 256);
                rowOut[dstX * 4 + 3] = 255;
                continue;
            }
        }

        std::memcpy(rowOut + dstX * 4, &rgba, 4U);
    }

    // Marcas de salas de guardado ('S') y fuentes curativas ('H') en la pantalla de Mapa de Light Crusader
    // una vez descubiertas ($FFF180 + floor*8 + (room>>3), bit (room&7); planta 0 siempre visible).
    if (rom_ != nullptr && rom_->header().gameId == GameId::LightCrusader && lcMapScreenActive_ &&
        workRam_ != nullptr && (regs_[1] & 0x40U) != 0U && mdY >= 0 && mdY < 224) {
        const uint8_t mapFloor = workRam_[0xEC06U];
        const auto& markers = rom_->lightCrusaderMapMarkers();
        if (mapFloor < 7U && !markers.empty()) {
            int maxBright = 0;
            for (int ci = 0; ci < 64; ++ci) {
                const uint32_t c = cramRgba_[1][ci];
                const int cr = static_cast<int>(c & 0xFFU);
                const int cg = static_cast<int>((c >> 8) & 0xFFU);
                const int cb = static_cast<int>((c >> 16) & 0xFFU);
                if (cr > maxBright) maxBright = cr;
                if (cg > maxBright) maxBright = cg;
                if (cb > maxBright) maxBright = cb;
            }
            if (maxBright > 0) {
                static constexpr uint8_t kGlyphS[5] = {0x0FU, 0x10U, 0x0EU, 0x01U, 0x1EU};
                static constexpr uint8_t kGlyphH[5] = {0x11U, 0x11U, 0x1FU, 0x11U, 0x11U};
                auto glyphOn = [](const uint8_t* g, int gx, int gy) -> bool {
                    if (gx < 0 || gx >= 5 || gy < 0 || gy >= 5) {
                        return false;
                    }
                    return ((g[gy] >> (4 - gx)) & 1U) != 0U;
                };
                for (const auto& m : markers) {
                    if (m.floor != mapFloor) {
                        continue;
                    }
                    const int dy = mdY - static_cast<int>(m.screenY);
                    if (dy < -3 || dy > 3) {
                        continue;
                    }
                    // Comprobar si la sala esta descubierta (planta 0 siempre visible, igual que 0x01B56A)
                    if (mapFloor != 0U) {
                        const uint32_t byteAddr = 0xF180U + static_cast<uint32_t>(mapFloor) * 8U +
                                                  static_cast<uint32_t>(m.room >> 3U);
                        if ((workRam_[byteAddr] & (1U << (m.room & 7U))) == 0U) {
                            continue;
                        }
                    }
                    const uint8_t* glyph = (m.glyph == 'S') ? kGlyphS : kGlyphH;
                    const uint8_t fgR = static_cast<uint8_t>((((m.glyph == 'S') ? 255 : 80) * maxBright) / 255);
                    const uint8_t fgG = static_cast<uint8_t>((((m.glyph == 'S') ? 224 : 255) * maxBright) / 255);
                    const uint8_t fgB = static_cast<uint8_t>((((m.glyph == 'S') ? 64 : 136) * maxBright) / 255);
                    const uint8_t bgR = static_cast<uint8_t>((20 * maxBright) / 255);
                    const uint8_t bgG = static_cast<uint8_t>((12 * maxBright) / 255);
                    const uint8_t bgB = static_cast<uint8_t>((6 * maxBright) / 255);

                    const int gy = dy + 2;
                    for (int dx = -3; dx <= 3; ++dx) {
                        const int dstX = offsetX + static_cast<int>(m.screenX) + dx;
                        if (dstX < 0 || dstX >= renderW) {
                            continue;
                        }
                        const int gx = dx + 2;
                        if (glyphOn(glyph, gx, gy)) {
                            rowOut[dstX * 4 + 0] = fgR;
                            rowOut[dstX * 4 + 1] = fgG;
                            rowOut[dstX * 4 + 2] = fgB;
                            rowOut[dstX * 4 + 3] = 255;
                        } else if (glyphOn(glyph, gx - 1, gy) || glyphOn(glyph, gx + 1, gy) ||
                                   glyphOn(glyph, gx, gy - 1) || glyphOn(glyph, gx, gy + 1)) {
                            rowOut[dstX * 4 + 0] = bgR;
                            rowOut[dstX * 4 + 1] = bgG;
                            rowOut[dstX * 4 + 2] = bgB;
                            rowOut[dstX * 4 + 3] = 255;
                        }
                    }
                }
            }
        }
    }
}

void Vdp::saveState(StateWriter& w) const {
    w.writeBytes(vram_.data(), vram_.size());
    for (size_t i = 0; i < cram_.size(); ++i) {
        w.writeU16(cram_[i]);
    }
    for (size_t i = 0; i < vsram_.size(); ++i) {
        w.writeU16(vsram_[i]);
    }
    w.writeBytes(regs_.data(), regs_.size());

    w.writeBool(palMode_);
    w.writeBool(vblankActive_);
    w.writeBool(hblankActive_);
    w.writeBool(vIntFlag_);
    w.writeI32(currentScanline_);
    w.writeI32(hIntCounter_);

    w.writeBool(controlLatch_);
    w.writeU16(firstControlWord_);
    w.writeU8(commandCode_);
    w.writeU16(addressReg_);
    w.writeBool(dmaFillPending_);
    w.writeU32(thorAnimTick_);
    w.writeBool(lcMapScreenActive_);
}

bool Vdp::loadState(StateReader& r) {
    if (!r.readBytes(vram_.data(), vram_.size())) return false;
    for (size_t i = 0; i < cram_.size(); ++i) {
        uint16_t color = 0U;
        if (!r.readU16(color)) return false;
        writeCramColor(static_cast<uint8_t>(i), color);
    }
    for (size_t i = 0; i < vsram_.size(); ++i) {
        if (!r.readU16(vsram_[i])) return false;
    }
    if (!r.readBytes(regs_.data(), regs_.size())) return false;

    int32_t scanline = 0;
    int32_t hintCnt = 0;
    if (!r.readBool(palMode_) || !r.readBool(vblankActive_) || !r.readBool(hblankActive_) ||
        !r.readBool(vIntFlag_) || !r.readI32(scanline) || !r.readI32(hintCnt) ||
        !r.readBool(controlLatch_) || !r.readU16(firstControlWord_) || !r.readU8(commandCode_) ||
        !r.readU16(addressReg_) || !r.readBool(dmaFillPending_) || !r.readU32(thorAnimTick_) ||
        !r.readBool(lcMapScreenActive_)) {
        return false;
    }
    currentScanline_ = scanline;
    hIntCounter_ = hintCnt;

    // Limpiar caches transitorios de renderizado extendido (se recalculan en el siguiente fotograma)
    mapCtx_ = {};
    thorCtx_ = {};
    lcCtx_ = {};
    lcHasSavedWram_ = false;
    menuWallMode_ = MenuWallMode::None;
    fileSelectExpandFrame_ = false;
    borderRgb_ = {0, 0, 0};
    return true;
}

} // namespace soleil
