#include "soleil/memory_bus.h"

#include "soleil/audio.h"
#include "soleil/state_stream.h"

#include <algorithm>
#include <cstdlib>

namespace soleil {

MemoryBus::MemoryBus() {
    sram_.fill(0xFF);
    reset(false);
}

void MemoryBus::refreshRomCache() {
    if (rom_ != nullptr && rom_->isLoaded()) {
        const RomHeader& h = rom_->header();
        romData_ = rom_->bytes().data();
        romSize_ = rom_->bytes().size();
        romLoaded_ = (romData_ != nullptr && romSize_ > 0U);
        romHasSram_ = h.hasSram;
        romIsPal_ = h.isPal;
        romIsSoleil_ = h.isSoleil;
        romGameId_ = h.gameId;
        // En Light Crusader los botones X/Y/Z se leen via registro virtual $A130E8 para accesos directos
        // (Mapa/Inventario/Magia) sin interferir con el sondeo 3-botones interno del juego.
        pad1SixButtonMode_ = h.hasSixButton && (h.gameId != GameId::LightCrusader);
        sramStart_ = h.sramStart;
        sramEnd_ = h.sramEnd;
    } else {
        romData_ = nullptr;
        romSize_ = 0;
        romLoaded_ = false;
        romHasSram_ = false;
        romIsPal_ = true;
        romIsSoleil_ = false;
        romGameId_ = GameId::Unknown;
        pad1SixButtonMode_ = false;
        sramStart_ = 0;
        sramEnd_ = 0;
    }
}

void MemoryBus::attachRom(const RomImage* rom) {
    rom_ = rom;
    refreshRomCache();
}

void MemoryBus::attachVdp(Vdp* vdp) {
    vdp_ = vdp;
}

void MemoryBus::attachAudio(AudioSubsystem* audio) {
    audio_ = audio;
}

void MemoryBus::reset(bool clearSram) {
    refreshRomCache();
    workRam_.fill(0);
    if (clearSram) {
        if (romGameId_ == GameId::LightCrusader) {
            // Pre-inicializar SRAM limpia valida de Light Crusader (ceros + firma "TREASURE" + idioma Español)
            // para evitar la pantalla nativa "SRAM inicializada. PULSA START" en el primer arranque.
            sram_.fill(0x00);
            static constexpr char kLcSig[8] = {'T', 'R', 'E', 'A', 'S', 'U', 'R', 'E'};
            std::copy_n(kLcSig, 8U, sram_.begin() + 0x0FC1U);
            sram_[0x0FC9U] = 0x03U; // 3 = ESPANOL
        } else {
            sram_.fill(0xFF);
        }
        sramDirty_ = false;
        sramDirtySlotMask_ = 0;
    }
    // Cartuchos <= 2 MB (Soleil, Light Crusader): SRAM en 0x200000 no solapa con ROM.
    // Cartuchos > 2 MB (The Story of Thor, 3 MB): el tercer megabyte de ROM ocupa 0x200000..0x2FFFFF,
    // por lo que la SRAM debe arrancar desactivada hasta que el juego escriba en $A130F1.
    sramEnabled_ = (romSize_ <= 0x200000U);
    sramWritable_ = true;
    tmssRegister_ = 0;

    // En arranque en frio los registros de control I/O ($A10008-$A1000D) deben ser 0x00
    // para que Soleil ejecute la inicializacion completa del sistema.
    ioData1_ = 0x7F;
    ioData2_ = 0x7F;
    ioDataExt_ = 0x7F;
    ioCtrl1_ = 0x00;
    ioCtrl2_ = 0x00;
    ioCtrlExt_ = 0x00;
    pad1Buttons_ = 0;
    pad1ThCounter_ = 0;
    pad1IdleLines_ = 0;
    thorWarpPending_ = false;
    thorPendingBgmCmd_ = 0U;
    thorSoundCmdHi_ = 0U;
    thorExtSat_.fill(0);
    lightCrusaderGodMode_ = false;
    lightCrusaderDoubleJump_ = false;
    lightCrusaderNoWind_ = false;
    lightCrusaderNoIce_ = false;
    lightCrusaderOpenDoors_ = false;
    debugOneShot_ = false;
    lcDoubleJumpUsed_ = false;
    lcMapScreenLatch_ = 0;
    lcMenuTarget_ = 0;
    lcXyzPressed_ = 0;
    lcXyzLatched_ = 0;
    lcPrevXyzBits_ = 0;
    godModeDamageSeq_ = 0U;
    thorGodSpSeq_ = 0U;
    lcGodMagicSeq_ = 0U;
    enemyHitSeq_ = 0U;
}

void MemoryBus::setPad1State(uint16_t buttonsMask) {
    pad1Buttons_ = buttonsMask;
    if (romGameId_ == GameId::LightCrusader) {
        const uint16_t xyzNow = static_cast<uint16_t>(buttonsMask & 0x0700U);
        const uint16_t newlyPressed = static_cast<uint16_t>(xyzNow & ~lcPrevXyzBits_);
        lcPrevXyzBits_ = xyzNow;
        if ((newlyPressed & 0x0400U) != 0U) {
            lcXyzLatched_ = 1U; // X -> Mapa
        } else if ((newlyPressed & 0x0200U) != 0U) {
            lcXyzLatched_ = 2U; // Y -> Inventario
        } else if ((newlyPressed & 0x0100U) != 0U) {
            lcXyzLatched_ = 3U; // Z -> Magia
        }
    }
}

void MemoryBus::onScanline() {
    if (pad1ThCounter_ != 0U) {
        if (++pad1IdleLines_ >= 18U) {
            pad1ThCounter_ = 0;
            pad1IdleLines_ = 0;
        }
    }
}

void MemoryBus::applySoleilGodModeFrame() {
    if (!romIsSoleil_) {
        return;
    }
    // Actuar solo con partida iniciada (Max HP >= 8) para no interferir en pantallas de titulo
    const uint16_t maxHp = readWramWord(0xFE60U);
    if (maxHp < 8U || maxHp > 0x0040U) {
        return;
    }
    const uint16_t curHp = readWramWord(0xFE62U);
    if (curHp < maxHp) {
        ++godModeDamageSeq_;
        writeWramWord(0xFE62U, maxHp);
    }
    const int16_t hpDelta = static_cast<int16_t>(readWramWord(0xB100U));
    if (hpDelta < 0) {
        ++godModeDamageSeq_;
        writeWramWord(0xB100U, 0x0000U);
    }
}

void MemoryBus::applySoleilDebugUnlockAll() {
    if (!romIsSoleil_) {
        return;
    }
    // 8 manzanas completas (tope legal 0x0040 en 0x0058BC), 9999 Malis y los 15 animales reales
    // (bits 5..19) mas los 3 botones de menu (bits 0..2: SAVE, TAKE OFF A/B), dejando a 0 los
    // bits 3 y 4 (iconos secretos de depuracion de los programadores originales: Mano y Ojo).
    writeWramWord(0xFE60U, 0x0040U);
    writeWramWord(0xFE62U, 0x0040U);
    writeWramWord(0xFE66U, 9999U);
    writeWramWord(0xFE6AU, 0x000FU);
    writeWramWord(0xFE6CU, 0xFFE7U);
    writeWramWord(0xFE6EU, 0x000FU);
    writeWramWord(0xFE70U, 0xFFE7U);
}

bool MemoryBus::warpSoleilRoom(int roomId) {
    if (!romIsSoleil_) {
        return false;
    }
    // Accesos directos Debug con todos los triggers/flags/entradas necesarios listos para probar:
    if (roomId == 0x10019) {
        // Pueblo de Iris — Chica junto a casa de Ciro (sin entender humanos: flag 0x7D=0, 0x42=0)
        workRam_[0xC50FU] &= static_cast<uint8_t>(~0x20U); // flag 0x7D = 0
        workRam_[0xC508U] &= static_cast<uint8_t>(~0x04U); // flag 0x42 = 0 (Ciro 1.er dialogo)
        writeWramWord(0xFE76U, 0x0019U);
        writeWramWord(0xFE78U, 0x0003U); // Entrada 3: justo delante de la casa de Ciro y la chica
        writeWramWord(0xA4D6U, 0x0001U);
        return true;
    }
    if (roomId == 0x10041) {
        // Jefe Patoso / Marionetas (Presente 0x41, entrada 0x0B junto a la arena)
        workRam_[0xC506U] &= static_cast<uint8_t>(~0x02U); // flag 0x31 = 0 (Patoso vivo)
        workRam_[0xC51AU] &= static_cast<uint8_t>(~0x08U); // flag 0xD3 = 0 (Maestro Marioneta vivo)
        workRam_[0xC519U] &= static_cast<uint8_t>(~0x80U); // flag 0xCF = 0 (Presente)
        workRam_[0xC53FU] &= static_cast<uint8_t>(~0x80U); // reset bloqueo camara Patoso
        writeWramWord(0xFE76U, 0x0041U);
        writeWramWord(0xFE78U, 0x000BU); // Entrada 11: puerta de ladrillo de la arena de Patoso
        writeWramWord(0xA4D6U, 0x0001U);
        return true;
    }
    if (roomId == 0x10074) {
        // Jefe Patoso / Marionetas (Pasado 0x74, entrada 0x0B junto a la arena)
        workRam_[0xC506U] &= static_cast<uint8_t>(~0x02U); // flag 0x31 = 0 (Patoso vivo)
        workRam_[0xC51AU] &= static_cast<uint8_t>(~0x08U); // flag 0xD3 = 0 (Maestro Marioneta vivo)
        workRam_[0xC519U] |= 0x80U;                        // flag 0xCF = 1 (Pasado)
        workRam_[0xC51AU] &= static_cast<uint8_t>(~0x80U); // flag 0xD7 = 0 (Pasado activo)
        workRam_[0xC53FU] &= static_cast<uint8_t>(~0x80U); // reset bloqueo camara Patoso
        writeWramWord(0xFE76U, 0x0074U);
        writeWramWord(0xFE78U, 0x000BU);
        writeWramWord(0xA4D6U, 0x0001U);
        return true;
    }
    if (roomId == 0x10042) {
        // Jefe Maestro Marioneta (Presente 0x42)
        workRam_[0xC51AU] &= static_cast<uint8_t>(~0x08U); // flag 0xD3 = 0 (jefe vivo)
        workRam_[0xC519U] &= static_cast<uint8_t>(~0x80U); // flag 0xCF = 0 (Presente)
        writeWramWord(0xFE76U, 0x0042U);
        writeWramWord(0xFE78U, 0x0000U);
        writeWramWord(0xA4D6U, 0x0001U);
        return true;
    }
    if (roomId == 0x10075) {
        // Jefe Maestro Marioneta (Pasado 0x75)
        workRam_[0xC51AU] &= static_cast<uint8_t>(~0x08U); // flag 0xD3 = 0 (jefe vivo)
        workRam_[0xC519U] |= 0x80U;                        // flag 0xCF = 1 (Pasado)
        workRam_[0xC51AU] &= static_cast<uint8_t>(~0x80U); // flag 0xD7 = 0 (Pasado activo)
        writeWramWord(0xFE76U, 0x0075U);
        writeWramWord(0xFE78U, 0x0000U);
        writeWramWord(0xA4D6U, 0x0001U);
        return true;
    }
    if (roomId < 0 || roomId > 0x8C) {
        return false;
    }
    // Mecanismo oficial de transicion de sala de Soleil (0x006C0E..0x006C1E):
    // $FFFE76 = ID de sala, $FFFE78 = entrada 0, $FFAC02 = 0 fuerza recarga de BGM, $FFA4D6 = 1 dispara carga limpia.
    writeWramWord(0xAC02U, 0x0000U);
    writeWramWord(0xFE76U, static_cast<uint16_t>(roomId));
    writeWramWord(0xFE78U, 0x0000U);
    writeWramWord(0xA4D6U, 0x0001U);
    return true;
}

int MemoryBus::getSoleilCurrentRoomId() const {
    if (!romIsSoleil_) {
        return -1;
    }
    return static_cast<int>(readWramWord(0xFE76U));
}

void MemoryBus::setThorCameraPadding(int padX, int padY) {
    thorCamPadX_ = static_cast<uint16_t>(std::clamp(padX, 0, 128));
    thorCamPadY_ = static_cast<uint16_t>(std::clamp(padY, 0, 96));
}

void MemoryBus::applyThorGodModeFrame() {
    if (romGameId_ != GameId::StoryOfThor) {
        return;
    }
    const uint16_t state = readWramWord(0x10AEU);
    if (state != 0x0008U && state != 0x000CU) {
        return;
    }
    // Actuar solo con partida iniciada (Max HP valido en $FF1A70)
    const uint16_t maxHp = readWramWord(0x1A70U);
    if (maxHp >= 0x0040U && maxHp <= 0x03E7U) {
        if (readWramWord(0x1A72U) < maxHp) {
            ++godModeDamageSeq_;
            writeWramWord(0x1A72U, maxHp);
        }
    }
    const uint16_t maxSp = readWramWord(0x1A74U);
    if (maxSp >= 0x0020U && maxSp <= 0x03E7U) {
        const uint16_t curSp = readWramWord(0x1A76U);
        if (curSp < maxSp) {
            if ((maxSp - curSp) >= 3U) {
                ++thorGodSpSeq_;
            }
            writeWramWord(0x1A76U, maxSp);
        }
    }
}

void MemoryBus::applyThorDebugUnlockAll() {
    if (romGameId_ != GameId::StoryOfThor) {
        return;
    }
    // Preset oficial de desarrollo de The Story of Thor (0x001450..0x00150E):
    // Vida/Espiritu al maximo legal, 7 armas con usos infinitos (0xFE), 16 objetos,
    // gemas/llaves al maximo y los 4 espiritus (Dytto, Efreet, Shade, Bow) + bit 7 Debug Area Select.
    writeWramWord(0x1A70U, 0x0116U); // Max HP
    writeWramWord(0x1A72U, 0x0116U); // Cur HP
    writeWramWord(0x1A74U, 0x0104U); // Max SP
    writeWramWord(0x1A76U, 0x0104U); // Cur SP

    static constexpr uint16_t kWeapons[7] = {
        0x05FEU, 0x07FEU, 0x08FEU, 0x0CFEU, 0x09FEU, 0x0AFEU, 0x0BFEU
    };
    for (int i = 0; i < 7; ++i) {
        writeWramWord(static_cast<uint16_t>(0x0D82U + i * 2), kWeapons[i]);
    }
    for (int i = 0; i < 15; ++i) {
        workRam_[static_cast<uint16_t>(0x0D90U + i * 2)] = static_cast<uint8_t>(0x1AU + i);
    }
    workRam_[0x0DAEU] = 0x2AU;
    workRam_[0x0DB6U] = 0x0FU;
    workRam_[0x0DB7U] = 0x0FU;
    workRam_[0x0DB8U] = 0x0FU;
    workRam_[0x0DB9U] = 0x0FU;
    workRam_[0x0DBAU] = 0x0FU;
    workRam_[0x0D7AU] = 0x8FU; // 4 espiritus (0x0F) + Area Select oficial (0x80)
}

bool MemoryBus::warpThorRoom(int roomId) {
    if (romGameId_ != GameId::StoryOfThor || rom_ == nullptr || !rom_->isLoaded()) {
        return false;
    }
    const uint16_t state = readWramWord(0x10AEU);
    if ((state != 0x0008U && state != 0x000CU) || workRam_[0x1996U] != 0U || readWramWord(0x1A70U) == 0U) {
        return false;
    }
    if (roomId == 0x10A00) {
        // Acceso directo Debug al Jefe Golem II (Rock Monster II) en 0A-00:
        // El script de objetos de 0A-00 (0x04C6D8..0x04C736) exige que los 11 flags de area
        // 0x23..0x2D en $FF0E1C esten a 1 y el flag 0x35 (derrotado) este a 0; de lo contrario
        // salta a 0x04C816 y genera las 3 gargolas. Fijar $FF0E40=0x0A evita que 0x00CA5E
        // limpie $FF0E1C al cambiar de area, mientras $FF0E41=0xFF fuerza la recarga de 0A-00.
        workRam_[0x0E40U] = 0x0AU;
        workRam_[0x0E41U] = 0xFFU;
        workRam_[0x0E20U] |= 0xF8U; // flags 0x23..0x27 = 1
        workRam_[0x0E21U] |= 0x3FU; // flags 0x28..0x2D = 1
        workRam_[0x0E22U] &= static_cast<uint8_t>(~0x20U); // flag 0x35 = 0 (jefe vivo)
        thorWarpRoomId_ = 0x0A00U;
        thorWarpSpawnX_ = 256U;
        thorWarpSpawnY_ = 208U;
        thorWarpPending_ = true;
        return true;
    }
    if (roomId == 0x10A0C) {
        // Acceso directo Debug al pasillo superior de 0A-0C (coordenadas oficiales al entrar desde 0A-0B)
        thorWarpRoomId_ = 0x0A0CU;
        thorWarpSpawnX_ = 952U;
        thorWarpSpawnY_ = 232U;
        thorWarpPending_ = true;
        return true;
    }
    if (roomId == 0x10C00) {
        // Acceso directo Debug al evento de rocas cayendo en 0C-00 (Territorio del Mal):
        // En el script 0x04E794, 12 00 01 01 00 91 00 22 salta a 0x04E7C6 (las 6 rocas en
        // x=298..456, y=166..221, z=224, seguidas de 0F 00 00 91) cuando el flag global 0x91
        // ($FF0DCE bit 1) esta a 0. Limpiarlo a 0 y spawnear en (376, 176) dispara el evento al instante.
        workRam_[0x0DCEU] &= static_cast<uint8_t>(~0x02U); // flag global 0x91 = 0 (evento rocas pendiente)
        writeWramWord(0x16F2U, 0xFFFFU);
        thorWarpRoomId_ = 0x0C00U;
        thorWarpSpawnX_ = 376U;
        thorWarpSpawnY_ = 176U;
        thorWarpPending_ = true;
        return true;
    }
    RomImage::ThorZoneEntry entry{};
    if (!rom_->findThorZone(roomId, entry)) {
        return false;
    }
    // Forzar recarga de BGM de la sala destino tras teletransporte Debug
    writeWramWord(0x16F2U, 0xFFFFU);
    thorWarpRoomId_ = entry.roomId;
    thorWarpSpawnX_ = entry.spawnX;
    thorWarpSpawnY_ = entry.spawnY;
    thorWarpPending_ = true;
    return true;
}

void MemoryBus::triggerThorBgmCommand(uint16_t cmd) {
    if (romGameId_ == GameId::StoryOfThor) {
        thorPendingBgmCmd_ = cmd;
    }
}

int MemoryBus::getThorCurrentRoomId() const {
    if (romGameId_ != GameId::StoryOfThor) {
        return -1;
    }
    const uint16_t state = readWramWord(0x10AEU);
    if ((state != 0x0008U && state != 0x000CU) || readWramWord(0x1A70U) == 0U) {
        return -1;
    }
    return static_cast<int>(readWramWord(0x0E40U));
}

void MemoryBus::setLightCrusaderGodMode(bool enabled) {
    lightCrusaderGodMode_ = enabled;
}

void MemoryBus::setLightCrusaderDoubleJump(bool enabled) {
    lightCrusaderDoubleJump_ = enabled;
    if (!enabled) {
        lcDoubleJumpUsed_ = false;
    }
}

void MemoryBus::setLightCrusaderNoWind(bool enabled) {
    lightCrusaderNoWind_ = enabled;
}

void MemoryBus::setLightCrusaderNoIce(bool enabled) {
    lightCrusaderNoIce_ = enabled;
}

void MemoryBus::setLightCrusaderOpenDoors(bool enabled) {
    lightCrusaderOpenDoors_ = enabled;
}

void MemoryBus::setDebugOneShot(bool enabled) {
    debugOneShot_ = enabled;
}

bool MemoryBus::isLightCrusaderMapScreenActive() const {
    return romGameId_ == GameId::LightCrusader && lcMapScreenLatch_ > 0U;
}

void MemoryBus::onLightCrusaderFrame() {
    if (romGameId_ != GameId::LightCrusader) {
        return;
    }
    if (lcMapScreenLatch_ > 0U) {
        --lcMapScreenLatch_;
    }
    lcXyzPressed_ = lcXyzLatched_;
    lcXyzLatched_ = 0U;

    // Restablecer el doble salto en cuanto Sir David toque suelo o cambie de sala/estado
    if (lcDoubleJumpUsed_) {
        const uint16_t mainMode = readWramWord(0xEA04U);
        const uint16_t subState = readWramWord(0xEA06U);
        if ((mainMode != 0x001CU && mainMode != 0x0020U) || subState != 0x0012U) {
            lcDoubleJumpUsed_ = false;
        } else {
            const uint16_t entPtr = readWramWord(0xE88AU);
            if (entPtr >= 0xD000U && entPtr <= 0xE7C0U && (entPtr & 1U) == 0U) {
                const uint16_t flags = readWramWord(static_cast<uint16_t>(entPtr + 0x06U));
                const int16_t velZHi = static_cast<int16_t>(readWramWord(static_cast<uint16_t>(entPtr + 0x30U)));
                if ((flags & 0x0800U) != 0U && velZHi <= 0) {
                    lcDoubleJumpUsed_ = false;
                }
            }
        }
    }
}

void MemoryBus::applyLightCrusaderGodModeFrame() {
    if (romGameId_ != GameId::LightCrusader || rom_ == nullptr || !rom_->isLoaded()) {
        return;
    }
    const uint16_t mainMode = readWramWord(0xEA04U);
    if (mainMode != 0x001CU && mainMode != 0x0020U) {
        return;
    }

    const uint16_t maxHp = static_cast<uint16_t>(
        std::max<int>(100, static_cast<int>(workRam_[0xEB00U]) * 10));

    // Punteros directos oficiales de Light Crusader a la entidad activa de Sir David:
    //   $FFAA0A (leido por el HUD en 0x02300A para dibujar VIDA JUGADOR)
    //   $FFE88C / $FFE88A (escritos en 0x00E322 / 0x00E2E2 / 0x01AEDE)
    bool healedDirect = false;
    auto healEntityPtr = [&](uint16_t entPtr) {
        if (entPtr < 0xD000U || entPtr > 0xE7C0U || (entPtr & 1U) != 0U) {
            return;
        }
        const uint16_t hdr = readWramWord(entPtr);
        if ((hdr & 0x8000U) == 0U) {
            return;
        }
        if (readWramWord(static_cast<uint16_t>(entPtr + 0x38U)) < maxHp) {
            ++godModeDamageSeq_;
            writeWramWord(static_cast<uint16_t>(entPtr + 0x38U), maxHp);
        }
        healedDirect = true;
    };

    healEntityPtr(readWramWord(0xAA0AU));
    healEntityPtr(readWramWord(0xE88CU));
    healEntityPtr(readWramWord(0xE88AU));

    if (!healedDirect) {
        // Respaldo: recorrido de la lista de entidades en $FFD000 (0x0043A2)
        uint32_t entAddr = 0xD000U;
        for (int iter = 0; iter < 128 && entAddr <= 0xE7C0U; ++iter) {
            const uint16_t hdr = readWramWord(static_cast<uint16_t>(entAddr));
            if ((hdr & 0x8000U) != 0U) {
                const uint32_t descPtr =
                    (static_cast<uint32_t>(readWramWord(static_cast<uint16_t>(entAddr + 2U))) << 16) |
                    static_cast<uint32_t>(readWramWord(static_cast<uint16_t>(entAddr + 4U)));
                if (descPtr > 0U && descPtr < romSize_ && rom_->read8(descPtr) == 0x00U) {
                    if (readWramWord(static_cast<uint16_t>(entAddr + 0x38U)) < maxHp) {
                        writeWramWord(static_cast<uint16_t>(entAddr + 0x38U), maxHp);
                    }
                    break;
                }
            }
            const uint16_t step = ((hdr & 0x8000U) != 0U) ? static_cast<uint16_t>(hdr & 0x1FFFU) : hdr;
            if (step == 0U || (step & 1U) != 0U) {
                break;
            }
            entAddr += step;
        }
    }

    if (readWramWord(0xF010U) < maxHp) {
        writeWramWord(0xF010U, maxHp);
    }

    // Mantener llenos los elementos magicos ya desbloqueados ($FFF130..$FFF133)
    for (uint16_t addr = 0xF130U; addr <= 0xF133U; ++addr) {
        if (workRam_[addr] > 0U && workRam_[addr] < 99U) {
            ++lcGodMagicSeq_;
            workRam_[addr] = 99U;
        }
    }
}

void MemoryBus::applyLightCrusaderDebugUnlockAll() {
    if (romGameId_ != GameId::LightCrusader || rom_ == nullptr || !rom_->isLoaded()) {
        return;
    }
    const uint16_t mainMode = readWramWord(0xEA04U);
    if (mainMode != 0x001CU && mainMode != 0x0020U) {
        return;
    }

    // Vida maxima (99 * 10 = 990 HP), 9999 oro, 99 de los 4 elementos magicos (Tierra, Agua, Fuego, Aire)
    // y todo el equipo oficial (8 espadas, 5 armaduras, 5 guanteletes, 3 accesorios en $FFF134..$FFF137).
    workRam_[0xEB00U] = 99U;
    writeWramWord(0xF028U, 9999U);
    workRam_[0xF130U] = 99U;
    workRam_[0xF131U] = 99U;
    workRam_[0xF132U] = 99U;
    workRam_[0xF133U] = 99U;
    workRam_[0xF134U] = 0xFFU; // 8 espadas
    workRam_[0xF135U] = 0x1FU; // 5 armaduras
    workRam_[0xF136U] = 0x1FU; // 5 guanteletes
    workRam_[0xF137U] = 0x07U; // 3 especiales

    // Rellenar tambien la vida activa de Sir David al instante
    applyLightCrusaderGodModeFrame();
}

bool MemoryBus::warpLightCrusaderRoom(int roomId) {
    if (romGameId_ != GameId::LightCrusader || rom_ == nullptr || !rom_->isLoaded()) {
        return false;
    }
    const uint16_t mainMode = readWramWord(0xEA04U);
    if (mainMode != 0x001CU && mainMode != 0x0020U) {
        return false;
    }
    const int baseRoomId = roomId & 0xFFFF;
    RomImage::LightCrusaderRoomEntry roomEntry{};
    if (!rom_->findLightCrusaderRoom(baseRoomId, roomEntry)) {
        return false;
    }

    // Mecanismo oficial del selector Debug ROOM de Light Crusader (0x027A68 + 0x003B18 -> 0x003598):
    // $FFF016 = (planta << 8) | sala, $FFEB30/$FFEB32 = (isoX, isoY) de la puerta de entrada de la sala
    // (leido por 0x007326 al generar a Sir David).
    // Fijar $FFEFE0 = 0xFFFF y $FFEFEA = 0 fuerza a 0x007014/0x0035B4 a recargar siempre el tileset
    // de VRAM de la planta destino (incluida Ciudad P0, cuyo ID de tileset es 0), y limpiar $FFC766 /
    // $FFE882 desactiva cualquier H-Int de jefe de la sala saliente.
    writeWramWord(0xF016U, static_cast<uint16_t>(baseRoomId));
    writeWramWord(0xEB30U, roomEntry.spawnX);
    writeWramWord(0xEB32U, roomEntry.spawnY);
    writeWramWord(0xEFE0U, 0xFFFFU);
    workRam_[0xEFE8U] = 0x00U;
    workRam_[0xEFEAU] = 0x00U;
    workRam_[0xEC0FU] = 0x00U;
    writeWramWord(0xC766U, 0x0000U);
    writeWramWord(0xE882U, 0x0000U);
    writeWramWord(0xC400U, 0x0000U);
    writeWramWord(0xC404U, 0x0000U);
    writeWramWord(0xEA06U, 0x002AU);
    return true;
}

int MemoryBus::getLightCrusaderCurrentRoomId() const {
    if (romGameId_ != GameId::LightCrusader) {
        return -1;
    }
    const uint16_t mainMode = readWramWord(0xEA04U);
    if (mainMode != 0x001CU && mainMode != 0x0020U) {
        return -1;
    }
    return static_cast<int>(readWramWord(0xF016U));
}

void MemoryBus::triggerLightCrusaderBgmCommand(uint8_t cmd) {
    if (romGameId_ != GameId::LightCrusader || cmd == 0U) {
        return;
    }
    // Encolar en $FFFFF80A (cola oficial del driver SMPS-68K 0x067A42)
    workRam_[0xF80AU] = cmd;
}

int MemoryBus::getCurrentRoomId() const {
    if (rom_ == nullptr || !rom_->isLoaded()) {
        return -1;
    }
    switch (rom_->header().gameId) {
        case GameId::Soleil:
            return getSoleilCurrentRoomId();
        case GameId::StoryOfThor:
            return getThorCurrentRoomId();
        case GameId::LightCrusader:
            return getLightCrusaderCurrentRoomId();
        default:
            return -1;
    }
}

uint64_t MemoryBus::getHapticTelemetry(bool inGameMenuActive) const {
    if (rom_ == nullptr || !rom_->isLoaded() || inGameMenuActive) {
        return 0ULL;
    }

    const uint64_t hitSeq = static_cast<uint64_t>(enemyHitSeq_ & 0x1FU);
    const uint64_t godDmgSeq = static_cast<uint64_t>(godModeDamageSeq_ & 0x0FU);
    const uint64_t auxSeq = (romIsSoleil_ && audio_ != nullptr)
        ? static_cast<uint64_t>(audio_->soleilLightSfxSeq() & 0x07U)
        : (romGameId_ == GameId::StoryOfThor
               ? static_cast<uint64_t>(thorGodSpSeq_ & 0x07U)
               : (romGameId_ == GameId::LightCrusader ? static_cast<uint64_t>(lcGodMagicSeq_ & 0x07U) : 0ULL));
    const uint64_t soleilChargeSeq = (audio_ != nullptr && romIsSoleil_)
        ? static_cast<uint64_t>(audio_->soleilChargeSeq() & 0x07U)
        : 0ULL;

    auto pack = [&](uint16_t curHp, uint16_t maxHp, uint16_t curSp) -> uint64_t {
        return (soleilChargeSeq << 61) |
               (auxSeq << 58) |
               (godDmgSeq << 54) |
               (hitSeq << 49) |
               (1ULL << 48) |
               (static_cast<uint64_t>(curSp) << 32) |
               (static_cast<uint64_t>(maxHp) << 16) |
               static_cast<uint64_t>(curHp);
    };

    switch (rom_->header().gameId) {
        case GameId::Soleil: {
            const uint16_t maxHp = readWramWord(0xFE60U);
            if (maxHp < 8U || maxHp > 0x0040U) {
                return 0ULL;
            }
            const uint16_t curHp = readWramWord(0xFE62U);
            if (curHp > maxHp) {
                return 0ULL;
            }
            return pack(curHp, maxHp, 0U);
        }
        case GameId::StoryOfThor: {
            const uint16_t state = readWramWord(0x10AEU);
            if (state != 0x0008U && state != 0x000CU) {
                return 0ULL;
            }
            const uint16_t maxHp = readWramWord(0x1A70U);
            if (maxHp < 0x0040U || maxHp > 0x03E7U) {
                return 0ULL;
            }
            const uint16_t curHp = readWramWord(0x1A72U);
            const uint16_t maxSp = readWramWord(0x1A74U);
            const uint16_t curSp = (maxSp >= 0x0020U && maxSp <= 0x03E7U) ? readWramWord(0x1A76U) : 0U;
            // Bit 15 de curSp indica si hay un Espiritu invocado activo ($FF1AA4 != 0)
            const uint16_t spiritBit = (readWramWord(0x1AA4U) != 0U) ? 0x8000U : 0x0000U;
            return pack(curHp, maxHp, static_cast<uint16_t>(spiritBit | (curSp & 0x7FFFU)));
        }
        case GameId::LightCrusader: {
            const uint16_t mainMode = readWramWord(0xEA04U);
            // 0x001C = ciudad/exterior, 0x0020 = mazmorras/combate
            if (mainMode != 0x001CU && mainMode != 0x0020U) {
                return 0ULL;
            }
            const uint16_t maxHp = static_cast<uint16_t>(
                std::max<int>(100, static_cast<int>(workRam_[0xEB00U]) * 10));
            uint16_t curHp = readWramWord(0xF010U);
            auto tryReadEntityHp = [&](uint16_t ptr) -> bool {
                if (ptr < 0xD000U || ptr > 0xE7C0U || (ptr & 1U) != 0U) {
                    return false;
                }
                if ((readWramWord(ptr) & 0x8000U) == 0U) {
                    return false;
                }
                const uint16_t hp = readWramWord(static_cast<uint16_t>(ptr + 0x38U));
                if (hp > maxHp + 200U) {
                    return false;
                }
                curHp = hp;
                return true;
            };
            if (!tryReadEntityHp(readWramWord(0xAA0AU)) &&
                !tryReadEntityHp(readWramWord(0xE88CU))) {
                tryReadEntityHp(readWramWord(0xE88AU));
            }
            // Suma de los 4 elementos magicos (Tierra, Agua, Fuego, Aire) en $FFF130..$FFF133
            const uint16_t magicSum = static_cast<uint16_t>(
                workRam_[0xF130U] + workRam_[0xF131U] + workRam_[0xF132U] + workRam_[0xF133U]);
            return pack(curHp, maxHp, static_cast<uint16_t>(magicSum & 0x7FFFU));
        }
        default:
            return 0ULL;
    }
}

bool MemoryBus::getAchievementTelemetry(int32_t out[16], bool inGameMenuActive) const {
    for (int i = 0; i < 16; ++i) {
        out[i] = 0;
    }
    if (rom_ == nullptr || !rom_->isLoaded() || inGameMenuActive) {
        return false;
    }

    const int bgmId = (audio_ != nullptr) ? audio_->getBgmState().trackId : 0;

    switch (rom_->header().gameId) {
        case GameId::Soleil: {
            const uint16_t maxHp = readWramWord(0xFE60U);
            const uint16_t curHp = readWramWord(0xFE62U);
            const uint16_t roomId = readWramWord(0xFE76U);
            if (maxHp < 8U || maxHp > 0x0040U || curHp > maxHp || roomId > 0x008CU) {
                return false;
            }
            const uint16_t gold = readWramWord(0xFE66U);
            const uint32_t rawInv =
                (static_cast<uint32_t>(readWramWord(0xFE6AU)) << 16) |
                static_cast<uint32_t>(readWramWord(0xFE6CU));
            const uint32_t animalsMask = (rawInv >> 5) & 0x7FFFU; // 15 animales reales (bits 5..19)

            int32_t flags = 0;
            if ((workRam_[0xC506U] & 0x02U) != 0U) flags |= (1 << 0); // flag 0x31: Patoso derrotado
            if ((workRam_[0xC51AU] & 0x08U) != 0U) flags |= (1 << 1); // flag 0xD3: Maestro Marioneta derrotado
            if ((workRam_[0xC519U] & 0x80U) != 0U) flags |= (1 << 2); // flag 0xCF: Pasado
            if ((workRam_[0xC50FU] & 0x20U) != 0U) flags |= (1 << 3); // flag 0x7D: Entiende animales/humanos

            out[0] = 1;
            out[1] = 1; // Soleil
            out[2] = static_cast<int32_t>(roomId);
            out[3] = bgmId;
            out[4] = static_cast<int32_t>(curHp);
            out[5] = static_cast<int32_t>(maxHp);
            out[6] = static_cast<int32_t>(gold);
            out[7] = static_cast<int32_t>(animalsMask);
            out[8] = flags;
            return true;
        }
        case GameId::StoryOfThor: {
            const uint16_t state = readWramWord(0x10AEU);
            if (state != 0x0008U && state != 0x000CU) {
                return false;
            }
            const uint16_t maxHp = readWramWord(0x1A70U);
            if (maxHp < 0x0040U || maxHp > 0x03E7U) {
                return false;
            }
            const uint16_t curHp = readWramWord(0x1A72U);
            const uint16_t maxSp = readWramWord(0x1A74U);
            const uint16_t curSp = (maxSp >= 0x0020U && maxSp <= 0x03E7U) ? readWramWord(0x1A76U) : 0U;
            const uint16_t roomId = readWramWord(0x0E40U);
            const int32_t spiritsMask = static_cast<int32_t>(workRam_[0x0D7AU] & 0x0FU);
            int32_t totalGems = 0;
            for (uint16_t addr = 0x0DB6U; addr <= 0x0DBAU; ++addr) {
                totalGems += static_cast<int32_t>(workRam_[addr]);
            }
            int32_t weaponsCount = 0;
            for (int i = 0; i < 7; ++i) {
                const uint16_t w = readWramWord(static_cast<uint16_t>(0x0D82U + i * 2));
                if ((w & 0xFF00U) != 0U && (w & 0x00FFU) != 0U) {
                    ++weaponsCount;
                }
            }

            out[0] = 1;
            out[1] = 2; // StoryOfThor
            out[2] = static_cast<int32_t>(roomId);
            out[3] = bgmId;
            out[4] = static_cast<int32_t>(curHp);
            out[5] = static_cast<int32_t>(maxHp);
            out[6] = static_cast<int32_t>(curSp);
            out[7] = spiritsMask;
            out[8] = totalGems;
            out[9] = weaponsCount;
            out[10] = static_cast<int32_t>(state);
            return true;
        }
        case GameId::LightCrusader: {
            const uint16_t mainMode = readWramWord(0xEA04U);
            if (mainMode != 0x001CU && mainMode != 0x0020U) {
                return false;
            }
            const uint16_t roomId = readWramWord(0xF016U);
            const int32_t floor = static_cast<int32_t>((roomId >> 8) & 0xFFU);
            if (floor > 6) {
                return false;
            }
            const uint16_t maxHp = static_cast<uint16_t>(
                std::max<int>(100, static_cast<int>(workRam_[0xEB00U]) * 10));
            uint16_t curHp = readWramWord(0xF010U);
            const uint16_t gold = readWramWord(0xF028U);

            int32_t magicMask = 0;
            if (workRam_[0xF130U] > 0U) magicMask |= (1 << 0);
            if (workRam_[0xF131U] > 0U) magicMask |= (1 << 1);
            if (workRam_[0xF132U] > 0U) magicMask |= (1 << 2);
            if (workRam_[0xF133U] > 0U) magicMask |= (1 << 3);

            const int32_t equipMask =
                static_cast<int32_t>(workRam_[0xF134U]) |
                (static_cast<int32_t>(workRam_[0xF135U]) << 8) |
                (static_cast<int32_t>(workRam_[0xF136U]) << 16) |
                (static_cast<int32_t>(workRam_[0xF137U] & 0x7FU) << 24);

            out[0] = 1;
            out[1] = 3; // LightCrusader
            out[2] = static_cast<int32_t>(roomId);
            out[3] = bgmId;
            out[4] = static_cast<int32_t>(curHp);
            out[5] = static_cast<int32_t>(maxHp);
            out[6] = static_cast<int32_t>(gold);
            out[7] = magicMask;
            out[8] = equipMask;
            out[9] = floor;
            out[10] = static_cast<int32_t>(mainMode);
            return true;
        }
        default:
            return false;
    }
}

uint16_t MemoryBus::readWramWord(uint16_t addr) const {
    const uint16_t aligned = static_cast<uint16_t>(addr & 0xFFFEU);
    return static_cast<uint16_t>((static_cast<uint16_t>(workRam_[aligned]) << 8) |
                                 workRam_[static_cast<uint16_t>(aligned + 1U)]);
}

void MemoryBus::writeWramWord(uint16_t addr, uint16_t value) {
    const uint16_t aligned = static_cast<uint16_t>(addr & 0xFFFEU);
    workRam_[aligned] = static_cast<uint8_t>(value >> 8);
    workRam_[static_cast<uint16_t>(aligned + 1U)] = static_cast<uint8_t>(value & 0xFFU);
}

int16_t MemoryBus::clampAxisWithPadding(int16_t rawTarget, int minBound, int maxBound, int pad) {
    if (pad <= 0 || maxBound < minBound) {
        return rawTarget;
    }
    int effMin = minBound + pad;
    int effMax = maxBound - pad;
    if (effMin > effMax) {
        // Mapa o sala mas pequena que la ventana extendida: centrarla simetricamente
        const int mid = (minBound + maxBound) / 2;
        effMin = mid;
        effMax = mid;
    }
    return static_cast<int16_t>(std::clamp(static_cast<int>(rawTarget), effMin, effMax));
}

int16_t MemoryBus::clampSoleilCameraTarget(int16_t rawTarget, bool isY) const {
    if (vdp_ == nullptr || !vdp_->isSoleilMapActive()) {
        return rawTarget;
    }
    const int pad = isY ? soleilCamPadY_ : soleilCamPadX_;
    if (pad <= 0) {
        return rawTarget;
    }

    if (vdp_->isSoleilWorldMap()) {
        const int maxBound = isY ? 288 : 192; // Mapa general 512x512 -> 512-224 / 512-320
        int16_t clamped = clampAxisWithPadding(rawTarget, 0, maxBound, pad);
        const int cur = static_cast<int>(static_cast<int16_t>(readWramWord(isY ? 0xA4F6U : 0xA4F2U)));
        const int clampedDiff = static_cast<int>(clamped) - cur;
        // En el mapa general el streamer VRAM (0x002996/0x002AA8) actualiza 1 fila/col por frame:
        // limitar saltos al cambiar relacion de aspecto en vivo a +/-8px/frame evita costuras.
        if (std::abs(clampedDiff) > 8) {
            clamped = static_cast<int16_t>(cur + ((clampedDiff > 0) ? 8 : -8));
        }
        return clamped;
    }

    const int mapMax = isY ? (vdp_->soleilMapHeightPx() - 224) : (vdp_->soleilMapWidthPx() - 320);
    if (mapMax < 0) {
        return rawTarget;
    }

    // En Maestro Marioneta (0x42 presente y 0x75 pasado, MapA 0x50 de 512x512), el combate
    // bloquea $A4FA=$A4FC=176 (0x00B0), lo que en 16:9 desplazaba la camara 37 px a la derecha
    // sacando el muro derecho fuera del borde. Clamping con [0..mapMax] mantiene la camara fija
    // en 139 (muro derecho exactamente a ras de pantalla, sin ningun desplazamiento al empezar).
    const uint16_t roomId = readWramWord(0xFE76U);
    if ((roomId == 0x0042U || roomId == 0x0075U) && mapMax > 0) {
        return clampAxisWithPadding(rawTarget, 0, mapMax, pad);
    }

    const int rawMin = static_cast<int>(static_cast<int16_t>(readWramWord(isY ? 0xA4FEU : 0xA4FAU)));
    const int rawMax = static_cast<int>(static_cast<int16_t>(readWramWord(isY ? 0xA500U : 0xA4FCU)));
    if (rawMax < rawMin) {
        return rawTarget;
    }

    const int minBound = std::clamp(rawMin, 0, mapMax);
    const int maxBound = std::clamp(rawMax, minBound, mapMax);
    return clampAxisWithPadding(rawTarget, minBound, maxBound, pad);
}

void MemoryBus::setSoleilCameraPadding(int padX, int padY) {
    soleilCamPadX_ = std::max(0, padX);
    soleilCamPadY_ = std::max(0, padY);
    if (rom_ != nullptr && rom_->isLoaded() && rom_->header().isSoleil &&
        vdp_ != nullptr && vdp_->isSoleilMapActive()) {
        if (soleilCamPadX_ > 0) {
            const int16_t curTargetX = static_cast<int16_t>(readWramWord(0xA520U));
            writeWramWord(0xA520U, static_cast<uint16_t>(clampSoleilCameraTarget(curTargetX, false)));
        }
        if (soleilCamPadY_ > 0) {
            const int16_t curTargetY = static_cast<int16_t>(readWramWord(0xA522U));
            writeWramWord(0xA522U, static_cast<uint16_t>(clampSoleilCameraTarget(curTargetY, true)));
        }
    }
}

const std::array<uint8_t, 65536>& MemoryBus::workRam() const {
    return workRam_;
}

const std::array<uint8_t, 8192>& MemoryBus::sram() const {
    return sram_;
}

void MemoryBus::loadSram(const uint8_t* data, size_t size) {
    sram_.fill(0xFF);
    if (data != nullptr && size > 0) {
        const size_t copyLen = std::min(size, sram_.size());
        std::copy_n(data, copyLen, sram_.begin());
    }
    sramDirty_ = false;
    sramDirtySlotMask_ = 0;
}

bool MemoryBus::isSramDirty() const {
    return sramDirty_;
}

uint32_t MemoryBus::getSramDirtySlotMask() const {
    return sramDirtySlotMask_;
}

void MemoryBus::clearSramDirty() {
    sramDirty_ = false;
    sramDirtySlotMask_ = 0;
}

int MemoryBus::getActiveNativeSaveSlot() const {
    auto rd16 = [this](uint16_t off) -> uint16_t {
        const uint16_t a = static_cast<uint16_t>(off & 0xFFFEU);
        return static_cast<uint16_t>((static_cast<uint16_t>(workRam_[a]) << 8) |
                                     workRam_[static_cast<uint16_t>(a + 1U)]);
    };
    switch (romGameId_) {
        case GameId::Soleil: {
            const uint16_t maxHp = rd16(0xFE60U);
            const uint16_t curHp = rd16(0xFE62U);
            const uint16_t room = rd16(0xFE76U);
            if (maxHp < 8U || maxHp > 0x0040U || curHp == 0U || curHp > maxHp || room > 0x008CU) {
                return -1;
            }
            const uint16_t slot = rd16(0xB652U);
            return (slot < 4U) ? static_cast<int>(slot) : -1;
        }
        case GameId::StoryOfThor: {
            const uint16_t mode = rd16(0x10AEU);
            const uint16_t hp = rd16(0x1A70U);
            if ((mode != 0x0008U && mode != 0x000CU) || hp == 0U || hp > 1000U) {
                return -1;
            }
            const uint16_t slot = rd16(0x10A8U);
            return (slot < 4U) ? static_cast<int>(slot) : -1;
        }
        case GameId::LightCrusader: {
            const uint16_t mainMode = rd16(0xEA04U);
            if (mainMode != 0x001CU && mainMode != 0x0020U) {
                return -1;
            }
            const uint8_t slot = workRam_[0xF000U];
            return (slot < 4U) ? static_cast<int>(slot) : -1;
        }
        default:
            return -1;
    }
}

uint32_t MemoryBus::getOccupiedNativeSlotMask() const {
    uint32_t mask = 0U;
    switch (romGameId_) {
        case GameId::Soleil: {
            for (uint32_t s = 0U; s < 4U; ++s) {
                const size_t base = static_cast<size_t>(s * 0x0800U + 2U);
                if (base + 4U <= sram_.size() &&
                    sram_[base] == 'R' && sram_[base + 1U] == 'A' &&
                    sram_[base + 2U] == 'G' && sram_[base + 3U] == 'N') {
                    mask |= (1U << s);
                }
            }
            break;
        }
        case GameId::StoryOfThor: {
            auto hasThorSig = [this](size_t base) -> bool {
                return base + 6U <= sram_.size() &&
                       sram_[base] == 'T' && sram_[base + 1U] == 'h' &&
                       sram_[base + 2U] == 'o' && sram_[base + 3U] == 'r' &&
                       sram_[base + 4U] == '0' && sram_[base + 5U] == '0';
            };
            for (uint32_t s = 0U; s < 4U; ++s) {
                const size_t mainStart = static_cast<size_t>(0x0004U + s * 0x025CU);
                const size_t bakStart = static_cast<size_t>(0x0974U + s * 0x025CU);
                if (hasThorSig(mainStart) || hasThorSig(bakStart)) {
                    mask |= (1U << s);
                }
            }
            break;
        }
        case GameId::LightCrusader: {
            for (uint32_t s = 0U; s < 4U; ++s) {
                const size_t base = static_cast<size_t>(0x0001U + s * 0x03F0U);
                if (base + 0x03F0U > sram_.size()) continue;
                const uint16_t stored = static_cast<uint16_t>(
                    (static_cast<uint16_t>(sram_[base]) << 8) | sram_[base + 1U]
                );
                uint16_t sum = 0U;
                bool anyNonZero = false;
                bool anyNonFF = false;
                for (size_t i = 2U; i < 0x03F0U; ++i) {
                    const uint8_t b = sram_[base + i];
                    sum = static_cast<uint16_t>(sum + b);
                    if (b != 0x00U) anyNonZero = true;
                    if (b != 0xFFU) anyNonFF = true;
                }
                if (sum == stored && anyNonZero && anyNonFF) {
                    mask |= (1U << s);
                }
            }
            break;
        }
        default:
            break;
    }
    return mask;
}

uint8_t MemoryBus::readControllerPort1() const {
    // Mando de 3 o 6 botones de Sega Mega Drive (activo en bajo: 0 = pulsado)
    // pad1Buttons_:
    //   bit0=Up, bit1=Down, bit2=Left, bit3=Right, bit4=B, bit5=C, bit6=A, bit7=Start
    //   bit8=Z,  bit9=Y,    bit10=X,   bit11=Mode
    const bool thHigh = (ioData1_ & 0x40U) != 0U;
    uint8_t out = 0x3FU;

    if (thHigh) {
        if (pad1SixButtonMode_ && pad1ThCounter_ == 3U) {
            // Protocolo oficial 6 botones (fase 6): C, B, Mode, X, Y, Z
            if (pad1Buttons_ & 0x0100U) out &= ~0x01U; // Z
            if (pad1Buttons_ & 0x0200U) out &= ~0x02U; // Y
            if (pad1Buttons_ & 0x0400U) out &= ~0x04U; // X
            if (pad1Buttons_ & 0x0800U) out &= ~0x08U; // Mode
            if (pad1Buttons_ & 0x0010U) out &= ~0x10U; // B
            if (pad1Buttons_ & 0x0020U) out &= ~0x20U; // C
        } else {
            if (pad1Buttons_ & 0x0001U) out &= ~0x01U; // Up
            if (pad1Buttons_ & 0x0002U) out &= ~0x02U; // Down
            if (pad1Buttons_ & 0x0004U) out &= ~0x04U; // Left
            if (pad1Buttons_ & 0x0008U) out &= ~0x08U; // Right
            if (pad1Buttons_ & 0x0010U) out &= ~0x10U; // B
            if (pad1Buttons_ & 0x0020U) out &= ~0x20U; // C
        }
        out |= 0x40U;
    } else {
        if (pad1SixButtonMode_ && pad1ThCounter_ == 3U) {
            // Fase 5: bits 0..3 en 0 identifican mando de 6 botones
            out &= ~0x0FU;
        } else if (pad1SixButtonMode_ && pad1ThCounter_ == 4U) {
            // Fase 7: bits 0..3 en 1
            out |= 0x0FU;
        } else {
            if (pad1Buttons_ & 0x0001U) out &= ~0x01U; // Up
            if (pad1Buttons_ & 0x0002U) out &= ~0x02U; // Down
            out &= ~0x0CU;                             // Bits 2 y 3 en 0 identifican mando
        }
        if (pad1Buttons_ & 0x0040U) out &= ~0x10U; // A
        if (pad1Buttons_ & 0x0080U) out &= ~0x20U; // Start
    }
    return static_cast<uint8_t>((out & ~ioCtrl1_) | (ioData1_ & ioCtrl1_));
}

uint8_t MemoryBus::read8(uint32_t address) const {
    const uint32_t addr = address & 0x00FFFFFFU;

    // 0x000000 - 0x3FFFFF: ROM y SRAM de cartucho (camino rapido principal)
    if (addr < 0x400000U) {
        if (romLoaded_) {
            if (romHasSram_ && sramEnabled_ && addr >= sramStart_ && addr <= sramEnd_) {
                const uint32_t offset = (addr - sramStart_) >> 1;
                if (offset < sram_.size()) {
                    return sram_[offset];
                }
            }
            if (addr < romSize_) {
                return romData_[addr];
            }
        }
        return 0xFF;
    }

    // 0xE00000 - 0xFFFFFF: RAM principal del 68000 (64 KB espejados)
    if (addr >= 0xE00000U) {
        return workRam_[addr & 0xFFFFU];
    }

    // 0xA00000 - 0xA0FFFF: Memoria Z80 y YM2612
    if (addr >= 0xA00000U && addr <= 0xA0FFFFU) {
        return audio_ != nullptr ? audio_->readZ80Space8(addr & 0xFFFFU) : 0x00U;
    }

    // 0xA10000 - 0xA1001F: Registro de version de hardware y puertos I/O
    if (addr >= 0xA10000U && addr <= 0xA1001FU) {
        const uint32_t reg = addr & 0x1EU;
        if (reg == 0x00U) {
            return romIsPal_ ? 0xE0U : 0xA0U;
        }
        if (reg == 0x02U) {
            return readControllerPort1();
        }
        if (reg == 0x04U) {
            return 0x7FU;
        }
        if (reg == 0x06U) {
            return ioDataExt_;
        }
        if (reg == 0x08U) {
            return ioCtrl1_;
        }
        if (reg == 0x0AU) {
            return ioCtrl2_;
        }
        if (reg == 0x0CU) {
            return ioCtrlExt_;
        }
        return 0x00;
    }

    // 0xA11100: Estado de bus Z80 (bit 0 = 0 cuando el 68000 posee el bus)
    if (addr == 0xA11100U) {
        return (audio_ != nullptr && audio_->isZ80BusGranted()) ? 0x00U : 0x01U;
    }
    if (addr == 0xA11101U || addr == 0xA11200U || addr == 0xA11201U) {
        return 0x00U;
    }

    // 0xA130DC - 0xA130DD: Registro virtual Debug "Abrir todas las puertas" para Light Crusader
    if (romGameId_ == GameId::LightCrusader && (addr == 0xA130DCU || addr == 0xA130DDU)) {
        const uint16_t word = lightCrusaderOpenDoors_ ? 0x0001U : 0x0000U;
        return (addr == 0xA130DCU) ? static_cast<uint8_t>(word >> 8)
                                   : static_cast<uint8_t>(word & 0xFFU);
    }

    // 0xA130DE - 0xA130DF: Registro virtual universal One Shot (0 = off, 1 = activo) para los 3 juegos
    // Se lee justo al asestar un golpe real a un enemigo/objetivo en Soleil, Story of Thor y Light Crusader.
    if (addr == 0xA130DEU || addr == 0xA130DFU) {
        if (addr == 0xA130DEU) {
            ++enemyHitSeq_;
        }
        const uint16_t word = debugOneShot_ ? 0x0001U : 0x0000U;
        return (addr == 0xA130DEU) ? static_cast<uint8_t>(word >> 8)
                                   : static_cast<uint8_t>(word & 0xFFU);
    }

    // 0xA130E0 - 0xA130EF: Registros virtuales de soporte para The Story of Thor (salto de zona, camara y BGM)
    if (romGameId_ == GameId::StoryOfThor && addr >= 0xA130E0U && addr <= 0xA130EFU) {
        uint16_t word = 0U;
        switch (addr & 0x0EU) {
            case 0x00U: word = thorWarpPending_ ? 0x0001U : 0x0000U; break;
            case 0x02U: word = thorWarpRoomId_; break;
            case 0x04U: word = thorWarpSpawnX_; break;
            case 0x06U: word = thorWarpSpawnY_; break;
            case 0x08U: word = thorCamPadX_; break;
            case 0x0AU: word = thorCamPadY_; break;
            case 0x0EU: word = thorPendingBgmCmd_; break;
            default: break;
        }
        return ((addr & 1U) == 0U) ? static_cast<uint8_t>(word >> 8)
                                   : static_cast<uint8_t>(word & 0xFFU);
    }

    // 0xA130E0 - 0xA130EF: Registros virtuales para Light Crusader
    //   0xA130E0: pantalla de Mapa activa (escrito por el hook 0x027318 -> 0x1FFE80)
    //   0xA130E2: Cheat Sin Viento activo (0/1)
    //   0xA130E4: Cheat Sin Hielo resbaladizo activo (0/1)
    //   0xA130E6: destino de menu de acceso directo (0=MAIN, 1=MAP, 2=INV, 3=MAGIC)
    //   0xA130E8: boton X/Y/Z recien pulsado en este frame (0=ninguno, 1=X, 2=Y, 3=Z)
    //   0xA130EA: doble salto ya usado en el salto actual (0/1)
    //   0xA130EC: Modo Dios activo (0/1)
    //   0xA130EE: Doble Salto activo (0/1)
    if (romGameId_ == GameId::LightCrusader && addr >= 0xA130E0U && addr <= 0xA130EFU) {
        uint16_t word = 0U;
        switch (addr & 0x0EU) {
            case 0x00U: word = (lcMapScreenLatch_ > 0U) ? 0x0001U : 0x0000U; break;
            case 0x02U: word = lightCrusaderNoWind_ ? 0x0001U : 0x0000U; break;
            case 0x04U: word = lightCrusaderNoIce_ ? 0x0001U : 0x0000U; break;
            case 0x06U: word = lcMenuTarget_; break;
            case 0x08U: word = lcXyzPressed_; break;
            case 0x0AU: word = lcDoubleJumpUsed_ ? 0x0001U : 0x0000U; break;
            case 0x0CU: word = lightCrusaderGodMode_ ? 0x0001U : 0x0000U; break;
            case 0x0EU: word = lightCrusaderDoubleJump_ ? 0x0001U : 0x0000U; break;
            default: break;
        }
        return ((addr & 1U) == 0U) ? static_cast<uint8_t>(word >> 8)
                                   : static_cast<uint8_t>(word & 0xFFU);
    }

    // 0xA13100 - 0xA134FF: Buffer SAT extendido (128 sprites = 1024 bytes) para The Story of Thor
    if (romGameId_ == GameId::StoryOfThor && addr >= 0xA13100U && addr <= 0xA134FFU) {
        return thorExtSat_[addr - 0xA13100U];
    }

    // 0xC00000 - 0xC0001F: Puertos VDP
    if (addr >= 0xC00000U && addr <= 0xC0001FU && vdp_ != nullptr) {
        const uint16_t word = read16(addr & ~1U);
        return (addr & 1U) == 0U ? static_cast<uint8_t>(word >> 8)
                                 : static_cast<uint8_t>(word & 0xFFU);
    }

    return 0xFF;
}

uint16_t MemoryBus::read16(uint32_t address) const {
    const uint32_t addr = address & 0x00FFFFFEU;

    // Camino rapido: lecturas de instrucciones y datos desde ROM
    if (addr < 0x400000U) {
        if (romLoaded_ &&
            !(romHasSram_ && sramEnabled_ && addr + 1U >= sramStart_ && addr <= sramEnd_) &&
            static_cast<size_t>(addr) + 1U < romSize_) {
            const uint8_t* p = romData_ + addr;
            return static_cast<uint16_t>((static_cast<uint16_t>(p[0]) << 8) | p[1]);
        }
        const uint16_t hi = read8(addr);
        const uint16_t lo = read8(addr + 1U);
        return static_cast<uint16_t>((hi << 8) | lo);
    }

    // Camino rapido: RAM principal del 68000
    if (addr >= 0xE00000U) {
        const uint32_t off = addr & 0xFFFEU;
        return static_cast<uint16_t>((static_cast<uint16_t>(workRam_[off]) << 8) |
                                     workRam_[off + 1U]);
    }

    // En Mega Drive las lecturas de 16 bits al espacio Z80 duplican el byte leido
    if (addr >= 0xA00000U && addr <= 0xA0FFFFU) {
        const uint8_t b = read8(addr);
        return static_cast<uint16_t>((static_cast<uint16_t>(b) << 8) | b);
    }

    if (addr >= 0xC00000U && addr <= 0xC0001FU && vdp_ != nullptr) {
        const uint32_t port = addr & 0x1EU;
        if (port == 0x00U || port == 0x02U) {
            return vdp_->readData16();
        }
        if (port == 0x04U || port == 0x06U) {
            return vdp_->readControl16();
        }
        if (port == 0x08U || port == 0x0AU || port == 0x0CU || port == 0x0EU) {
            return vdp_->readHvCounter16();
        }
        return 0x0000;
    }

    const uint16_t hi = read8(addr);
    const uint16_t lo = read8(addr + 1U);
    return static_cast<uint16_t>((hi << 8) | lo);
}

uint32_t MemoryBus::read32(uint32_t address) const {
    const uint32_t addr = address & 0x00FFFFFEU;

    // Camino rapido: lecturas de 32 bits desde ROM
    if (addr < 0x400000U) {
        if (romLoaded_ &&
            !(romHasSram_ && sramEnabled_ && addr + 3U >= sramStart_ && addr <= sramEnd_) &&
            static_cast<size_t>(addr) + 3U < romSize_) {
            const uint8_t* p = romData_ + addr;
            return (static_cast<uint32_t>(p[0]) << 24) |
                   (static_cast<uint32_t>(p[1]) << 16) |
                   (static_cast<uint32_t>(p[2]) << 8) |
                   static_cast<uint32_t>(p[3]);
        }
        const uint32_t hi = read16(addr);
        const uint32_t lo = read16(addr + 2U);
        return (hi << 16) | lo;
    }

    // Camino rapido: lecturas de 32 bits desde RAM principal
    if (addr >= 0xE00000U) {
        const uint32_t off = addr & 0xFFFEU;
        if (off <= 0xFFFCU) {
            const uint8_t* p = workRam_.data() + off;
            return (static_cast<uint32_t>(p[0]) << 24) |
                   (static_cast<uint32_t>(p[1]) << 16) |
                   (static_cast<uint32_t>(p[2]) << 8) |
                   static_cast<uint32_t>(p[3]);
        }
        const uint32_t hi = read16(addr);
        const uint32_t lo = read16(addr + 2U);
        return (hi << 16) | lo;
    }

    const uint32_t hi = read16(addr);
    const uint32_t lo = read16(addr + 2U);
    return (hi << 16) | lo;
}

void MemoryBus::write8(uint32_t address, uint8_t value) {
    const uint32_t addr = address & 0x00FFFFFFU;

    // Camino rapido: RAM principal del 68000 (64 KB espejados)
    if (addr >= 0xE00000U) {
        const uint32_t off = addr & 0xFFFFU;
        if (romGameId_ == GameId::LightCrusader && audio_ != nullptr) {
            if (off == 0xF809U && value != 0xFFU && value != 0x00U) {
                audio_->handleLightCrusaderSoundCommand(value);
            } else if (off == 0xF804U && value == 0x00U && workRam_[0xF804U] > 0U) {
                audio_->handleLightCrusaderSoundCommand(0x04U);
            }
        }
        workRam_[off] = value;
        return;
    }

    // Escritura a SRAM del cartucho
    if (addr < 0x400000U) {
        if (romLoaded_ && sramEnabled_ && sramWritable_ &&
            romHasSram_ && addr >= sramStart_ && addr <= sramEnd_) {
            const uint32_t offset = (addr - sramStart_) >> 1;
            if (offset < sram_.size()) {
                if (sram_[offset] != value) {
                    sram_[offset] = value;
                    sramDirty_ = true;
                    int touchedSlot = -1;
                    switch (romGameId_) {
                        case GameId::Soleil:
                            if (offset < 4U * 0x0800U) {
                                touchedSlot = static_cast<int>(offset / 0x0800U);
                            }
                            break;
                        case GameId::StoryOfThor:
                            if (offset >= 0x0004U && offset < 0x0004U + 4U * 0x025CU) {
                                touchedSlot = static_cast<int>((offset - 0x0004U) / 0x025CU);
                            } else if (offset >= 0x0974U && offset < 0x0974U + 4U * 0x025CU) {
                                touchedSlot = static_cast<int>((offset - 0x0974U) / 0x025CU);
                            }
                            break;
                        case GameId::LightCrusader:
                            if (offset >= 0x0001U && offset < 0x0001U + 4U * 0x03F0U) {
                                touchedSlot = static_cast<int>((offset - 0x0001U) / 0x03F0U);
                            }
                            break;
                        default:
                            break;
                    }
                    if (touchedSlot >= 0 && touchedSlot < 4) {
                        sramDirtySlotMask_ |= (1U << static_cast<uint32_t>(touchedSlot));
                    }
                }
            }
        }
        return;
    }

    // Espacio Z80 y YM2612
    if (addr >= 0xA00000U && addr <= 0xA0FFFFU) {
        if (audio_ != nullptr) {
            audio_->writeZ80Space8(addr & 0xFFFFU, value);
        }
        return;
    }

    // Puertos I/O de mando y control
    if (addr >= 0xA10000U && addr <= 0xA1001FU) {
        const uint32_t reg = addr & 0x1EU;
        if (reg == 0x02U) {
            const bool oldTh = (ioData1_ & 0x40U) != 0U;
            const bool newTh = (value & 0x40U) != 0U;
            ioData1_ = value;
            if (pad1SixButtonMode_ && (ioCtrl1_ & 0x40U) != 0U && oldTh != newTh) {
                pad1IdleLines_ = 0;
                if (oldTh && !newTh) {
                    if (pad1ThCounter_ < 4U) {
                        ++pad1ThCounter_;
                    }
                } else if (!oldTh && newTh) {
                    if (pad1ThCounter_ >= 4U) {
                        pad1ThCounter_ = 0;
                    }
                }
            }
        } else if (reg == 0x04U) {
            ioData2_ = value;
        } else if (reg == 0x06U) {
            ioDataExt_ = value;
        } else if (reg == 0x08U) {
            ioCtrl1_ = value;
        } else if (reg == 0x0AU) {
            ioCtrl2_ = value;
        } else if (reg == 0x0CU) {
            ioCtrlExt_ = value;
        }
        return;
    }

    // Control de bus y reset del Z80
    if (addr == 0xA11100U) {
        if (audio_ != nullptr) {
            audio_->setZ80BusRequest((value & 0x01U) != 0U);
        }
        return;
    }
    if (addr == 0xA11200U) {
        if (audio_ != nullptr) {
            audio_->setZ80Reset((value & 0x01U) == 0U);
        }
        return;
    }

    // Registros virtuales escribibles de The Story of Thor:
    //   0xA130E0..0xA130E1: acuse de salto de zona
    //   0xA130EC..0xA130ED: notificacion de comando de sonido (hook 0x06042A -> 0x2FFCE0)
    //   0xA130EE..0xA130EF: acuse de comando BGM Debug (hook 0x060090 -> 0x2FFD00)
    if (romGameId_ == GameId::StoryOfThor && addr >= 0xA130E0U && addr <= 0xA130EFU) {
        if (addr == 0xA130E0U || addr == 0xA130E1U) {
            thorWarpPending_ = false;
        } else if (addr == 0xA130ECU) {
            thorSoundCmdHi_ = value;
        } else if (addr == 0xA130EDU) {
            if (audio_ != nullptr) {
                const uint16_t cmd = static_cast<uint16_t>((static_cast<uint16_t>(thorSoundCmdHi_) << 8) | value);
                audio_->handleThorSoundCommand(cmd);
            }
        } else if (addr == 0xA130EEU || addr == 0xA130EFU) {
            thorPendingBgmCmd_ = 0U;
        }
        return;
    }

    // Registros virtuales escribibles de Light Crusader (0xA130E0..0xA130EB)
    if (romGameId_ == GameId::LightCrusader && addr >= 0xA130E0U && addr <= 0xA130EBU) {
        if (addr == 0xA130E1U) {
            if (value != 0U) {
                lcMapScreenLatch_ = 2U;
            }
        } else if (addr == 0xA130E7U) {
            lcMenuTarget_ = static_cast<uint16_t>(value & 0x03U);
        } else if (addr == 0xA130EBU) {
            lcDoubleJumpUsed_ = (value != 0U);
        }
        return;
    }

    // 0xA13100 - 0xA134FF: Buffer SAT extendido (128 sprites = 1024 bytes) para The Story of Thor
    if (romGameId_ == GameId::StoryOfThor && addr >= 0xA13100U && addr <= 0xA134FFU) {
        thorExtSat_[addr - 0xA13100U] = value;
        return;
    }

    // Control SRAM (0xA130F1)
    if (addr == 0xA130F1U) {
        sramEnabled_ = (value & 0x01U) != 0U;
        sramWritable_ = (value & 0x02U) == 0U;
        return;
    }

    // Puertos VDP y PSG (0xC00011, 0xC00013, 0xC00015, 0xC00017)
    if (addr >= 0xC00000U && addr <= 0xC0001FU) {
        const uint32_t port = addr & 0x1FU;
        if (port >= 0x10U && (port & 0x01U) == 0x01U) {
            if (audio_ != nullptr) {
                audio_->writePsg(value);
            }
            return;
        }
        if ((port & 0x1EU) <= 0x06U && vdp_ != nullptr) {
            const uint16_t mirrored = static_cast<uint16_t>((static_cast<uint16_t>(value) << 8) | value);
            write16(addr & ~1U, mirrored);
        }
        return;
    }
}

void MemoryBus::write16(uint32_t address, uint16_t value) {
    const uint32_t addr = address & 0x00FFFFFEU;

    // Camino rapido: RAM principal del 68000
    // Incluye recorte suave de la camara objetivo de Soleil ($FFA520 / $FFA522) para 16:9, 8:7 y 1:1.
    if (addr >= 0xE00000U) {
        const uint16_t off = static_cast<uint16_t>(addr & 0xFFFEU);
        if ((off == 0xA520U || off == 0xA522U || off == 0xA4FAU) &&
            (soleilCamPadX_ > 0 || soleilCamPadY_ > 0) &&
            romIsSoleil_ && vdp_ != nullptr && vdp_->isSoleilMapActive()) {
            if (off == 0xA4FAU && soleilCamPadX_ > 0) {
                // En Maestro Marioneta (0x42 presente y 0x75 pasado, MapA 0x50 512x512), el motor
                // de camara 0x018950 fuerza $A4F2 >= $A4FA; acotar $A4FA a (mapMax - padX = 139)
                // impide que la pantalla se desplace 37 px a la derecha al bloquearse el combate,
                // dejando $A4FC intacto para los limites de colision del jugador (0x018874).
                const uint16_t roomId = readWramWord(0xFE76U);
                if (roomId == 0x0042U || roomId == 0x0075U) {
                    const int maxLeft = std::max(0, (vdp_->soleilMapWidthPx() - 320) - soleilCamPadX_);
                    const int signedVal = static_cast<int>(static_cast<int16_t>(value));
                    if (signedVal > maxLeft) {
                        value = static_cast<uint16_t>(static_cast<int16_t>(maxLeft));
                    }
                }
            } else if (off == 0xA520U && soleilCamPadX_ > 0) {
                value = static_cast<uint16_t>(clampSoleilCameraTarget(static_cast<int16_t>(value), false));
            } else if (off == 0xA522U && soleilCamPadY_ > 0) {
                value = static_cast<uint16_t>(clampSoleilCameraTarget(static_cast<int16_t>(value), true));
            }
        }
        workRam_[off] = static_cast<uint8_t>(value >> 8);
        workRam_[off + 1U] = static_cast<uint8_t>(value & 0xFFU);
        return;
    }

    // Puertos del VDP y PSG
    if (addr >= 0xC00000U && addr <= 0xC0001FU) {
        const uint32_t port = addr & 0x1EU;
        if (port >= 0x10U) {
            if (audio_ != nullptr) {
                audio_->writePsg(static_cast<uint8_t>(value & 0xFFU));
            }
            return;
        }
        if (vdp_ != nullptr) {
            if (port == 0x00U || port == 0x02U) {
                vdp_->writeData16(value);
                return;
            }
            if (port == 0x04U || port == 0x06U) {
                vdp_->writeControl16(value, *this);
                return;
            }
        }
        return;
    }

    // En Mega Drive las escrituras de 16 bits al espacio Z80 escriben solo el byte alto
    if (addr >= 0xA00000U && addr <= 0xA0FFFFU) {
        if (audio_ != nullptr) {
            audio_->writeZ80Space8(addr & 0xFFFFU, static_cast<uint8_t>(value >> 8));
        }
        return;
    }

    // Registro TMSS ("SEGA")
    if (addr == 0xA14000U) {
        tmssRegister_ = (tmssRegister_ & 0x0000FFFFU) | (static_cast<uint32_t>(value) << 16);
        return;
    }
    if (addr == 0xA14002U) {
        tmssRegister_ = (tmssRegister_ & 0xFFFF0000U) | static_cast<uint32_t>(value);
        return;
    }

    // Control de bus / reset Z80 escrito como 16 bits
    if (addr == 0xA11100U) {
        if (audio_ != nullptr) {
            audio_->setZ80BusRequest((value & 0x0100U) != 0U);
        }
        return;
    }
    if (addr == 0xA11200U) {
        if (audio_ != nullptr) {
            audio_->setZ80Reset((value & 0x0100U) == 0U);
        }
        return;
    }

    write8(addr, static_cast<uint8_t>(value >> 8));
    write8(addr + 1U, static_cast<uint8_t>(value & 0xFFU));
}

void MemoryBus::write32(uint32_t address, uint32_t value) {
    const uint32_t addr = address & 0x00FFFFFEU;

    // Camino rapido: escrituras de 32 bits en RAM principal (excepto ventana de camara $FFA520/$FFA522)
    if (addr >= 0xE00000U) {
        const uint32_t off = addr & 0xFFFEU;
        if (off <= 0xFFFCU && (off < 0xA51EU || off > 0xA522U)) {
            workRam_[off] = static_cast<uint8_t>(value >> 24);
            workRam_[off + 1U] = static_cast<uint8_t>((value >> 16) & 0xFFU);
            workRam_[off + 2U] = static_cast<uint8_t>((value >> 8) & 0xFFU);
            workRam_[off + 3U] = static_cast<uint8_t>(value & 0xFFU);
            return;
        }
    }

    write16(addr, static_cast<uint16_t>(value >> 16));
    write16(addr + 2U, static_cast<uint16_t>(value & 0xFFFFU));
}

void MemoryBus::saveState(StateWriter& w) const {
    w.writeBytes(workRam_.data(), workRam_.size());
    w.writeBytes(sram_.data(), sram_.size());
    w.writeBool(sramEnabled_);
    w.writeBool(sramWritable_);
    w.writeU32(tmssRegister_);

    w.writeU8(ioData1_);
    w.writeU8(ioData2_);
    w.writeU8(ioDataExt_);
    w.writeU8(ioCtrl1_);
    w.writeU8(ioCtrl2_);
    w.writeU8(ioCtrlExt_);
    w.writeBool(pad1SixButtonMode_);
    w.writeU8(pad1ThCounter_);
    w.writeU8(pad1IdleLines_);

    w.writeBytes(thorExtSat_.data(), thorExtSat_.size());
    w.writeU8(thorSoundCmdHi_);
    w.writeBool(lcDoubleJumpUsed_);
    w.writeU8(lcMapScreenLatch_);
    w.writeU16(lcMenuTarget_);
}

bool MemoryBus::loadState(StateReader& r) {
    if (!r.readBytes(workRam_.data(), workRam_.size())) return false;
    if (!r.readBytes(sram_.data(), sram_.size())) return false;
    if (!r.readBool(sramEnabled_) || !r.readBool(sramWritable_) || !r.readU32(tmssRegister_)) {
        return false;
    }
    if (!r.readU8(ioData1_) || !r.readU8(ioData2_) || !r.readU8(ioDataExt_) ||
        !r.readU8(ioCtrl1_) || !r.readU8(ioCtrl2_) || !r.readU8(ioCtrlExt_) ||
        !r.readBool(pad1SixButtonMode_) || !r.readU8(pad1ThCounter_) || !r.readU8(pad1IdleLines_)) {
        return false;
    }
    if (!r.readBytes(thorExtSat_.data(), thorExtSat_.size())) return false;
    if (!r.readU8(thorSoundCmdHi_) || !r.readBool(lcDoubleJumpUsed_) ||
        !r.readU8(lcMapScreenLatch_) || !r.readU16(lcMenuTarget_)) {
        return false;
    }
    // Limpiar entradas/warps transitorios para evitar disparos accidentales al cargar
    thorWarpPending_ = false;
    thorPendingBgmCmd_ = 0U;
    lcXyzPressed_ = 0U;
    lcXyzLatched_ = 0U;
    lcPrevXyzBits_ = 0U;
    return true;
}

} // namespace soleil
