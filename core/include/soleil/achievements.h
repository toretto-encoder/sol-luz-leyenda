#pragma once

#include "soleil/rom.h"

#include <array>
#include <cstdint>
#include <vector>

namespace soleil {

class MemoryBus;
class Vdp;
class AudioSubsystem;

/**
 * Evaluador nativo estrictamente de solo lectura para los 156 logros oficiales
 * de RetroAchievements:
 * - Soleil (Crusader of Centy): IDs 101..179 (79 logros, 452 pts)
 * - The Story of Thor (Beyond Oasis): IDs 201..233 (33 logros, 405 pts)
 * - Light Crusader: IDs 301..344 (44 logros, 290 pts)
 *
 * Opera a 60 Hz sobre WRAM sin modificar jamas el estado de la consola ni
 * afectar el rendimiento de renderizado o audio.
 */
class AchievementEvaluator {
public:
    void resetSession(int graceFrames = 90);
    void setCheatsActive(bool active);
    void setTaintedSramSlotMask(uint32_t mask);
    void setAlreadyUnlockedIds(const std::vector<int>& ids);

    void tickFrame(
        GameId gameId,
        const MemoryBus& bus,
        const Vdp& vdp,
        const AudioSubsystem& audio
    );

    std::vector<int> drainNewlyUnlocked();

private:
    static uint16_t readWord(const std::array<uint8_t, 65536>& ram, uint16_t addr);
    static int popcount32(uint32_t v);
    void queueFrameUnlock(int id);
    bool isUnlocked(int id) const;
    void invalidateGameBaseline(GameId gameId);

    void evaluateSoleil(
        const std::array<uint8_t, 65536>& ram,
        int bgmId,
        bool inMenu
    );
    void evaluateThor(
        const std::array<uint8_t, 65536>& ram,
        int bgmId,
        bool inMenu,
        bool thorMapActive
    );
    void evaluateLightCrusader(
        const std::array<uint8_t, 65536>& ram,
        int bgmId,
        bool inMenu
    );

    static constexpr int kBaselineSettleFrames = 20;

    int graceFrames_{90};
    bool cheatsTainted_{false};
    uint32_t taintedSramSlotMask_{0};

    // Bitset para IDs 0..511
    std::array<uint64_t, 8> unlockedBits_{};
    std::vector<int> frameUnlocks_;
    std::vector<int> pendingQueue_;

    // Estado de seguimiento por fotograma — Soleil
    bool solInitialized_{false};
    int solSettleFrames_{0};
    int solPrevRoom_{-1};
    int solPrevBgmId_{-1};
    uint16_t solPrevMaxHp_{0};
    uint16_t solPrevCurHp_{0};
    uint16_t solPrevGold_{0};
    uint32_t solPrevAnimals_{0};
    bool solPrevSwordThrow_{false};
    bool solPrevJump_{false};
    bool solPrevCarry_{false};
    bool solPrevPatoso_{false};
    bool solPrevMarioneta_{false};
    uint32_t solMoneyBagCount_{0};
    bool solRoomDamaged_{false};
    bool solRoomJumped_{false};
    bool solRoomThrewSword_{false};
    bool solRoomUsedAnimal_{false};
    bool solRoomUsedSlotB_{false};
    bool solBellyActive_{false};
    bool solBellyClean_{true};

    // Estado de seguimiento por fotograma — The Story of Thor
    bool thorInitialized_{false};
    int thorSettleFrames_{0};
    int thorPrevRoom_{-1};
    uint16_t thorPrevHp_{0};
    uint16_t thorPrevSp_{0};
    uint8_t thorPrevSpirits_{0};
    uint8_t thorPrevInfMask_{0};
    uint8_t thorPrevGems_[4]{0, 0, 0, 0};
    bool thorPrevAllMeat_{false};
    bool thorRoomDamaged_{false};
    bool thorRoomSummoned_{false};
    bool thorRoomNonKnife_{false};
    int thorDeathsInRun_{0};
    uint32_t thorWeaponAttackMask_{0};

    // Estado de seguimiento por fotograma — Light Crusader
    bool lcInitialized_{false};
    int lcSettleFrames_{0};
    int lcPrevRoom_{-1};
    int lcPrevFloor_{-1};
    uint16_t lcPrevHp_{0};
    uint8_t lcPrevSwords_{0};
    uint8_t lcPrevArmors_{0};
    uint8_t lcPrevGauntlets_{0};
    uint8_t lcPrevSpecials_{0};
};

} // namespace soleil
