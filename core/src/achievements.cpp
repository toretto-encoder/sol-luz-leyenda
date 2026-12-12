#include "soleil/achievements.h"

#include "soleil/audio.h"
#include "soleil/memory_bus.h"
#include "soleil/vdp.h"

#include <algorithm>

namespace soleil {

uint16_t AchievementEvaluator::readWord(const std::array<uint8_t, 65536>& ram, uint16_t addr) {
    const uint16_t aligned = static_cast<uint16_t>(addr & 0xFFFEU);
    return static_cast<uint16_t>((static_cast<uint16_t>(ram[aligned]) << 8) |
                                 ram[static_cast<uint16_t>(aligned + 1U)]);
}

int AchievementEvaluator::popcount32(uint32_t v) {
    int c = 0;
    while (v != 0U) {
        v &= (v - 1U);
        ++c;
    }
    return c;
}

void AchievementEvaluator::resetSession(int graceFrames) {
    graceFrames_ = std::max(0, graceFrames);
    cheatsTainted_ = false;
    frameUnlocks_.clear();
    pendingQueue_.clear();

    solInitialized_ = false;
    solSettleFrames_ = 0;
    solPrevRoom_ = -1;
    solPrevBgmId_ = -1;
    solPrevMaxHp_ = 0;
    solPrevCurHp_ = 0;
    solPrevGold_ = 0;
    solPrevAnimals_ = 0;
    solPrevSwordThrow_ = false;
    solPrevJump_ = false;
    solPrevCarry_ = false;
    solPrevPatoso_ = false;
    solPrevMarioneta_ = false;
    solRoomDamaged_ = false;
    solRoomJumped_ = false;
    solRoomThrewSword_ = false;
    solRoomUsedAnimal_ = false;
    solRoomUsedSlotB_ = false;
    solBellyActive_ = false;
    solBellyClean_ = true;

    thorInitialized_ = false;
    thorSettleFrames_ = 0;
    thorPrevRoom_ = -1;
    thorPrevHp_ = 0;
    thorPrevSp_ = 0;
    thorPrevSpirits_ = 0;
    thorPrevInfMask_ = 0;
    for (int i = 0; i < 4; ++i) thorPrevGems_[i] = 0;
    thorPrevAllMeat_ = false;
    thorRoomDamaged_ = false;
    thorRoomSummoned_ = false;
    thorRoomNonKnife_ = false;
    thorDeathsInRun_ = 0;
    thorWeaponAttackMask_ = 0;

    lcInitialized_ = false;
    lcSettleFrames_ = 0;
    lcPrevRoom_ = -1;
    lcPrevFloor_ = -1;
    lcPrevHp_ = 0;
    lcPrevSwords_ = 0;
    lcPrevArmors_ = 0;
    lcPrevGauntlets_ = 0;
    lcPrevSpecials_ = 0;
}

void AchievementEvaluator::invalidateGameBaseline(GameId gameId) {
    switch (gameId) {
        case GameId::Soleil:
            solInitialized_ = false;
            solSettleFrames_ = 0;
            break;
        case GameId::StoryOfThor:
            thorInitialized_ = false;
            thorSettleFrames_ = 0;
            break;
        case GameId::LightCrusader:
            lcInitialized_ = false;
            lcSettleFrames_ = 0;
            break;
        default:
            break;
    }
}

void AchievementEvaluator::setCheatsActive(bool active) {
    if (active) {
        cheatsTainted_ = true;
    }
}

void AchievementEvaluator::setTaintedSramSlotMask(uint32_t mask) {
    taintedSramSlotMask_ = mask;
}

void AchievementEvaluator::setAlreadyUnlockedIds(const std::vector<int>& ids) {
    unlockedBits_.fill(0ULL);
    for (int id : ids) {
        if (id >= 0 && id < 512) {
            unlockedBits_[static_cast<size_t>(id >> 6)] |= (1ULL << (id & 63));
        }
    }
}

bool AchievementEvaluator::isUnlocked(int id) const {
    if (id < 0 || id >= 512) {
        return true;
    }
    return (unlockedBits_[static_cast<size_t>(id >> 6)] & (1ULL << (id & 63))) != 0ULL;
}

void AchievementEvaluator::queueFrameUnlock(int id) {
    if (id < 0 || id >= 512 || isUnlocked(id)) {
        return;
    }
    if (std::find(frameUnlocks_.begin(), frameUnlocks_.end(), id) != frameUnlocks_.end()) {
        return;
    }
    frameUnlocks_.push_back(id);
}

std::vector<int> AchievementEvaluator::drainNewlyUnlocked() {
    std::vector<int> out;
    out.swap(pendingQueue_);
    return out;
}

void AchievementEvaluator::tickFrame(
    GameId gameId,
    const MemoryBus& bus,
    const Vdp& vdp,
    const AudioSubsystem& audio
) {
    if (cheatsTainted_) {
        return;
    }
    const int activeNativeSlot = bus.getActiveNativeSaveSlot();
    if (activeNativeSlot >= 0 &&
        (taintedSramSlotMask_ & (1U << static_cast<uint32_t>(activeNativeSlot))) != 0U) {
        return;
    }
    if (graceFrames_ > 0) {
        --graceFrames_;
        return;
    }
    // Nunca evaluar ni desbloquear en pantalla apagada o fundido a negro:
    // garantiza 0 falsos positivos de arranque y 0 capturas en negro.
    if (!vdp.isScreenVisible()) {
        return;
    }

    frameUnlocks_.clear();

    const auto& ram = bus.workRam();
    const int bgmId = audio.getBgmState().trackId;
    const bool inMenu = (vdp.getInGameMenuHintMode() != 0);

    switch (gameId) {
        case GameId::Soleil:
            evaluateSoleil(ram, bgmId, inMenu);
            break;
        case GameId::StoryOfThor:
            evaluateThor(ram, bgmId, inMenu, vdp.isThorMapActive());
            break;
        case GameId::LightCrusader:
            evaluateLightCrusader(ram, bgmId, inMenu);
            break;
        default:
            break;
    }

    // Red de seguridad global anti-ráfaga: en juego real nunca pueden desbloquearse
    // 3 o más logros en el mismo fotograma (1/60 s). Si ocurre, es una carga de SRAM/RAM
    // en bloque: descartamos todo el fotograma y re-capturamos la línea base.
    if (frameUnlocks_.size() >= 3U) {
        frameUnlocks_.clear();
        invalidateGameBaseline(gameId);
        return;
    }

    for (int id : frameUnlocks_) {
        unlockedBits_[static_cast<size_t>(id >> 6)] |= (1ULL << (id & 63));
        pendingQueue_.push_back(id);
    }
    frameUnlocks_.clear();
}

// ============================================================================
// SOLEIL (Crusader of Centy) — Solo transiciones reales en WRAM verificada
// ============================================================================
void AchievementEvaluator::evaluateSoleil(
    const std::array<uint8_t, 65536>& ram,
    int bgmId,
    bool inMenu
) {
    const uint16_t maxHp = readWord(ram, 0xFE60U);
    const uint16_t curHp = readWord(ram, 0xFE62U);
    const uint16_t room = readWord(ram, 0xFE76U);

    // En pantalla de título, selección de partida o Game Over: invalidar línea base
    // para que al cargar una partida guardada en SRAM nunca salten logros acumulados.
    if (maxHp < 8U || maxHp > 0x0040U || curHp == 0U || curHp > maxHp || room > 0x008CU) {
        solInitialized_ = false;
        solSettleFrames_ = 0;
        return;
    }
    if (inMenu) {
        return;
    }

    const uint16_t gold = readWord(ram, 0xFE66U);
    const uint32_t rawInv =
        (static_cast<uint32_t>(readWord(ram, 0xFE6AU)) << 16) |
        static_cast<uint32_t>(readWord(ram, 0xFE6CU));
    const uint32_t animals = (rawInv >> 5) & 0x7FFFU;
    const uint16_t slotA = readWord(ram, 0xFE72U);
    const uint16_t slotB = readWord(ram, 0xFE74U);
    // Habilidades de Corona verificadas en Soleil (Spain).md (0x008DAE, 0x008E66, 0x008F54, 0x031C12):
    const bool swordThrowLearned = (ram[0xC502U] & 0x08U) != 0U; // btst #3, $FFC502 (0x8F54: cargar/lanzar espada)
    const bool jumpLearned = (ram[0xC504U] & 0x08U) != 0U;       // btst #3, $FFC504 (0x8DAE: saltar)
    const bool carryLearned = (ram[0xC505U] & 0x02U) != 0U;      // btst #1, $FFC505 (0x8E66: levantar/cargar)
    const bool patosoDead = (ram[0xC506U] & 0x02U) != 0U;
    const bool marionetaDead = (ram[0xC51AU] & 0x08U) != 0U;

    // Esperar kBaselineSettleFrames fotogramas visibles estables antes de fijar la línea base
    // para garantizar que una carga de SRAM desde el menú de archivo haya terminado de copiarse a WRAM.
    if (!solInitialized_) {
        if (++solSettleFrames_ < kBaselineSettleFrames) {
            return;
        }
        solInitialized_ = true;
        solPrevRoom_ = static_cast<int>(room);
        solPrevBgmId_ = bgmId;
        solPrevMaxHp_ = maxHp;
        solPrevCurHp_ = curHp;
        solPrevGold_ = gold;
        solPrevAnimals_ = animals;
        solPrevSwordThrow_ = swordThrowLearned;
        solPrevJump_ = jumpLearned;
        solPrevCarry_ = carryLearned;
        solPrevPatoso_ = patosoDead;
        solPrevMarioneta_ = marionetaDead;
        return;
    }

    // Guardia física anti-carga de SRAM en caliente: en juego real jamás aparecen
    // >1 habilidad, >1 animal, >8 de vida máxima o >300 Malis en un solo fotograma.
    const uint32_t newlyRecruited = animals & (~solPrevAnimals_);
    const int newAbilitiesCount =
        (swordThrowLearned && !solPrevSwordThrow_ ? 1 : 0) +
        (jumpLearned && !solPrevJump_ ? 1 : 0) +
        (carryLearned && !solPrevCarry_ ? 1 : 0);
    const int newAnimalsCount = popcount32(newlyRecruited);
    const bool bulkLoadDetected =
        (newAbilitiesCount > 1) ||
        (newAnimalsCount > 1) ||
        (newAbilitiesCount >= 1 && newAnimalsCount >= 1) ||
        (maxHp > solPrevMaxHp_ && (maxHp - solPrevMaxHp_) > 8U) ||
        (gold > solPrevGold_ && (gold - solPrevGold_) > 300U);

    if (bulkLoadDetected) {
        solPrevRoom_ = static_cast<int>(room);
        solPrevBgmId_ = bgmId;
        solPrevMaxHp_ = maxHp;
        solPrevCurHp_ = curHp;
        solPrevGold_ = gold;
        solPrevAnimals_ = animals;
        solPrevSwordThrow_ = swordThrowLearned;
        solPrevJump_ = jumpLearned;
        solPrevCarry_ = carryLearned;
        solPrevPatoso_ = patosoDead;
        solPrevMarioneta_ = marionetaDead;
        return;
    }

    // Cambio de sala: evaluar victorias limpias en arenas verificadas
    if (static_cast<int>(room) != solPrevRoom_) {
        if ((solPrevRoom_ == 0x58 || solPrevRoom_ == 0x02) && room == 0x8C &&
            !solRoomDamaged_ && !solRoomUsedAnimal_ && !solRoomThrewSword_) {
            queueFrameUnlock(110); // Hijo heroico (Leviatán)
        }
        if (room == 0x80) {
            solBellyActive_ = true;
            solBellyClean_ = true;
        } else if (room == 0x81 && solBellyActive_ && solBellyClean_) {
            queueFrameUnlock(119); // En las entrañas de la bestia
            solBellyActive_ = false;
        }

        solRoomDamaged_ = false;
        solRoomJumped_ = false;
        solRoomThrewSword_ = false;
        solRoomUsedAnimal_ = (slotA != 0U || slotB != 0U);
        solRoomUsedSlotB_ = (slotB != 0U);
    }

    if (curHp < solPrevCurHp_) {
        solRoomDamaged_ = true;
        solBellyClean_ = false;
    }
    if (slotA != 0U || slotB != 0U) solRoomUsedAnimal_ = true;
    if (slotB != 0U) solRoomUsedSlotB_ = true;

    // 101, 102, 166: Habilidades aprendidas en la Academia (transición real 0 -> 1 verificada en ROM PAL)
    if (swordThrowLearned && !solPrevSwordThrow_) {
        queueFrameUnlock(101); // Link no puede hacer eso (lanzar la espada)
    }
    if (jumpLearned && !solPrevJump_) {
        queueFrameUnlock(102); // Muévete como Mario (saltar)
    }
    if (carryLearned && !solPrevCarry_) {
        queueFrameUnlock(166); // Más duro, mejor, más rápido, más fuerte (levantar/cargar)
    }

    // 103: Hecho de oro (transición real a >= 1000 Malis)
    if (gold >= 1000U && solPrevGold_ < 1000U) {
        queueFrameUnlock(103);
    }

    // Animales reclutados (orden exacto verificado en tabla 0x32250 de Soleil PAL, bits 5..19 de $FFFE6A..$FFFE6D):
    // 0:Perro, 1:Moa, 2:León, 3:Pingüino, 4:Guepardo, 5:Dinosaurio, 6:Dodo/Gato,
    // 7:Leviatán, 8:Mapache, 9:Ardilla, 10:Oruga, 11:Armadillo, 12:Murciélago, 13:Huevo, 14:Mariposa
    if (newlyRecruited != 0U) {
        if ((newlyRecruited & (1U << 0)) != 0U) queueFrameUnlock(104);  // Perro (Ciro)
        if ((newlyRecruited & (1U << 2)) != 0U && !solRoomThrewSword_) queueFrameUnlock(117); // León
        if ((newlyRecruited & (1U << 3)) != 0U) queueFrameUnlock(167);  // Pingüino
        if ((newlyRecruited & (1U << 4)) != 0U) queueFrameUnlock(178);  // Guepardo
        if ((newlyRecruited & (1U << 5)) != 0U) queueFrameUnlock(171);  // Dinosaurio
        if ((newlyRecruited & (1U << 6)) != 0U) queueFrameUnlock(162);  // Gato / Dodo
        if ((newlyRecruited & (1U << 7)) != 0U) queueFrameUnlock(173);  // Leviatán
        if ((newlyRecruited & (1U << 8)) != 0U) queueFrameUnlock(164);  // Mapache
        if ((newlyRecruited & (1U << 9)) != 0U) queueFrameUnlock(168);  // Ardilla
        if ((newlyRecruited & (1U << 10)) != 0U) queueFrameUnlock(169); // Oruga
        if ((newlyRecruited & (1U << 12)) != 0U) queueFrameUnlock(163); // Murciélago
        if ((newlyRecruited & (1U << 13)) != 0U) queueFrameUnlock(161); // Huevo Bomba
        if ((newlyRecruited & (1U << 14)) != 0U) queueFrameUnlock(174); // Mariposa
        if (popcount32(animals) >= 15) queueFrameUnlock(165);           // El Arca de Noé (15/15 animales)
    }

    // Jefes verificados por transición real de flag 0 -> 1 en su arena exacta
    if (patosoDead && !solPrevPatoso_ && (room == 0x41 || room == 0x74) && !solRoomDamaged_) {
        queueFrameUnlock(107); // Cada día barajando (Patoso)
    }
    if (marionetaDead && !solPrevMarioneta_ && (room == 0x42 || room == 0x75) &&
        !solRoomDamaged_ && !solRoomUsedSlotB_ && !solRoomJumped_) {
        queueFrameUnlock(116); // ¡Serás mi marioneta!
    }

    // 146: Un cruzado lleno de vida (8 Manzanas Doradas completas = tope legal 0x0040 en $FFFE60)
    if (maxHp >= 0x0040U && solPrevMaxHp_ < 0x0040U) {
        queueFrameUnlock(146);
    }

    // 177: Completar el juego (transición real a créditos finales)
    if ((bgmId == 0x99 || bgmId == 0x9A) && (solPrevBgmId_ != 0x99 && solPrevBgmId_ != 0x9A)) {
        queueFrameUnlock(177);
    }

    solPrevRoom_ = static_cast<int>(room);
    solPrevBgmId_ = bgmId;
    solPrevMaxHp_ = maxHp;
    solPrevCurHp_ = curHp;
    solPrevGold_ = gold;
    solPrevAnimals_ = animals;
    solPrevSwordThrow_ = swordThrowLearned;
    solPrevJump_ = jumpLearned;
    solPrevCarry_ = carryLearned;
    solPrevPatoso_ = patosoDead;
    solPrevMarioneta_ = marionetaDead;
}

// ============================================================================
// THE STORY OF THOR (Beyond Oasis) — Solo transiciones reales verificadas
// ============================================================================
void AchievementEvaluator::evaluateThor(
    const std::array<uint8_t, 65536>& ram,
    int bgmId,
    bool inMenu,
    bool thorMapActive
) {
    const uint16_t state = readWord(ram, 0x10AEU);
    if (state != 0x0008U && state != 0x000CU) {
        // Final / créditos reales tras la cámara del jefe final
        if (thorInitialized_ && (bgmId == 0x011E || bgmId == 0x011F) &&
            (thorPrevRoom_ == 0x0B0F || thorPrevRoom_ == 0x0C15)) {
            queueFrameUnlock(210); // El Salvador de Oasis
            if (thorDeathsInRun_ == 0) {
                queueFrameUnlock(233); // Rey del Rango
            }
        }
        // Título, selección de Diario ($0004), intro o Game Over: invalidar línea base
        thorInitialized_ = false;
        thorSettleFrames_ = 0;
        return;
    }
    if (inMenu || !thorMapActive || ram[0x1996U] != 0U) {
        return;
    }

    const uint16_t maxHp = readWord(ram, 0x1A70U);
    if (maxHp < 0x0040U || maxHp > 0x03E7U) {
        thorInitialized_ = false;
        thorSettleFrames_ = 0;
        return;
    }
    const uint16_t curHp = readWord(ram, 0x1A72U);
    const uint16_t curSp = readWord(ram, 0x1A76U);
    const uint16_t room = readWord(ram, 0x0E40U);
    const uint8_t spirits = static_cast<uint8_t>(ram[0x0D7AU] & 0x0FU);
    const uint16_t activeSpirit = readWord(ram, 0x1AA4U);

    // Máscara de las 5 Armas Secretas Infinitas (uso == 0xFE en ranuras $0D82..$0D8E)
    uint8_t infMask = 0U;
    for (int i = 0; i < 7; ++i) {
        const uint16_t w = readWord(ram, static_cast<uint16_t>(0x0D82U + i * 2));
        const uint8_t wId = static_cast<uint8_t>(w >> 8);
        const uint8_t uses = static_cast<uint8_t>(w & 0xFFU);
        if (uses == 0xFEU) {
            if (wId == 0x07U) infMask |= (1U << 0); // Arco de Fuego Infinito
            if (wId == 0x0BU) infMask |= (1U << 1); // Hiperbomba Infinita
            if (wId == 0x0CU) infMask |= (1U << 2); // Arco Atómico Infinito
            if (wId == 0x08U) infMask |= (1U << 3); // Arco de Metal Infinito
            if (wId == 0x05U) infMask |= (1U << 4); // Espada Omega Infinita
        }
    }

    bool allMeat = true;
    for (int i = 0; i < 16; ++i) {
        if (ram[static_cast<uint16_t>(0x0D90U + i * 2)] != 0x21U) {
            allMeat = false;
            break;
        }
    }

    const uint8_t gBlue = ram[0x0DB6U];
    const uint8_t gRed = ram[0x0DB7U];
    const uint8_t gBlack = ram[0x0DB8U];
    const uint8_t gGreen = ram[0x0DB9U];

    // Esperar kBaselineSettleFrames fotogramas visibles estables tras cargar un Diario
    if (!thorInitialized_) {
        if (++thorSettleFrames_ < kBaselineSettleFrames) {
            return;
        }
        thorInitialized_ = true;
        thorPrevRoom_ = static_cast<int>(room);
        thorPrevHp_ = curHp;
        thorPrevSp_ = curSp;
        thorPrevSpirits_ = spirits;
        thorPrevInfMask_ = infMask;
        thorPrevGems_[0] = gBlue;
        thorPrevGems_[1] = gRed;
        thorPrevGems_[2] = gBlack;
        thorPrevGems_[3] = gGreen;
        thorPrevAllMeat_ = allMeat;
        return;
    }

    const uint8_t newSpirits = static_cast<uint8_t>(spirits & (~thorPrevSpirits_));
    const uint8_t newInf = static_cast<uint8_t>(infMask & (~thorPrevInfMask_));
    const int newSpiritsCount = popcount32(newSpirits);
    const int newInfCount = popcount32(newInf);
    const bool gemBulkJump =
        (gBlue > thorPrevGems_[0] && (gBlue - thorPrevGems_[0]) > 2U) ||
        (gRed > thorPrevGems_[1] && (gRed - thorPrevGems_[1]) > 2U) ||
        (gBlack > thorPrevGems_[2] && (gBlack - thorPrevGems_[2]) > 2U) ||
        (gGreen > thorPrevGems_[3] && (gGreen - thorPrevGems_[3]) > 2U);

    // Guardia física anti-carga de SRAM en caliente
    if (newSpiritsCount > 1 || newInfCount > 1 ||
        (newSpiritsCount >= 1 && newInfCount >= 1) || gemBulkJump) {
        thorPrevRoom_ = static_cast<int>(room);
        thorPrevHp_ = curHp;
        thorPrevSp_ = curSp;
        thorPrevSpirits_ = spirits;
        thorPrevInfMask_ = infMask;
        thorPrevGems_[0] = gBlue;
        thorPrevGems_[1] = gRed;
        thorPrevGems_[2] = gBlack;
        thorPrevGems_[3] = gGreen;
        thorPrevAllMeat_ = allMeat;
        return;
    }

    // 201..204: Los 4 Espíritus (transición real 0 -> 1 en $FF0D7A bits 0..3)
    if ((newSpirits & 0x01U) != 0U) queueFrameUnlock(201); // Dytto
    if ((newSpirits & 0x02U) != 0U) queueFrameUnlock(202); // Efreet
    if ((newSpirits & 0x04U) != 0U) queueFrameUnlock(203); // Shade
    if ((newSpirits & 0x08U) != 0U) queueFrameUnlock(204); // Bow

    // 221..224: Insignias de 15 gemas (transición real < 15 -> >= 15 en $FF0DB6..$FF0DB9)
    if (gBlue >= 15U && thorPrevGems_[0] < 15U) queueFrameUnlock(221);  // Zafiro
    if (gRed >= 15U && thorPrevGems_[1] < 15U) queueFrameUnlock(222);   // Topacio
    if (gBlack >= 15U && thorPrevGems_[2] < 15U) queueFrameUnlock(223); // Obsidiana
    if (gGreen >= 15U && thorPrevGems_[3] < 15U) queueFrameUnlock(224); // Esmeralda

    // 225..229: Las 5 Armas Secretas Infinitas (transición real 0 -> 1 en máscara de ranuras)
    if ((newInf & (1U << 0)) != 0U) queueFrameUnlock(225); // Arco de Fuego Infinito
    if ((newInf & (1U << 1)) != 0U) queueFrameUnlock(226); // Hiperbomba Infinita
    if ((newInf & (1U << 2)) != 0U) queueFrameUnlock(227); // Arco Atómico Infinito
    if ((newInf & (1U << 3)) != 0U) queueFrameUnlock(228); // Arco de Metal Infinito
    if ((newInf & (1U << 4)) != 0U) queueFrameUnlock(229); // Espada Omega Infinita

    // 231: Banquete real (16 carnes asadas 0x21 en $0D90..$0DAE)
    if (allMeat && !thorPrevAllMeat_) {
        queueFrameUnlock(231);
    }

    if (thorPrevHp_ > 0U && curHp == 0U) {
        ++thorDeathsInRun_;
    }

    if (static_cast<int>(room) != thorPrevRoom_) {
        thorRoomDamaged_ = false;
        thorRoomSummoned_ = (activeSpirit != 0U);
        thorRoomNonKnife_ = false;
    }
    if (thorPrevHp_ > 0U && curHp < thorPrevHp_) {
        thorRoomDamaged_ = true;
    }
    if (activeSpirit != 0U) {
        thorRoomSummoned_ = true;
    }

    thorPrevRoom_ = static_cast<int>(room);
    thorPrevHp_ = curHp;
    thorPrevSp_ = curSp;
    thorPrevSpirits_ = spirits;
    thorPrevInfMask_ = infMask;
    thorPrevGems_[0] = gBlue;
    thorPrevGems_[1] = gRed;
    thorPrevGems_[2] = gBlack;
    thorPrevGems_[3] = gGreen;
    thorPrevAllMeat_ = allMeat;
}

// ============================================================================
// LIGHT CRUSADER — Solo transiciones reales verificadas en WRAM
// ============================================================================
void AchievementEvaluator::evaluateLightCrusader(
    const std::array<uint8_t, 65536>& ram,
    int bgmId,
    bool inMenu
) {
    const uint16_t mainMode = readWord(ram, 0xEA04U);
    if (mainMode != 0x001CU && mainMode != 0x0020U) {
        if (lcInitialized_ && (mainMode == 0x0024U || mainMode == 0x0028U || bgmId == 0x9E) &&
            lcPrevFloor_ == 6) {
            queueFrameUnlock(325); // Ramiah (final visto)
        }
        // Título, pantalla de Cargar/Continuar SRAM, intro o Game Over: invalidar línea base
        // para que al cargar una partida guardada avanzada NUNCA salten logros acumulados.
        lcInitialized_ = false;
        lcSettleFrames_ = 0;
        return;
    }
    if (inMenu) {
        return;
    }

    const uint16_t room = readWord(ram, 0xF016U);
    const int floor = static_cast<int>((room >> 8) & 0xFFU);
    if (floor > 6) {
        return;
    }

    const uint8_t maxHpUnits = ram[0xEB00U];
    const uint16_t maxHp = static_cast<uint16_t>(std::max<int>(100, static_cast<int>(maxHpUnits) * 10));
    const uint16_t curHp = readWord(ram, 0xF010U);
    const uint8_t swords = ram[0xF134U];
    const uint8_t armors = ram[0xF135U];
    const uint8_t gauntlets = ram[0xF136U];
    const uint8_t specials = ram[0xF137U];

    // Esperar kBaselineSettleFrames fotogramas visibles estables tras iniciar o cargar partida SRAM
    if (!lcInitialized_) {
        if (++lcSettleFrames_ < kBaselineSettleFrames) {
            return;
        }
        lcInitialized_ = true;
        lcPrevRoom_ = static_cast<int>(room);
        lcPrevFloor_ = floor;
        lcPrevHp_ = curHp;
        lcPrevSwords_ = swords;
        lcPrevArmors_ = armors;
        lcPrevGauntlets_ = gauntlets;
        lcPrevSpecials_ = specials;
        return;
    }

    const uint8_t newSwords = static_cast<uint8_t>(swords & (~lcPrevSwords_));
    const uint8_t newArmors = static_cast<uint8_t>(armors & (~lcPrevArmors_));
    const uint8_t newGauntlets = static_cast<uint8_t>(gauntlets & (~lcPrevGauntlets_));
    const int totalNewEquip =
        popcount32(newSwords) + popcount32(newArmors) + popcount32(newGauntlets);

    // Guardia física anti-carga de SRAM en caliente: es imposible obtener 2 o más
    // piezas de equipo (espadas/armaduras/guanteletes) en el mismo fotograma (1/60 s).
    // Si ocurre, es una carga de partida guardada: re-capturamos línea base en silencio.
    if (totalNewEquip > 1) {
        lcPrevRoom_ = static_cast<int>(room);
        lcPrevFloor_ = floor;
        lcPrevHp_ = curHp;
        lcPrevSwords_ = swords;
        lcPrevArmors_ = armors;
        lcPrevGauntlets_ = gauntlets;
        lcPrevSpecials_ = specials;
        return;
    }

    // Pisos 1 al 6: solo al descender realmente del piso inmediatamente superior (N-1 -> N)
    // sin salto de equipo, evitando disparos al cargar partida o teletransportarse desde el pueblo.
    if (floor == lcPrevFloor_ + 1 && totalNewEquip == 0) {
        if (floor == 1) queueFrameUnlock(301);
        if (floor == 2) queueFrameUnlock(304);
        if (floor == 3) queueFrameUnlock(312);
        if (floor == 4) queueFrameUnlock(314);
        if (floor == 5) queueFrameUnlock(317);
        if (floor == 6) queueFrameUnlock(322);
    }

    // 326: Vida Máxima (transición real sin salto de carga)
    if (maxHpUnits >= 99U && curHp >= maxHp && lcPrevHp_ < maxHp &&
        (maxHp - lcPrevHp_) <= 200U && totalNewEquip == 0) {
        queueFrameUnlock(326);
    }

    // Espadas (transición real 0 -> 1 de una sola pieza en $FFF134 bits 1..7)
    if ((newSwords & (1U << 1)) != 0U) queueFrameUnlock(327); // Estoque
    if ((newSwords & (1U << 2)) != 0U) queueFrameUnlock(328); // Trueno
    if ((newSwords & (1U << 3)) != 0U) queueFrameUnlock(329); // Rayo
    if ((newSwords & (1U << 4)) != 0U) queueFrameUnlock(330); // Relayer
    if ((newSwords & (1U << 5)) != 0U) queueFrameUnlock(331); // Cristal
    if ((newSwords & (1U << 6)) != 0U) queueFrameUnlock(332); // Espada Sagrada
    if ((newSwords & (1U << 7)) != 0U) {
        queueFrameUnlock(333); // Light Crusader
        queueFrameUnlock(316); // Rey Garriott
    }

    // Armaduras (transición real 0 -> 1 de una sola pieza en $FFF135 bits 1..4)
    if ((newArmors & (1U << 1)) != 0U) queueFrameUnlock(334); // Cota de Malla
    if ((newArmors & (1U << 2)) != 0U) queueFrameUnlock(335); // Bronce
    if ((newArmors & (1U << 3)) != 0U) queueFrameUnlock(336); // Dragón
    if ((newArmors & (1U << 4)) != 0U) queueFrameUnlock(337); // Pidge

    // Guanteletes (transición real 0 -> 1 de una sola pieza en $FFF136 bits 1..4)
    if ((newGauntlets & (1U << 1)) != 0U) queueFrameUnlock(338); // Guanteletes
    if ((newGauntlets & (1U << 2)) != 0U) queueFrameUnlock(339); // Poder
    if ((newGauntlets & (1U << 3)) != 0U) queueFrameUnlock(340); // Kaiser
    if ((newGauntlets & (1U << 4)) != 0U) queueFrameUnlock(341); // Guantes de Hierro

    // Nota: $FFF137 NO almacena Sextante ni Cucharón (son flags de santuarios/teletransporte);
    // tampoco disparamos logros de jefe solo por cambiar de sala para evitar falsos positivos al salir sin derrotarlo.
    (void)specials;

    lcPrevRoom_ = static_cast<int>(room);
    lcPrevFloor_ = floor;
    lcPrevHp_ = curHp;
    lcPrevSwords_ = swords;
    lcPrevArmors_ = armors;
    lcPrevGauntlets_ = gauntlets;
    lcPrevSpecials_ = specials;
}

} // namespace soleil
