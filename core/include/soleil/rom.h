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

    std::string summaryLine() const;

private:
    struct RuntimeWordPatch {
        uint32_t address{0};
        uint16_t originalValue{0};
        uint16_t extendedValue{0};
    };

    void scanSoleilSpritePatches();
    void patchWord16(uint32_t address, uint16_t value);
    static bool isSmdFormat(const uint8_t* data, size_t size);
    static std::vector<uint8_t> decodeSmd(const uint8_t* data, size_t size);
    static std::string readAsciiTrimmed(const std::vector<uint8_t>& buf, size_t offset, size_t len);
    static uint16_t readBe16(const std::vector<uint8_t>& buf, size_t offset);
    static uint32_t readBe32(const std::vector<uint8_t>& buf, size_t offset);

    std::vector<uint8_t> data_;
    size_t sizeMask_{0};
    std::vector<RuntimeWordPatch> soleilSpritePatches_;
    RomHeader header_{};
    bool loaded_{false};
};

} // namespace soleil
