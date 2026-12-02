#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace soleil {

enum class GameId : uint8_t {
    Unknown = 0,
    Soleil = 1,
    StoryOfThor = 2,
    LightCrusader = 3
};

struct RomHeader {
    std::string consoleName;
    std::string copyright;
    std::string domesticTitle;
    std::string overseasTitle;
    std::string serial;
    std::string regionCodes;
    std::string ioSupport;

    uint16_t headerChecksum{0};
    uint16_t calculatedChecksum{0};
    bool checksumValid{false};

    uint32_t romStart{0};
    uint32_t romEnd{0};
    uint32_t initialSp{0};
    uint32_t initialPc{0};
    uint32_t hIntVector{0};
    uint32_t vIntVector{0};

    bool hasSram{false};
    uint8_t sramType{0};
    uint32_t sramStart{0};
    uint32_t sramEnd{0};

    bool isPal{false};
    bool wasSmdInterleaved{false};
    bool hasSixButton{false};
    GameId gameId{GameId::Unknown};
    bool isSoleil{false};
    size_t sizeBytes{0};
};

class RomImage {
public:
    bool loadFromBytes(const uint8_t* data, size_t size, std::string& errorOut);
    void clear();

    bool isLoaded() const;
    const RomHeader& header() const;
    const std::vector<uint8_t>& bytes() const;

    uint8_t read8(uint32_t address) const;
    uint16_t read16(uint32_t address) const;
    uint32_t read32(uint32_t address) const;

    // Parches en memoria (nunca modifican el archivo en disco) para modos extendidos de Soleil:
    // - Amplia los limites de recorte de sprites (evita popping en 16:9, 8:7 y 1:1)
    // - Ancla el HUD arriba del todo en 8:7 y 1:1
    void applySoleilRuntimePatches(bool expandSprites, int hudOffsetY);

    // Datos y parches en memoria para The Story of Thor (nunca modifican el archivo en disco):
    // - Amplia los 9 recortadores de sprites para 16:9, 8:7 y 1:1
    // - Instala trampolines seguros de camara extendida y salto de zonas Debug
    struct ThorZoneEntry {
        uint16_t roomId{0};
        uint16_t spawnX{160};
        uint16_t spawnY{144};
        std::string name;
    };
    void applyThorRuntimePatches(bool expandSprites);
    const std::vector<ThorZoneEntry>& thorZones() const;
    bool findThorZone(int roomId, ThorZoneEntry& out) const;

    // Datos y parches en memoria para Light Crusader (nunca modifican el archivo en disco):
    // - Lee la tabla oficial de 8 plantas y 360 salas en 0x007152
    // - Omite el bucle redundante de checksum en arranque
    struct LightCrusaderRoomEntry {
        uint16_t roomId{0};
        uint16_t spawnX{0x0080};
        uint16_t spawnY{0x0080};
        std::string name;
    };
    struct LightCrusaderMapMarker {
        uint8_t floor{0};
        uint8_t room{0};
        int16_t screenX{0};
        int16_t screenY{0};
        char glyph{0}; // 'S' = guardado (C001), 'H' = fuente curativa (3003)
    };
    void applyLightCrusaderRuntimePatches();
    const std::vector<LightCrusaderRoomEntry>& lightCrusaderRooms() const;
    const std::vector<LightCrusaderMapMarker>& lightCrusaderMapMarkers() const;
    bool findLightCrusaderRoom(int roomId, LightCrusaderRoomEntry& out) const;

    std::string summaryLine() const;

private:
    struct RuntimeWordPatch {
        uint32_t address{0};
        uint16_t originalValue{0};
        uint16_t extendedValue{0};
    };

    void scanSoleilSpritePatches();
    void scanThorData();
    void scanLightCrusaderData();
    void patchWord16(uint32_t address, uint16_t value);
    static bool isSmdFormat(const uint8_t* data, size_t size);
    static std::vector<uint8_t> decodeSmd(const uint8_t* data, size_t size);
    static std::string readAsciiTrimmed(const std::vector<uint8_t>& buf, size_t offset, size_t len);
    static uint16_t readBe16(const std::vector<uint8_t>& buf, size_t offset);
    static uint32_t readBe32(const std::vector<uint8_t>& buf, size_t offset);

    std::vector<uint8_t> data_;
    size_t sizeMask_{0};
    std::vector<RuntimeWordPatch> soleilSpritePatches_;
    std::vector<RuntimeWordPatch> thorSpritePatches_;
    std::vector<ThorZoneEntry> thorZones_;
    std::vector<LightCrusaderRoomEntry> lightCrusaderRooms_;
    std::vector<LightCrusaderMapMarker> lightCrusaderMapMarkers_;
    bool thorHooksInstalled_{false};
    RomHeader header_{};
    bool loaded_{false};
};

} // namespace soleil
