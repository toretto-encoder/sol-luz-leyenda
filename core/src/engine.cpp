#include "soleil/engine.h"
#include "soleil/state_stream.h"

#include <algorithm>
#include <cmath>
#include <cstdio>

namespace soleil {

Engine::Engine()
    : aspectMode_(AspectRatioMode::Ratio4_3),
      frameConfig_(getFrameConfig(AspectRatioMode::Ratio4_3)),
      frameCounter_(0) {
    bus_.attachRom(&rom_);
    bus_.attachVdp(&vdp_);
    bus_.attachAudio(&audio_);
    audio_.attachBus(&bus_);
    vdp_.attachCpu(&cpu_);
    vdp_.attachWorkRam(bus_.workRam().data());
    vdp_.attachRom(&rom_);
    cpu_.attachBus(&bus_);
    resizeBuffer();
}

bool Engine::loadRom(const uint8_t* data, size_t size, std::string& errorOut) {
    if (!rom_.loadFromBytes(data, size, errorOut)) {
        return false;
    }
    updateRuntimePatches();
    // Motor fijo a 60 Hz (NTSC timing); $A10001 sigue reportando PAL en el bus
    // para superar el chequeo regional inicial de la edicion europea de Soleil.
    bus_.reset(true);
    vdp_.reset();
    vdp_.setPalMode(false);
    const BgmDriverMode bgmMode = rom_.header().isSoleil
                                      ? BgmDriverMode::Soleil
                                      : (rom_.header().gameId == GameId::StoryOfThor
                                             ? BgmDriverMode::StoryOfThor
                                             : (rom_.header().gameId == GameId::LightCrusader
                                                    ? BgmDriverMode::LightCrusader
                                                    : BgmDriverMode::None));
    audio_.setBgmDriverMode(bgmMode);
    audio_.reset(false);
    cpu_.reset();
    z80CycleAccum_ = 0.0;
    frameCounter_ = 0;
    debugGodMode_ = false;
    debugDoubleJump_ = false;
    debugNoWind_ = false;
    debugNoIce_ = false;
    debugOpenDoors_ = false;
    debugOneShot_ = false;
    return true;
}

void Engine::resetGame() {
    if (!rom_.isLoaded()) {
        return;
    }
    debugGodMode_ = false;
    debugDoubleJump_ = false;
    debugNoWind_ = false;
    debugNoIce_ = false;
    debugOpenDoors_ = false;
    debugOneShot_ = false;
    updateRuntimePatches();
    bus_.reset(false);
    bus_.setLightCrusaderGodMode(false);
    bus_.setLightCrusaderDoubleJump(false);
    bus_.setLightCrusaderNoWind(false);
    bus_.setLightCrusaderNoIce(false);
    bus_.setLightCrusaderOpenDoors(false);
    bus_.setDebugOneShot(false);
    vdp_.reset();
    vdp_.setPalMode(false);
    const BgmDriverMode bgmMode = rom_.header().isSoleil
                                      ? BgmDriverMode::Soleil
                                      : (rom_.header().gameId == GameId::StoryOfThor
                                             ? BgmDriverMode::StoryOfThor
                                             : (rom_.header().gameId == GameId::LightCrusader
                                                    ? BgmDriverMode::LightCrusader
                                                    : BgmDriverMode::None));
    audio_.setBgmDriverMode(bgmMode);
    audio_.reset(false);
    cpu_.reset();
    z80CycleAccum_ = 0.0;
    frameCounter_ = 0;
}

bool Engine::isRomLoaded() const {
    return rom_.isLoaded();
}

GameId Engine::getGameId() const {
    return rom_.isLoaded() ? rom_.header().gameId : GameId::Unknown;
}

bool Engine::hasSixButtonSupport() const {
    return rom_.isLoaded() && rom_.header().hasSixButton;
}

std::string Engine::getRomSummary() const {
    return rom_.summaryLine();
}

float Engine::getTargetFps() const {
    return 60.0f;
}

void Engine::updateRuntimePatches() {
    if (!rom_.isLoaded()) {
        return;
    }
    const bool expandSprites = (aspectMode_ != AspectRatioMode::Ratio4_3);
    const FrameConfig cfg = getFrameConfig(aspectMode_, true);
    const int camPadX = (cfg.internalWidth - 320) / 2;
    const int camPadY = (cfg.internalHeight - 224) / 2;

    if (rom_.header().isSoleil) {
        const int hudOffsetY = (cfg.internalHeight - 224) / 2;
        rom_.applySoleilRuntimePatches(expandSprites, hudOffsetY);
        bus_.setSoleilCameraPadding(camPadX, camPadY);
        bus_.setThorCameraPadding(0, 0);
        return;
    }
    bus_.setSoleilCameraPadding(0, 0);

    if (rom_.header().gameId == GameId::StoryOfThor) {
        rom_.applyThorRuntimePatches(expandSprites);
        bus_.setThorCameraPadding(camPadX, camPadY);
    } else {
        bus_.setThorCameraPadding(0, 0);
        if (rom_.header().gameId == GameId::LightCrusader) {
            rom_.applyLightCrusaderRuntimePatches();
        }
    }
}

void Engine::setPad1State(uint16_t buttonsMask) {
    bus_.setPad1State(buttonsMask);
}

void Engine::setOverclock68k(bool enabled) {
    overclock68k_ = enabled;
}

bool Engine::isOverclock68k() const {
    return overclock68k_;
}

void Engine::setDebugGodMode(bool enabled) {
    debugGodMode_ = enabled;
    bus_.setLightCrusaderGodMode(enabled);
    if (enabled && rom_.isLoaded() && rom_.header().gameId == GameId::LightCrusader) {
        bus_.applyLightCrusaderGodModeFrame();
    }
}

bool Engine::isDebugGodMode() const {
    return debugGodMode_;
}

void Engine::setDebugDoubleJump(bool enabled) {
    debugDoubleJump_ = enabled;
    bus_.setLightCrusaderDoubleJump(enabled);
}

bool Engine::isDebugDoubleJump() const {
    return debugDoubleJump_;
}

void Engine::setDebugNoWind(bool enabled) {
    debugNoWind_ = enabled;
    bus_.setLightCrusaderNoWind(enabled);
}

bool Engine::isDebugNoWind() const {
    return debugNoWind_;
}

void Engine::setDebugNoIce(bool enabled) {
    debugNoIce_ = enabled;
    bus_.setLightCrusaderNoIce(enabled);
}

bool Engine::isDebugNoIce() const {
    return debugNoIce_;
}

void Engine::setDebugOpenDoors(bool enabled) {
    debugOpenDoors_ = enabled;
    bus_.setLightCrusaderOpenDoors(enabled);
}

bool Engine::isDebugOpenDoors() const {
    return debugOpenDoors_;
}

void Engine::setDebugOneShot(bool enabled) {
    debugOneShot_ = enabled;
    bus_.setDebugOneShot(enabled);
}

bool Engine::isDebugOneShot() const {
    return debugOneShot_;
}

void Engine::debugUnlockAll() {
    if (!rom_.isLoaded()) {
        return;
    }
    achievements_.setCheatsActive(true);
    if (rom_.header().isSoleil) {
        bus_.applySoleilDebugUnlockAll();
    } else if (rom_.header().gameId == GameId::StoryOfThor) {
        bus_.applyThorDebugUnlockAll();
    } else if (rom_.header().gameId == GameId::LightCrusader) {
        bus_.applyLightCrusaderDebugUnlockAll();
    }
}

bool Engine::debugWarpRoom(int roomId) {
    if (!rom_.isLoaded()) {
        return false;
    }
    if (rom_.header().isSoleil) {
        return bus_.warpSoleilRoom(roomId);
    }
    if (rom_.header().gameId == GameId::StoryOfThor) {
        return bus_.warpThorRoom(roomId);
    }
    if (rom_.header().gameId == GameId::LightCrusader) {
        return bus_.warpLightCrusaderRoom(roomId);
    }
    return false;
}

int Engine::getDebugCurrentRoom() const {
    if (rom_.isLoaded()) {
        return bus_.getCurrentRoomId();
    }
    return -1;
}

std::vector<int> Engine::getDebugZoneIds() const {
    std::vector<int> out;
    if (!rom_.isLoaded()) {
        return out;
    }
    if (rom_.header().gameId == GameId::StoryOfThor) {
        const auto& zones = rom_.thorZones();
        out.reserve(zones.size());
        for (const auto& z : zones) {
            out.push_back(static_cast<int>(z.roomId));
        }
    } else if (rom_.header().gameId == GameId::LightCrusader) {
        const auto& rooms = rom_.lightCrusaderRooms();
        out.reserve(rooms.size());
        for (const auto& r : rooms) {
            out.push_back(static_cast<int>(r.roomId));
        }
    }
    return out;
}

std::vector<std::string> Engine::getDebugZoneLabels() const {
    std::vector<std::string> out;
    if (!rom_.isLoaded()) {
        return out;
    }
    if (rom_.header().gameId == GameId::StoryOfThor) {
        const auto& zones = rom_.thorZones();
        out.reserve(zones.size());
        for (const auto& z : zones) {
            char buf[64];
            std::snprintf(buf, sizeof(buf), "%02X-%02X — %s",
                          (z.roomId >> 8) & 0xFFU, z.roomId & 0xFFU, z.name.c_str());
            out.emplace_back(buf);
        }
    } else if (rom_.header().gameId == GameId::LightCrusader) {
        const auto& rooms = rom_.lightCrusaderRooms();
        out.reserve(rooms.size());
        for (const auto& r : rooms) {
            out.push_back(r.name);
        }
    }
    return out;
}

void Engine::importSram(const uint8_t* data, size_t size) {
    bus_.loadSram(data, size);
}

const std::array<uint8_t, 8192>& Engine::exportSram() const {
    return bus_.sram();
}

bool Engine::isSramDirty() const {
    return bus_.isSramDirty();
}

int Engine::getSramDirtySlotMask() const {
    return static_cast<int>(bus_.getSramDirtySlotMask());
}

void Engine::clearSramDirty() {
    bus_.clearSramDirty();
}

int Engine::getActiveNativeSaveSlot() const {
    return bus_.getActiveNativeSaveSlot();
}

int Engine::getOccupiedNativeSlotMask() const {
    return static_cast<int>(bus_.getOccupiedNativeSlotMask());
}

size_t Engine::drainAudioPcm(int16_t* outSamples, size_t maxSamples) {
    return audio_.drainPcm(outSamples, maxSamples);
}

void Engine::setBgmMuted(bool muted) {
    audio_.setMuteBgmChannels(muted);
}

bool Engine::isBgmMuted() const {
    return audio_.isMuteBgmChannels();
}

int Engine::getCurrentBgmId() const {
    return audio_.getBgmState().trackId;
}

int Engine::getBgmChangeSeq() const {
    return static_cast<int>(audio_.getBgmState().changeSeq);
}

bool Engine::isBgmPaused() const {
    return audio_.getBgmState().paused;
}

float Engine::getBgmFadeGain() const {
    return audio_.getBgmState().fadeGain;
}

int Engine::getInGameMenuHintMode() const {
    return rom_.isLoaded() ? vdp_.getInGameMenuHintMode() : 0;
}

uint64_t Engine::getHapticTelemetry() const {
    if (!rom_.isLoaded()) {
        return 0ULL;
    }
    return bus_.getHapticTelemetry(vdp_.getInGameMenuHintMode() != 0);
}

bool Engine::getAchievementTelemetry(int32_t out[16]) const {
    if (!rom_.isLoaded()) {
        for (int i = 0; i < 16; ++i) {
            out[i] = 0;
        }
        return false;
    }
    return bus_.getAchievementTelemetry(out, vdp_.getInGameMenuHintMode() != 0);
}

void Engine::resetAchievementsSession(int graceFrames) {
    achievements_.resetSession(graceFrames);
}

void Engine::markAchievementsCheatsTainted() {
    achievements_.setCheatsActive(true);
}

void Engine::setTaintedSramSlotMask(int mask) {
    achievements_.setTaintedSramSlotMask(static_cast<uint32_t>(mask));
}

void Engine::setUnlockedAchievementIds(const std::vector<int>& ids) {
    achievements_.setAlreadyUnlockedIds(ids);
}

std::vector<int> Engine::drainUnlockedAchievements() {
    return achievements_.drainNewlyUnlocked();
}

void Engine::debugTriggerBgm(int trackId) {
    if (!rom_.isLoaded()) {
        return;
    }
    if (rom_.header().isSoleil && trackId >= 1 && trackId <= 0xFF) {
        audio_.triggerSoleilBgmCommand(static_cast<uint8_t>(trackId));
    } else if (rom_.header().gameId == GameId::StoryOfThor && trackId >= 0x0100 && trackId <= 0x0121) {
        bus_.triggerThorBgmCommand(static_cast<uint16_t>(trackId));
    } else if (rom_.header().gameId == GameId::LightCrusader && trackId >= 0x81 && trackId <= 0xA0) {
        bus_.triggerLightCrusaderBgmCommand(static_cast<uint8_t>(trackId));
    }
}

void Engine::setAspectRatio(AspectRatioMode mode) {
    if (aspectMode_ == mode) {
        return;
    }
    aspectMode_ = mode;
    const bool h40 = rom_.isLoaded() ? vdp_.isH40() : true;
    frameConfig_ = getFrameConfig(mode, h40);
    resizeBuffer();
    updateRuntimePatches();
}

AspectRatioMode Engine::getAspectRatio() const {
    return aspectMode_;
}

FrameConfig Engine::getCurrentFrameConfig() const {
    return frameConfig_;
}

std::string Engine::getStatusSummary() const {
    const std::string resPart = std::string(frameConfig_.label) + " (" +
                                std::to_string(frameConfig_.internalWidth) + "x" +
                                std::to_string(frameConfig_.internalHeight) +
                                (rom_.isLoaded() && !vdp_.isH40() ? " H32" : "") + ")";
    if (rom_.isLoaded()) {
        if (rom_.header().gameId == GameId::LightCrusader) {
            const std::string diag = vdp_.lightCrusaderBossDiagLine();
            if (!diag.empty()) {
                return diag + " | " + resPart;
            }
        }
        const std::string padTag = rom_.header().hasSixButton ? " | 6-btn" : "";
        return rom_.summaryLine() + " | 60Hz" + padTag + " | " + resPart;
    }
    return "Sin ROM cargada | Aspecto: " + resPart + " | Pulsa 'Elegir ROM'";
}

void Engine::stepAndRender() {
    ++frameCounter_;
    if (rom_.isLoaded()) {
        runMegaDriveFrame();
        const bool cheatsActive = debugGodMode_ || debugDoubleJump_ || debugNoWind_ ||
                                  debugNoIce_ || debugOpenDoors_ || debugOneShot_;
        achievements_.setCheatsActive(cheatsActive);
        achievements_.tickFrame(rom_.header().gameId, bus_, vdp_, audio_);
    } else {
        frameConfig_ = getFrameConfig(aspectMode_, true);
        resizeBufferIfNeeded();
        renderDiagnosticPattern();
    }
}

void Engine::runMegaDriveFrame() {
    bool h40 = vdp_.isH40();
    frameConfig_ = getFrameConfig(aspectMode_, h40);
    resizeBufferIfNeeded();

    int w = frameConfig_.internalWidth;
    int h = frameConfig_.internalHeight;
    constexpr int totalLines = 262;
    constexpr double targetFps = 60.0;
    constexpr int kActiveCycles68k = 380;
    constexpr int kHBlankCycles68k = 108;
    constexpr int kLineCycles68k = kActiveCycles68k + kHBlankCycles68k;
    // Ciclos Z80 fraccionarios exactos por scanline para generar exactamente 44100 Hz sin deriva
    const double exactZ80PerLine = audio_.z80ClockHz() / (targetFps * static_cast<double>(totalLines));

    auto stepAudioLine = [&]() {
        z80CycleAccum_ += exactZ80PerLine;
        const int z80Step = static_cast<int>(z80CycleAccum_);
        z80CycleAccum_ -= static_cast<double>(z80Step);
        audio_.stepScanline(z80Step);
    };

    if (rom_.header().gameId == GameId::LightCrusader) {
        bus_.onLightCrusaderFrame();
        vdp_.setLightCrusaderMapScreenActive(bus_.isLightCrusaderMapScreenActive());
    }

    if (debugGodMode_) {
        if (rom_.header().isSoleil) {
            bus_.applySoleilGodModeFrame();
        } else if (rom_.header().gameId == GameId::StoryOfThor) {
            bus_.applyThorGodModeFrame();
        } else if (rom_.header().gameId == GameId::LightCrusader) {
            bus_.applyLightCrusaderGodModeFrame();
        }
    }

    vdp_.onFrameStart(framebuffer_.data(), w, h);

    // En The Story of Thor, desactivar Turbo 68K durante secuencias cinematicas/creditos finales
    // (!vdp_.isThorMapActive()) para preservar la sincronizacion exacta de descompresion y DMA
    // con VBlank (evita glitches de tiles en creditos). Soleil y gameplay de Thor 100% intactos.
    const bool allowOverclock =
        overclock68k_ && !(rom_.header().gameId == GameId::StoryOfThor && !vdp_.isThorMapActive());

    // Lineas activas visibles (0..223) + extension vertical real para 8:7 y 1:1
    for (int line = 0; line < 224; ++line) {
        bus_.onScanline();
        vdp_.setScanline(line);
        vdp_.setVBlank(false);
        vdp_.setHBlank(false);

        const bool ocLine = allowOverclock && !vdp_.isHIntEnabled();
        const int activeCycles = ocLine ? (kActiveCycles68k * 2) : kActiveCycles68k;
        const int hblankCycles = ocLine ? (kHBlankCycles68k * 2) : kHBlankCycles68k;

        cpu_.execute(activeCycles);

        if (line == 0) {
            const bool currentH40 = vdp_.isH40();
            if (currentH40 != h40) {
                h40 = currentH40;
                frameConfig_ = getFrameConfig(aspectMode_, h40);
                resizeBufferIfNeeded();
                w = frameConfig_.internalWidth;
                h = frameConfig_.internalHeight;
                vdp_.clearFramebuffer(framebuffer_.data(), w, h);
            }
            vdp_.prepareFrameMapContext();
            const int topExtra = (h - 224) / 2;
            for (int mdY = -topExtra; mdY < 0; ++mdY) {
                vdp_.renderScanline(mdY, framebuffer_.data(), w, h);
            }
        }

        vdp_.renderScanline(line, framebuffer_.data(), w, h);

        if (line == 223) {
            const int topExtra = (h - 224) / 2;
            const int bottomEnd = h - topExtra;
            for (int mdY = 224; mdY < bottomEnd; ++mdY) {
                vdp_.renderScanline(mdY, framebuffer_.data(), w, h);
            }
            if (debugGodMode_ && rom_.header().gameId == GameId::LightCrusader) {
                bus_.applyLightCrusaderGodModeFrame();
            }
        }

        vdp_.setHBlank(true);
        vdp_.onActiveScanlineEnd(line);
        cpu_.execute(hblankCycles);
        stepAudioLine();
    }

    // Inicio de VBlank (linea 224 -> V-Int 68000 nivel 6 + INT del Z80)
    bus_.onScanline();
    vdp_.setScanline(224);
    vdp_.setHBlank(false);
    vdp_.onVBlankStart();
    audio_.triggerVBlankInterrupt();
    cpu_.execute(allowOverclock ? (kLineCycles68k * 2) : kLineCycles68k);
    stepAudioLine();

    // Resto de lineas de VBlank (overclock 4x seguro sin efectos raster/H-Int)
    const int vblankLineCycles = allowOverclock ? (kLineCycles68k * 4) : kLineCycles68k;
    for (int line = 225; line < totalLines; ++line) {
        bus_.onScanline();
        vdp_.setScanline(line);
        cpu_.execute(vblankLineCycles);
        stepAudioLine();
    }
}

const uint8_t* Engine::getFramebufferRgba() const {
    return framebuffer_.data();
}

int Engine::getFrameWidth() const {
    return frameConfig_.internalWidth;
}

int Engine::getFrameHeight() const {
    return frameConfig_.internalHeight;
}

void Engine::resizeBuffer() {
    const size_t byteCount = static_cast<size_t>(frameConfig_.internalWidth) *
                             static_cast<size_t>(frameConfig_.internalHeight) * 4U;
    framebuffer_.assign(byteCount, 0);
}

void Engine::resizeBufferIfNeeded() {
    const size_t byteCount = static_cast<size_t>(frameConfig_.internalWidth) *
                             static_cast<size_t>(frameConfig_.internalHeight) * 4U;
    if (framebuffer_.size() != byteCount) {
        framebuffer_.assign(byteCount, 0);
    }
}

void Engine::putPixel(int x, int y, uint8_t r, uint8_t g, uint8_t b, uint8_t a) {
    if (x < 0 || x >= frameConfig_.internalWidth || y < 0 || y >= frameConfig_.internalHeight) {
        return;
    }
    const size_t idx = (static_cast<size_t>(y) * static_cast<size_t>(frameConfig_.internalWidth) +
                        static_cast<size_t>(x)) * 4U;
    framebuffer_[idx + 0] = r;
    framebuffer_[idx + 1] = g;
    framebuffer_[idx + 2] = b;
    framebuffer_[idx + 3] = a;
}

void Engine::renderDiagnosticPattern() {
    const int w = frameConfig_.internalWidth;
    const int h = frameConfig_.internalHeight;
    const int centerX = w / 2;
    const int centerY = h / 2;

    const int classicHalfW = 160;
    const int classicLeft = centerX - classicHalfW;
    const int classicRight = centerX + classicHalfW;
    const int classicHalfH = 112;
    const int classicTop = centerY - classicHalfH;
    const int classicBottom = centerY + classicHalfH;

    const float internalAspect = static_cast<float>(w) / static_cast<float>(h);
    const float pixelAspectX = frameConfig_.displayAspectRatio / internalAspect;

    const int scanBarX = static_cast<int>((frameCounter_ * 2ULL) % static_cast<uint64_t>(w));

    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const bool isTileEdge = (x % 8 == 0) || (y % 8 == 0);
            const bool isExtraArea =
                ((w > 320) && (x < classicLeft || x >= classicRight)) ||
                ((h > 224) && (y < classicTop || y >= classicBottom));

            uint8_t r = 18;
            uint8_t g = 24;
            uint8_t b = 48;

            if (isExtraArea) {
                r = isTileEdge ? 32 : 16;
                g = isTileEdge ? 92 : 52;
                b = isTileEdge ? 104 : 64;
            } else if (isTileEdge) {
                r = 34;
                g = 46;
                b = 84;
            }

            if (x == 0 || x == w - 1 || y == 0 || y == h - 1) {
                r = 250;
                g = 204;
                b = 21;
            } else if ((w > 320 && (x == classicLeft || x == classicRight - 1)) ||
                       (h > 224 && (y == classicTop || y == classicBottom - 1))) {
                r = 56;
                g = 189;
                b = 248;
            }

            const int barDist = std::abs(x - scanBarX);
            if (barDist < 6 && y > 16 && y < h - 16) {
                const int boost = (6 - barDist) * 14;
                r = static_cast<uint8_t>(std::min(255, static_cast<int>(r) + boost));
                g = static_cast<uint8_t>(std::min(255, static_cast<int>(g) + boost));
                b = static_cast<uint8_t>(std::min(255, static_cast<int>(b) + boost / 2));
            }

            const float dx = static_cast<float>(x - centerX) * pixelAspectX;
            const float dy = static_cast<float>(y - centerY);
            const float dist = std::sqrt(dx * dx + dy * dy);
            if (dist >= 54.0f && dist <= 57.0f) {
                r = 255;
                g = 255;
                b = 255;
            } else if (dist >= 24.0f && dist <= 26.5f) {
                r = 251;
                g = 146;
                b = 60;
            }

            if ((x == centerX && std::abs(y - centerY) < 12) ||
                (y == centerY && std::abs(x - centerX) < 12)) {
                r = 250;
                g = 204;
                b = 21;
            }

            putPixel(x, y, r, g, b, 255);
        }
    }

    const uint8_t swatches[6][3] = {
        {224, 32, 32},
        {224, 160, 32},
        {32, 192, 64},
        {32, 192, 224},
        {64, 96, 224},
        {192, 64, 224}
    };
    const int barY0 = h - 18;
    const int barY1 = h - 8;
    const int swatchW = 14;
    const int totalW = swatchW * 6;
    const int startX = (w - totalW) / 2;

    for (int i = 0; i < 6; ++i) {
        for (int y = barY0; y < barY1; ++y) {
            for (int x = startX + i * swatchW; x < startX + (i + 1) * swatchW - 2; ++x) {
                putPixel(x, y, swatches[i][0], swatches[i][1], swatches[i][2], 255);
            }
        }
    }
}

namespace {

constexpr char kStateMagic[8] = {'S', 'L', 'L', 'S', 'T', 'A', 'T', 'E'};
constexpr uint32_t kStateVersion = 1U;
constexpr size_t kStateHeaderBytes = 24U; // 8 magic + 4 version + 4 gameId + 2 checksum + 2 reserved + 4 fnv1a

uint32_t computeFnv1a32(const uint8_t* data, size_t size) {
    uint32_t h = 2166136261U;
    for (size_t i = 0; i < size; ++i) {
        h ^= data[i];
        h *= 16777619U;
    }
    return h;
}

} // namespace

std::vector<uint8_t> Engine::saveState() const {
    if (!rom_.isLoaded()) {
        return {};
    }

    std::vector<uint8_t> payload;
    payload.reserve(160U * 1024U);
    StateWriter pw(payload);

    pw.writeU64(frameCounter_);
    pw.writeDouble(z80CycleAccum_);
    bus_.saveState(pw);
    vdp_.saveState(pw);
    audio_.saveState(pw);
    cpu_.saveState(pw);

    const uint32_t hash = computeFnv1a32(payload.data(), payload.size());

    std::vector<uint8_t> out;
    out.reserve(kStateHeaderBytes + payload.size());
    StateWriter hw(out);
    hw.writeBytes(kStateMagic, sizeof(kStateMagic));
    hw.writeU32(kStateVersion);
    hw.writeU32(static_cast<uint32_t>(rom_.header().gameId));
    hw.writeU16(rom_.header().headerChecksum);
    hw.writeU16(0U);
    hw.writeU32(hash);
    hw.writeBytes(payload.data(), payload.size());
    return out;
}

bool Engine::loadState(const uint8_t* data, size_t size) {
    if (!rom_.isLoaded() || data == nullptr || size <= kStateHeaderBytes) {
        return false;
    }

    StateReader hr(data, kStateHeaderBytes);
    char magic[8]{};
    uint32_t version = 0U;
    uint32_t gameId = 0U;
    uint16_t romChecksum = 0U;
    uint16_t reserved = 0U;
    uint32_t expectedHash = 0U;

    if (!hr.readBytes(magic, sizeof(magic)) ||
        std::memcmp(magic, kStateMagic, sizeof(kStateMagic)) != 0 ||
        !hr.readU32(version) || version != kStateVersion ||
        !hr.readU32(gameId) || gameId != static_cast<uint32_t>(rom_.header().gameId) ||
        !hr.readU16(romChecksum) || romChecksum != rom_.header().headerChecksum ||
        !hr.readU16(reserved) ||
        !hr.readU32(expectedHash)) {
        return false;
    }

    const uint8_t* payloadPtr = data + kStateHeaderBytes;
    const size_t payloadSize = size - kStateHeaderBytes;
    if (computeFnv1a32(payloadPtr, payloadSize) != expectedHash) {
        return false;
    }

    StateReader pr(payloadPtr, payloadSize);
    uint64_t savedFrameCounter = 0U;
    double savedZ80Accum = 0.0;
    if (!pr.readU64(savedFrameCounter) || !pr.readDouble(savedZ80Accum)) {
        return false;
    }
    if (!bus_.loadState(pr)) return false;
    if (!vdp_.loadState(pr)) return false;
    if (!audio_.loadState(pr)) return false;
    if (!cpu_.loadState(pr)) return false;

    frameCounter_ = savedFrameCounter;
    z80CycleAccum_ = savedZ80Accum;

    // Re-sincronizar parches de resolucion actual y flags activos del motor
    achievements_.resetSession(90);
    updateRuntimePatches();
    bus_.setLightCrusaderGodMode(debugGodMode_);
    bus_.setLightCrusaderDoubleJump(debugDoubleJump_);
    bus_.setLightCrusaderNoWind(debugNoWind_);
    bus_.setLightCrusaderNoIce(debugNoIce_);
    bus_.setLightCrusaderOpenDoors(debugOpenDoors_);
    bus_.setDebugOneShot(debugOneShot_);
    resizeBufferIfNeeded();
    return true;
}

} // namespace soleil
