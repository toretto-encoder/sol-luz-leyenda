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
    pendingQueue_.clear();

    solPrevRoom_ = -1;
    solPrevMaxHp_ = 0;
    solPrevCurHp_ = 0;
    solPrevGold_ = 0;
    solPrevAnimals_ = 0;
    solRoomDamaged_ = false;
    solRoomJumped_ = false;
    solRoomThrewSword_ = false;
    solRoomUsedAnimal_ = false;
    solRoomUsedSlotB_ = false;
    solCourseActive_ = false;
    solCourseFrames_ = 0;
    solCourseClean_ = true;
    solBabelActive_ = false;
    solBabelClean_ = true;
    solBellyActive_ = false;
    solBellyClean_ = true;

    thorPrevRoom_ = -1;
    thorPrevHp_ = 0;
    thorPrevSp_ = 0;
    thorRoomDamaged_ = false;
    thorRoomSummoned_ = false;
    thorRoomNonKnife_ = false;
    thorDeathsInRun_ = 0;
    thorKillsInRun_ = 0;
    thorWeaponAttackMask_ = 0;

    lcPrevRoom_ = -1;
    lcPrevHp_ = 0;
    lcPrevSwords_ = 0;
    lcPrevArmors_ = 0;
    lcPrevGauntlets_ = 0;
    lcPrevSpecials_ = 0;
    lcVisitedBossRooms_ = 0;
}

void AchievementEvaluator::setCheatsActive(bool active) {
    if (active) {
        cheatsTainted_ = true;
    }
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

void AchievementEvaluator::unlock(int id) {
    if (id < 0 || id >= 512 || isUnlocked(id)) {
        return;
    }
    unlockedBits_[static_cast<size_t>(id >> 6)] |= (1ULL << (id & 63));
    pendingQueue_.push_back(id);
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
    if (graceFrames_ > 0) {
        --graceFrames_;
        return;
    }

    const auto& ram = bus.workRam();
    const int bgmId = audio.getBgmState().trackId;
    const bool inMenu = (vdp.getInGameMenuHintMode() != 0);

    switch (gameId) {
        case GameId::Soleil:
            evaluateSoleil(ram, bgmId, inMenu);
            break;
        case GameId::StoryOfThor:
            evaluateThor(ram, bgmId, inMenu);
            break;
        case GameId::LightCrusader:
            evaluateLightCrusader(ram, bgmId, inMenu);
            break;
        default:
            break;
    }
}

// ============================================================================
// SOLEIL (Crusader of Centy) — 79 logros oficiales RetroAchievements (101..179)
// ============================================================================
void AchievementEvaluator::evaluateSoleil(
    const std::array<uint8_t, 65536>& ram,
    int bgmId,
    bool inMenu
) {
    const uint16_t maxHp = readWord(ram, 0xFE60U);
    const uint16_t curHp = readWord(ram, 0xFE62U);
    const uint16_t room = readWord(ram, 0xFE76U);

    // Validar que estamos en partida real
    if (inMenu || maxHp < 8U || maxHp > 0x0040U || curHp > maxHp || room > 0x008CU) {
        return;
    }

    const uint16_t gold = readWord(ram, 0xFE66U);
    const uint32_t rawInv =
        (static_cast<uint32_t>(readWord(ram, 0xFE6AU)) << 16) |
        static_cast<uint32_t>(readWord(ram, 0xFE6CU));
    const uint32_t animals = (rawInv >> 5) & 0x7FFFU;
    const uint16_t slotA = readWord(ram, 0xFE72U);
    const uint16_t slotB = readWord(ram, 0xFE74U);

    // Flags oficiales de Soleil ($FFC500..$FFC53F)
    auto flagBit = [&](int flagId) -> bool {
        const uint16_t byteOff = static_cast<uint16_t>(0xC500U + (flagId >> 3));
        return (ram[byteOff] & (1U << (flagId & 7))) != 0U;
    };

    // Al cambiar de sala, reiniciar contadores de reto sin daño/restricciones
    if (static_cast<int>(room) != solPrevRoom_) {
        // Comprobar si acabamos de vencer a un jefe al salir de su arena o al subir su flag
        if (solPrevRoom_ == 0x78 && !solRoomDamaged_) {
            // Baron (0x78) derrotado sin daño
            unlock(127); // A True Robber Baron
        }
        if (solPrevRoom_ == 0x39 && !solRoomDamaged_ && !solRoomJumped_) {
            // Octopus (0x39)
            unlock(106); // An Octopus's Garden
        }
        if ((solPrevRoom_ == 0x58 || solPrevRoom_ == 0x02) && room == 0x8C &&
            !solRoomDamaged_ && !solRoomUsedAnimal_ && !solRoomThrewSword_) {
            // Leviathan (0x58 -> 0x8C fin combate)
            unlock(110); // Heroic Son
        }
        if (solPrevRoom_ == 0x24 && !solRoomDamaged_ && !solRoomThrewSword_) {
            // Roxie (0x24)
            unlock(108); // Wireframe Roxie
        }
        if (solPrevRoom_ == 0x7A && !solRoomDamaged_ && !solRoomUsedAnimal_) {
            unlock(123); // An All-Watchful Eye
        }
        if (solPrevRoom_ == 0x7B && !solRoomDamaged_ && !solRoomUsedSlotB_) {
            unlock(124); // Daft Hands
        }
        if (solPrevRoom_ == 0x7C && !solRoomDamaged_ && !solRoomUsedSlotB_) {
            unlock(122); // Silence is Golden
        }
        if (solPrevRoom_ == 0x7D && !solRoomDamaged_) {
            unlock(121); // Watch Your Steps
        }
        if (solPrevRoom_ == 0x7E && !solRoomDamaged_ && !solRoomUsedSlotB_) {
            unlock(126); // Genki-Dama
        }
        if (solPrevRoom_ == 0x7F && !solRoomDamaged_) {
            unlock(111); // Warrior of the Heavens (Maldra)
        }

        // Seguimiento de circuitos de entrenamiento (Rafresa)
        if (room == 0x0C || room == 0x0D || room == 0x0E) {
            solCourseActive_ = true;
            solCourseFrames_ = 0;
            solCourseClean_ = true;
        } else if (room == 0x01 || room == 0x00) {
            solCourseActive_ = false;
        }

        // Torre de Babel
        if (room == 0x22) {
            solBabelActive_ = true;
            solBabelClean_ = (slotA != 0U && slotB == 0U);
        }

        // Interior del Monstruo (Dahlia Valley -> Corazón 0x81)
        if (room == 0x80) {
            solBellyActive_ = true;
            solBellyClean_ = true;
        } else if (room == 0x81 && solBellyActive_ && solBellyClean_) {
            unlock(119); // Into the Belly of the Beast
            solBellyActive_ = false;
        }

        solRoomDamaged_ = false;
        solRoomJumped_ = false;
        solRoomThrewSword_ = false;
        solRoomUsedAnimal_ = (slotA != 0U || slotB != 0U);
        solRoomUsedSlotB_ = (slotB != 0U);
    }

    // Seguimiento frame a frame dentro de la sala actual
    if (solPrevCurHp_ > 0U && curHp < solPrevCurHp_) {
        solRoomDamaged_ = true;
        solCourseClean_ = false;
        solBellyClean_ = false;
    }
    if (slotA != 0U || slotB != 0U) {
        solRoomUsedAnimal_ = true;
    }
    if (slotB != 0U) {
        solRoomUsedSlotB_ = true;
        solBabelClean_ = false;
    }
    if (solCourseActive_) {
        ++solCourseFrames_;
    }

    // 101: Link Can't Do That (aprender a lanzar espada)
    if (flagBit(0x02) || flagBit(0x03)) unlock(101);
    // 102: Move Like Mario (aprender a saltar)
    if (flagBit(0x04) || flagBit(0x05)) unlock(102);
    // 166: Harder, Better, Faster, Stronger (aprender a cargar objetos)
    if (flagBit(0x06) || flagBit(0x07)) unlock(166);

    // 103: Made of Money (1000 Malis)
    if (gold >= 1000U) unlock(103);

    // Animales reclutados ($FFFE6A..$FFFE6D bits 5..19)
    // Orden de los 15 animales en el inventario de Soleil
    if ((animals & (1U << 0)) != 0U) unlock(104); // 104: Who Let The Dogs Out? (Perro Ciro)
    if ((animals & (1U << 1)) != 0U) unlock(167); // 167: Chilly Weapon (Pingüino)
    if ((animals & (1U << 2)) != 0U) unlock(161); // 161: Edgar (Huevo Bomba)
    if ((animals & (1U << 3)) != 0U) unlock(162); // 162: Kitty (Gato)
    if ((animals & (1U << 4)) != 0U) {
        if (!solRoomThrewSword_) unlock(117);     // 117: Feet of Fire (León sin lanzar espada)
    }
    if ((animals & (1U << 5)) != 0U) unlock(168); // 168: Rebound Cecil (Ardilla)
    if ((animals & (1U << 6)) != 0U) unlock(169); // 169: Inspiration Worm (Oruga)
    if ((animals & (1U << 7)) != 0U) unlock(163); // 163: Batty (Murciélago)
    if ((animals & (1U << 8)) != 0U) unlock(164); // 164: Wong (Mapache)
    if ((animals & (1U << 9)) != 0U) unlock(171); // 171: Loch Ness (Dinosaurio)
    if ((animals & (1U << 10)) != 0U) unlock(173); // 173: Creature of the Seas (Leviatán)
    if ((animals & (1U << 11)) != 0U) unlock(174); // 174: Metamorphosis in Technique (Mariposa)
    if ((animals & (1U << 12)) != 0U && (solPrevAnimals_ & (1U << 12)) == 0U) {
        unlock(178); // 178: Super Crusader Kart (Guepardo)
    }
    // 165: Noah's Ark (los 15 animales)
    if (popcount32(animals) >= 15) unlock(165);

    // Jefes por flag de derrota verificado
    if (flagBit(0x31) && (room == 0x41 || room == 0x74) && !solRoomDamaged_) {
        unlock(107); // 107: Every Day I'm Shuffling (Patoso / Shuffler)
    }
    if (flagBit(0xD3) && (room == 0x42 || room == 0x75) && !solRoomDamaged_ && !solRoomUsedSlotB_ && !solRoomJumped_) {
        unlock(116); // 116: You Shall Be My Puppet! (Maestro Marioneta)
    }

    // Medallas de entrenamiento y Espada Sagrada
    if (flagBit(0x10)) {
        unlock(128); // 128: Bronze Medal
        if (solCourseActive_ && solCourseClean_ && solCourseFrames_ <= (85 * 60) && !solRoomUsedAnimal_) {
            unlock(112); // 112: Beginner Sprinter (<= 1:25)
        }
    }
    if (flagBit(0x11)) {
        unlock(129); // 129: Silver Medal
        if (solCourseActive_ && solCourseClean_ && !solRoomUsedAnimal_) {
            unlock(113); // 113: Intermediate Denizen
        }
    }
    if (flagBit(0x12)) {
        unlock(130); // 130: Gold Medal
        if (solCourseActive_ && solCourseClean_) {
            unlock(114); // 114: Expert Traverser
        }
    }
    if (flagBit(0x13)) unlock(131); // 131: Holy Sword

    // Objetos clave de historia
    if (flagBit(0x50)) unlock(170); // 170: Unhindered Mind (Polvo del Despertar)
    if (flagBit(0x58)) unlock(172); // 172: To Grow Beyond (Semilla Planta Gigante)
    if (flagBit(0x60)) unlock(175); // 175: Temporal Footwear (Botas Mágicas)
    if (flagBit(0x68)) unlock(176); // 176: Grendel Horn (Cuerno de Monstruo)

    // Manzanas Doradas (detectadas al aumentar maxHp $FFFE60 en cada zona)
    if (solPrevMaxHp_ >= 8U && maxHp > solPrevMaxHp_) {
        switch (room) {
            case 0x01: case 0x04: unlock(132); break; // Soleil Town
            case 0x05: unlock(133); break;            // Playground (comprada)
            case 0x06: unlock(134); break;            // Playground (árbol)
            case 0x08: case 0x09: unlock(135); break; // Castle (Bath Toy)
            case 0x0C: case 0x0D: unlock(136); break; // Rafflesia
            case 0x1C: unlock(137); break;            // Anemone Beach
            case 0x1D: case 0x57: unlock(138); break; // Anemone Windy Cliff
            case 0x14: case 0x15:
                if (isUnlocked(139)) unlock(179); else unlock(139); // Hot Daisy (1ª y 2ª)
                break;
            case 0x19: case 0x1A: unlock(140); break; // Hot Iris
            case 0x20: unlock(141); break;            // Squirrel's Cave
            case 0x28: case 0x29: unlock(142); break; // Camellia Desert
            case 0x30: case 0x31: unlock(143); break; // Root Temple
            case 0x27: unlock(144); break;            // Heaven
            case 0x6A: case 0x6B:
                unlock(145);                          // Black Night Flying Apple
                if (!solRoomDamaged_) unlock(120);    // Swordkinesis
                break;
            default: break;
        }
    }
    // 146: A Crusader Full of Life (todas las manzanas doradas -> maxHp == 0x40)
    if (maxHp >= 0x0040U) {
        unlock(146);
    }

    // Bolsas de dinero (detectadas al recoger +100/+200 Malis en cada zona)
    if (solPrevGold_ > 0U && gold >= solPrevGold_ + 50U) {
        ++solMoneyBagCount_;
        switch (room) {
            case 0x01: case 0x05: unlock(147); break; // Soleil Town & Playground
            case 0x0C: case 0x0D: unlock(148); break; // Rafflesia
            case 0x10: case 0x11: unlock(149); break; // Dahlia Valley
            case 0x1C: case 0x1D: unlock(150); break; // Anemone Beach
            case 0x14: unlock(151); break;            // Hot Daisy
            case 0x15: unlock(152); break;            // Burn Daisy
            case 0x19: unlock(153); break;            // Iris
            case 0x28: unlock(154); break;            // Camellia Desert
            case 0x2E: unlock(155); break;            // Freesia
            case 0x30: unlock(156); break;            // Root Temple
            case 0x22: case 0x23: unlock(157); break; // Tower of Babel
            case 0x27: unlock(158); break;            // Heaven
            case 0x2A: case 0x2B: unlock(159); break; // Camellia Temple
            default: break;
        }
        if (solMoneyBagCount_ >= 28U) {
            unlock(160); // 160: Greedy Boy
        }
    }

    // 177: Welcome to a New World (créditos / final del juego)
    if (bgmId == 0x99 || bgmId == 0x9A) {
        unlock(177);
    }

    solPrevRoom_ = static_cast<int>(room);
    solPrevMaxHp_ = maxHp;
    solPrevCurHp_ = curHp;
    solPrevGold_ = gold;
    solPrevAnimals_ = animals;
}

// ============================================================================
// THE STORY OF THOR (Beyond Oasis) — 33 logros oficiales RA (201..233)
// ============================================================================
void AchievementEvaluator::evaluateThor(
    const std::array<uint8_t, 65536>& ram,
    int bgmId,
    bool inMenu
) {
    const uint16_t state = readWord(ram, 0x10AEU);
    if (inMenu || (state != 0x0008U && state != 0x000CU)) {
        // Detectar pantalla final / créditos (Rank-King y The Savior of Oasis)
        if (state == 0x0014U || state == 0x0018U || bgmId == 0x011E || bgmId == 0x011F) {
            if (thorPrevRoom_ == 0x0B0F || thorPrevRoom_ == 0x0C15) {
                unlock(210); // 210: The Savior of Oasis
                if (thorDeathsInRun_ == 0) {
                    unlock(233); // 233: Rank-King
                }
            }
        }
        return;
    }

    const uint16_t maxHp = readWord(ram, 0x1A70U);
    if (maxHp < 0x0040U || maxHp > 0x03E7U) {
        return;
    }
    const uint16_t curHp = readWord(ram, 0x1A72U);
    const uint16_t curSp = readWord(ram, 0x1A76U);
    const uint16_t room = readWord(ram, 0x0E40U);
    const uint8_t spirits = ram[0x0D7AU];
    const uint16_t activeSpirit = readWord(ram, 0x1AA4U);
    const uint8_t equippedWeapon = ram[0x0D80U];

    // 201..204: Los 4 Espíritus
    if ((spirits & 0x01U) != 0U) unlock(201); // 201: Water Fairy (Dytto)
    if ((spirits & 0x02U) != 0U) unlock(202); // 202: Fire Djinn (Efreet)
    if ((spirits & 0x04U) != 0U) unlock(203); // 203: Shadow Creeps (Shade)
    if ((spirits & 0x08U) != 0U) unlock(204); // 204: Carnivorous Plant (Bow)

    // 205..209: 5 Objetos Clave de Historia ($FF0D7E / flags de inventario clave)
    const uint16_t keyFlags = readWord(ram, 0x0D7EU);
    if ((keyFlags & 0x0001U) != 0U) unlock(205); // 205: An Elder Sister's Memento (Gwyn's Pendant)
    if ((keyFlags & 0x0002U) != 0U) unlock(206); // 206: Warp Zone (Warp Key)
    if ((keyFlags & 0x0004U) != 0U) unlock(207); // 207: Another Elder Sister's Memento (Spirit Ring)
    if ((keyFlags & 0x0008U) != 0U) unlock(208); // 208: Pandora Box (Large Cube)
    if ((keyFlags & 0x0010U) != 0U) unlock(209); // 209: A Younger Sister's Amulet (Charm Amulet)

    // 221..224: Las 4 Insignias de Gemas (15 gemas de cada color)
    if (ram[0x0DB6U] >= 15U) unlock(221); // 221: Sapphire Badge (15 azules)
    if (ram[0x0DB7U] >= 15U) unlock(222); // 222: Topaze Badge (15 rojas)
    if (ram[0x0DB8U] >= 15U) unlock(223); // 223: Obsidian Badge (15 negras)
    if (ram[0x0DB9U] >= 15U) unlock(224); // 224: Emerald Badge (15 verdes)

    // 225..229: Las 5 Armas Secretas Infinitas (uso == 0xFE en ranuras $0D82..$0D8E)
    for (int i = 0; i < 7; ++i) {
        const uint16_t w = readWord(ram, static_cast<uint16_t>(0x0D82U + i * 2));
        const uint8_t wId = static_cast<uint8_t>(w >> 8);
        const uint8_t uses = static_cast<uint8_t>(w & 0xFFU);
        if (uses == 0xFEU) {
            if (wId == 0x07U) unlock(225); // 225: Ghost Rider (Infinite Fire Bow)
            if (wId == 0x0BU) unlock(226); // 226: Cliffhanger (Infinite Hyper Bomb)
            if (wId == 0x0CU) unlock(227); // 227: Grand Line (Infinite Atomic Bow)
            if (wId == 0x08U) unlock(228); // 228: Water Fallen (Infinite Metal Bow)
            if (wId == 0x05U) unlock(229); // 229: Bloody Palace (Infinite Omega Sword)
        }
    }

    // 231: Royal Feast (los 16 espacios de inventario llenos de Carne Asada 0x21)
    bool allMeat = true;
    for (int i = 0; i < 16; ++i) {
        if (ram[static_cast<uint16_t>(0x0D90U + i * 2)] != 0x21U) {
            allMeat = false;
            break;
        }
    }
    if (allMeat) {
        unlock(231); // 231: Royal Feast
    }

    // 232: The Thousand and One Fights (contador oficial de enemigos derrotados >= 1001)
    const uint16_t officialKills = readWord(ram, 0x0DBCU);
    if (officialKills >= 1001U || thorKillsInRun_ >= 1001) {
        unlock(232);
    }

    // Seguimiento de muertes y restricciones de jefe sin daño / sin espíritus / solo daga
    if (thorPrevHp_ > 0U && curHp == 0U) {
        ++thorDeathsInRun_;
    }

    if (static_cast<int>(room) != thorPrevRoom_) {
        // Evaluar si acabamos de superar una sala de jefe cumpliendo sus restricciones exactas
        if (thorPrevRoom_ == 0x0001 && !thorRoomDamaged_) {
            unlock(211); // 211: Make Way for Prince Ali!
        }
        if (thorPrevRoom_ == 0x0306 && !thorRoomDamaged_) {
            unlock(212); // 212: Piece of Crab Cake (Crab Nabber)
        }
        if (thorPrevRoom_ == 0x0407 && !thorRoomDamaged_ && !thorRoomSummoned_) {
            unlock(213); // 213: Skull-Buster (Black Skull)
        }
        if ((thorPrevRoom_ == 0x050A || thorPrevRoom_ == 0x0A00) && !thorRoomDamaged_ && !thorRoomSummoned_) {
            unlock(214); // 214: Let's Rock (Rock Golem)
        }
        if (thorPrevRoom_ == 0x0704 && !thorRoomDamaged_ && !thorRoomSummoned_) {
            unlock(215); // 215: Twin Snakes (Giant Snake)
        }
        if (thorPrevRoom_ == 0x0807 && !thorRoomDamaged_ && !thorRoomSummoned_) {
            unlock(216); // 216: The Way of the Dragon (Red Dragon)
        }
        if (thorPrevRoom_ == 0x0908 && !thorRoomDamaged_ && !thorRoomSummoned_ && !thorRoomNonKnife_) {
            unlock(217); // 217: Anti-Magical (Grand Wizard)
        }
        if (thorPrevRoom_ == 0x0B0F && !thorRoomDamaged_ && !thorRoomSummoned_ && !thorRoomNonKnife_) {
            unlock(218); // 218: Paranormal Entity (Non-Entity)
        }
        if (thorPrevRoom_ == 0x0C14 && !thorRoomDamaged_ && !thorRoomSummoned_ && !thorRoomNonKnife_) {
            unlock(219); // 219: Rivals Clash (Silver Armlet)
        }
        if (thorPrevRoom_ == 0x0C15 && !thorRoomDamaged_ && !thorRoomSummoned_ && !thorRoomNonKnife_) {
            unlock(220); // 220: Final Fantasy (Agito)
        }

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
    if (equippedWeapon >= 0x02U && equippedWeapon <= 0x0CU) {
        thorRoomNonKnife_ = true;
    }

    // 230: Weapon Mastery (seguimiento de uso de tipos de arma en una sesión)
    if (equippedWeapon <= 0x01U) thorWeaponAttackMask_ |= (1U << 0);      // Knife/Kick
    else if (equippedWeapon <= 0x05U) thorWeaponAttackMask_ |= (1U << 1); // Sword
    else if (equippedWeapon <= 0x08U || equippedWeapon == 0x0CU) thorWeaponAttackMask_ |= (1U << 2); // Bow
    else if (equippedWeapon <= 0x0BU) thorWeaponAttackMask_ |= (1U << 3); // Bomb
    if ((thorWeaponAttackMask_ & 0x0FU) == 0x0FU && officialKills >= 25U) {
        unlock(230); // 230: Weapon Mastery
    }

    thorPrevRoom_ = static_cast<int>(room);
    thorPrevHp_ = curHp;
    thorPrevSp_ = curSp;
}

// ============================================================================
// LIGHT CRUSADER — 44 logros oficiales RetroAchievements (301..344)
// ============================================================================
void AchievementEvaluator::evaluateLightCrusader(
    const std::array<uint8_t, 65536>& ram,
    int bgmId,
    bool inMenu
) {
    const uint16_t mainMode = readWord(ram, 0xEA04U);
    if (inMenu || (mainMode != 0x001CU && mainMode != 0x0020U)) {
        // Detectar final / créditos tras Ramiah (P6)
        if ((mainMode == 0x0024U || mainMode == 0x0028U || bgmId == 0x9E) &&
            ((lcPrevRoom_ >> 8) == 6)) {
            unlock(325); // 325: Ramiah (Derrotado y final visto)
        }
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

    // 301, 304, 312, 314, 317, 322: Pisos 1 al 6
    if (floor >= 1) unlock(301); // Floor 1
    if (floor >= 2) unlock(304); // Floor 2
    if (floor >= 3) unlock(312); // Floor 3
    if (floor >= 4) unlock(314); // Floor 4
    if (floor >= 5) unlock(317); // Floor 5
    if (floor >= 6) unlock(322); // Floor 6

    // 326: Maximum Life (vida máxima llena)
    if (maxHpUnits >= 99U && curHp >= maxHp) {
        unlock(326);
    }

    // 327..333: Las 7 Espadas ($FFF134 bits 1..7)
    const uint8_t swords = ram[0xF134U];
    if ((swords & (1U << 1)) != 0U) unlock(327); // Rapier (Estoque)
    if ((swords & (1U << 2)) != 0U) unlock(328); // Thunder (Trueno)
    if ((swords & (1U << 3)) != 0U) unlock(329); // Lightning (Rayo)
    if ((swords & (1U << 4)) != 0U) unlock(330); // Relayer
    if ((swords & (1U << 5)) != 0U) unlock(331); // Crystal (Cristal)
    if ((swords & (1U << 6)) != 0U) unlock(332); // Holy Sword (Espada Sagrada)
    if ((swords & (1U << 7)) != 0U) {
        unlock(333); // Light Crusader (Espada)
        unlock(316); // King Garriott (derrotado y obtenida la Light Crusader)
    }

    // 334..337: Las 4 Armaduras ($FFF135 bits 1..4)
    const uint8_t armors = ram[0xF135U];
    if ((armors & (1U << 1)) != 0U) unlock(334); // Chain Mail (Cota de Malla)
    if ((armors & (1U << 2)) != 0U) unlock(335); // Bronze (Bronce)
    if ((armors & (1U << 3)) != 0U) unlock(336); // Dragon (Dragón)
    if ((armors & (1U << 4)) != 0U) unlock(337); // Pidge

    // 338..341: Los 4 Guanteletes ($FFF136 bits 1..4)
    const uint8_t gauntlets = ram[0xF136U];
    if ((gauntlets & (1U << 1)) != 0U) unlock(338); // Gauntlets (Guanteletes)
    if ((gauntlets & (1U << 2)) != 0U) unlock(339); // Power (Poder)
    if ((gauntlets & (1U << 3)) != 0U) unlock(340); // Kaiser
    if ((gauntlets & (1U << 4)) != 0U) unlock(341); // Iron Gloves (Guantes de Hierro)

    // 343..344: Objetos especiales ($FFF137: Sextante y Cucharón)
    const uint8_t specials = ram[0xF137U];
    if ((specials & (1U << 0)) != 0U) unlock(343); // Sextant (Sextante)
    if ((specials & (1U << 1)) != 0U) unlock(344); // Ladle (Cucharón)

    // 306..309: Los 4 Orbes elementales (Piso 2, flags de orbes en $FFF050/$FFF056)
    const uint8_t orbFlags = ram[0xF056U];
    if ((orbFlags & 0x01U) != 0U) unlock(306); // Red Orb
    if ((orbFlags & 0x02U) != 0U) unlock(307); // Green Orb
    if ((orbFlags & 0x04U) != 0U) unlock(308); // Blue Orb
    if ((orbFlags & 0x08U) != 0U) unlock(309); // Yellow Orb

    // Jefes de Light Crusader: al superar su sala de jefe y avanzar a la siguiente estancia/piso
    if (static_cast<int>(room) != lcPrevRoom_ && lcPrevRoom_ >= 0) {
        switch (lcPrevRoom_) {
            case 0x0109: unlock(302); break; // Mother Pod (P1)
            case 0x010F: unlock(303); break; // Red Dragon (P1)
            case 0x020A: unlock(305); break; // Man Eater (P2)
            case 0x0214: unlock(310); break; // Genie (P2)
            case 0x0218: unlock(311); break; // Water Dragon Rider (P2)
            case 0x030D: unlock(313); break; // Giant Spider (P3)
            case 0x0306: unlock(342); break; // Goblin Tournament (Ciudad Goblin P3)
            case 0x042C: unlock(315); break; // Giant Scorpion (P4-2C)
            case 0x051A: unlock(318); break; // Giant Worm (P5)
            case 0x0531: unlock(319); break; // Red Dragon II (P5-31)
            case 0x0538: unlock(320); break; // Tank (P5-38)
            case 0x052A: unlock(321); break; // Giant Slime / Masa (P5-2A)
            case 0x0608: unlock(323); break; // Necromancer (P6)
            case 0x0610: unlock(324); break; // Fairy King (P6)
            default: break;
        }
    }

    lcPrevRoom_ = static_cast<int>(room);
    lcPrevHp_ = curHp;
    lcPrevSwords_ = swords;
    lcPrevArmors_ = armors;
    lcPrevGauntlets_ = gauntlets;
    lcPrevSpecials_ = specials;
}

} // namespace soleil
