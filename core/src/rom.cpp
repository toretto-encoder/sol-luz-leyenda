#include "soleil/rom.h"

#include <algorithm>
#include <cctype>
#include <cstdio>

namespace soleil {

bool RomImage::isSmdFormat(const uint8_t* data, size_t size) {
    return size >= 512 + 16384 &&
           ((size - 512) % 16384 == 0) &&
           data[8] == 0xAA &&
           data[9] == 0xBB;
}

std::vector<uint8_t> RomImage::decodeSmd(const uint8_t* data, size_t size) {
    const size_t blockCount = (size - 512) / 16384;
    std::vector<uint8_t> out(blockCount * 16384, 0);

    for (size_t b = 0; b < blockCount; ++b) {
        const uint8_t* src = data + 512 + b * 16384;
        uint8_t* dst = out.data() + b * 16384;
        for (size_t i = 0; i < 8192; ++i) {
            dst[i * 2 + 0] = src[8192 + i];
            dst[i * 2 + 1] = src[i];
        }
    }
    return out;
}

std::string RomImage::readAsciiTrimmed(const std::vector<uint8_t>& buf, size_t offset, size_t len) {
    if (offset + len > buf.size()) {
        return {};
    }
    std::string s;
    s.reserve(len);
    for (size_t i = 0; i < len; ++i) {
        const unsigned char c = buf[offset + i];
        s.push_back((c >= 32 && c <= 126) ? static_cast<char>(c) : ' ');
    }
    while (!s.empty() && s.back() == ' ') {
        s.pop_back();
    }
    size_t start = 0;
    while (start < s.size() && s[start] == ' ') {
        ++start;
    }
    return s.substr(start);
}

uint16_t RomImage::readBe16(const std::vector<uint8_t>& buf, size_t offset) {
    if (offset + 1 >= buf.size()) {
        return 0;
    }
    return static_cast<uint16_t>((static_cast<uint16_t>(buf[offset]) << 8) | buf[offset + 1]);
}

uint32_t RomImage::readBe32(const std::vector<uint8_t>& buf, size_t offset) {
    if (offset + 3 >= buf.size()) {
        return 0;
    }
    return (static_cast<uint32_t>(buf[offset]) << 24) |
           (static_cast<uint32_t>(buf[offset + 1]) << 16) |
           (static_cast<uint32_t>(buf[offset + 2]) << 8) |
           static_cast<uint32_t>(buf[offset + 3]);
}

bool RomImage::loadFromBytes(const uint8_t* data, size_t size, std::string& errorOut) {
    clear();

    if (data == nullptr || size < 0x200) {
        errorOut = "Archivo demasiado pequeno para ser una ROM de Mega Drive.";
        return false;
    }

    if (size > 8U * 1024U * 1024U) {
        errorOut = "Archivo demasiado grande para una ROM de Mega Drive.";
        return false;
    }

    const bool smd = isSmdFormat(data, size);
    if (smd) {
        data_ = decodeSmd(data, size);
    } else {
        data_.assign(data, data + size);
    }

    // Asegurar tamano par para lecturas de 16 bits del 68000
    if ((data_.size() & 1U) != 0U) {
        data_.push_back(0xFF);
    }

    RomHeader h{};
    h.wasSmdInterleaved = smd;
    h.sizeBytes = data_.size();
    h.consoleName = readAsciiTrimmed(data_, 0x100, 16);
    h.copyright = readAsciiTrimmed(data_, 0x110, 16);
    h.domesticTitle = readAsciiTrimmed(data_, 0x120, 48);
    h.overseasTitle = readAsciiTrimmed(data_, 0x150, 48);
    h.serial = readAsciiTrimmed(data_, 0x180, 14);
    h.headerChecksum = readBe16(data_, 0x18E);
    h.romStart = readBe32(data_, 0x1A0);
    h.romEnd = readBe32(data_, 0x1A4);
    h.regionCodes = readAsciiTrimmed(data_, 0x1F0, 16);

    h.initialSp = readBe32(data_, 0x00);
    h.initialPc = readBe32(data_, 0x04);
    h.hIntVector = readBe32(data_, 0x70);
    h.vIntVector = readBe32(data_, 0x78);

    if (data_[0x1B0] == 'R' && data_[0x1B1] == 'A') {
        h.hasSram = true;
        h.sramType = data_[0x1B2];
        h.sramStart = readBe32(data_, 0x1B4);
        h.sramEnd = readBe32(data_, 0x1B8);
    }

    // Comprobar firma basica de Sega Mega Drive / Genesis
    std::string upperConsole = h.consoleName;
    std::transform(upperConsole.begin(), upperConsole.end(), upperConsole.begin(),
                   [](unsigned char c) { return static_cast<char>(std::toupper(c)); });
    if (upperConsole.find("SEGA") == std::string::npos) {
        clear();
        errorOut = "El archivo no tiene cabecera valida de Sega Mega Drive (falta firma SEGA).";
        return false;
    }

    // Calcular checksum oficial de Mega Drive (palabras big-endian desde 0x200)
    uint32_t sum = 0;
    for (size_t i = 0x200; i + 1 < data_.size(); i += 2) {
        sum = (sum + readBe16(data_, i)) & 0xFFFFU;
    }
    h.calculatedChecksum = static_cast<uint16_t>(sum);
    h.checksumValid = (h.calculatedChecksum == h.headerChecksum);

    // Detectar PAL (Europa 'E' sin 'U'/'J')
    const bool hasE = (h.regionCodes.find('E') != std::string::npos);
    const bool hasU = (h.regionCodes.find('U') != std::string::npos);
    const bool hasJ = (h.regionCodes.find('J') != std::string::npos);
    h.isPal = hasE && !hasU && !hasJ;

    // Detectar Soleil / Crusader of Centy / Ragnacenty
    std::string upperTitle = h.overseasTitle + " " + h.domesticTitle;
    std::transform(upperTitle.begin(), upperTitle.end(), upperTitle.begin(),
                   [](unsigned char c) { return static_cast<char>(std::toupper(c)); });
    h.isSoleil = (upperTitle.find("SOLEIL") != std::string::npos) ||
                 (upperTitle.find("CENTY") != std::string::npos) ||
                 (upperTitle.find("RAGNA") != std::string::npos);

    header_ = h;
    loaded_ = true;
    errorOut.clear();
    return true;
}

void RomImage::clear() {
    data_.clear();
    header_ = RomHeader{};
    loaded_ = false;
}

bool RomImage::isLoaded() const {
    return loaded_;
}

const RomHeader& RomImage::header() const {
    return header_;
}

const std::vector<uint8_t>& RomImage::bytes() const {
    return data_;
}

uint8_t RomImage::read8(uint32_t address) const {
    if (!loaded_ || data_.empty()) {
        return 0xFF;
    }
    const size_t offset = static_cast<size_t>(address) % data_.size();
    return data_[offset];
}

uint16_t RomImage::read16(uint32_t address) const {
    const uint32_t aligned = address & ~1U;
    const uint16_t hi = read8(aligned);
    const uint16_t lo = read8(aligned + 1U);
    return static_cast<uint16_t>((hi << 8) | lo);
}

uint32_t RomImage::read32(uint32_t address) const {
    const uint32_t aligned = address & ~1U;
    const uint32_t hi = read16(aligned);
    const uint32_t lo = read16(aligned + 2U);
    return (hi << 16) | lo;
}

void RomImage::patchWord16(uint32_t address, uint16_t value) {
    const uint32_t aligned = address & ~1U;
    if (!loaded_ || static_cast<size_t>(aligned + 1U) >= data_.size()) {
        return;
    }
    const uint16_t oldVal = readBe16(data_, aligned);
    if (oldVal == value) {
        return;
    }
    data_[aligned] = static_cast<uint8_t>(value >> 8);
    data_[aligned + 1U] = static_cast<uint8_t>(value & 0xFFU);

    // Mantener valido el checksum en memoria ($018E) para que la autocomprobacion
    // de arranque de Soleil nunca falle tras reiniciar.
    if (aligned >= 0x200U && data_.size() > 0x18FU) {
        const uint16_t oldSum = readBe16(data_, 0x18EU);
        const uint16_t newSum = static_cast<uint16_t>((oldSum + value - oldVal) & 0xFFFFU);
        data_[0x18EU] = static_cast<uint8_t>(newSum >> 8);
        data_[0x18FU] = static_cast<uint8_t>(newSum & 0xFFU);
    }
}

void RomImage::applySoleilRuntimePatches(bool expandSprites, int hudOffsetY) {
    if (!loaded_ || !header_.isSoleil || data_.size() < 0x40000U) {
        return;
    }

    // 1) Emisores de piezas de sprite (Patron A: cmpi.w #minX,d2; ble; cmpi.w #minY,d3; ble;
    //    cmpi.w #maxX,d2; bge; cmpi.w #maxY,d3; bge). Evita que sprites como la vaca o NPCs
    //    se corten o desaparezcan fuera del marco 4:3 (320x224).
    static constexpr uint32_t kPatternAAddrs[] = {0x00BA8CU, 0x00D4CAU, 0x019528U};
    for (uint32_t base : kPatternAAddrs) {
        if (read16(base + 0U) == 0x0C42U &&
            read16(base + 4U) == 0x6F00U &&
            read16(base + 8U) == 0x0C43U &&
            read16(base + 12U) == 0x6F00U &&
            read16(base + 16U) == 0x0C42U &&
            read16(base + 20U) == 0x6C00U &&
            read16(base + 24U) == 0x0C43U &&
            read16(base + 28U) == 0x6C00U) {
            patchWord16(base + 2U,  expandSprites ? 0x0028U : 0x0060U); // min rawX (-88px / -32px)
            patchWord16(base + 10U, expandSprites ? 0x0038U : 0x0060U); // min rawY (-72px / -32px)
            patchWord16(base + 18U, expandSprites ? 0x01F8U : 0x01C0U); // max rawX (+376px / +320px)
            patchWord16(base + 26U, expandSprites ? 0x0188U : 0x0160U); // max rawY (+264px / +224px)
        }
    }

    // 2) Comprobadores de visibilidad por entidad (Patron B: addi.w #margin,dX/dY;
    //    sub.w ($A4F2),dX; sub.w ($A4F6),dY; cmpi.w #maxX,dX; bcc; cmpi.w #maxY,dY; bcc)
    static constexpr uint32_t kPatternBAddrs[] = {
        0x020F2EU, 0x02178CU, 0x02260AU, 0x02287CU, 0x024142U,
        0x02620CU, 0x02657AU, 0x02672AU, 0x0267A2U, 0x02B67CU
    };
    for (uint32_t base : kPatternBAddrs) {
        const bool isD0D1 = (read16(base + 0U) == 0x0640U && read16(base + 4U) == 0x0641U &&
                             read16(base + 8U) == 0x9078U && read16(base + 10U) == 0xA4F2U &&
                             read16(base + 12U) == 0x9278U && read16(base + 14U) == 0xA4F6U &&
                             read16(base + 16U) == 0x0C40U && read16(base + 20U) == 0x6400U &&
                             read16(base + 24U) == 0x0C41U && read16(base + 28U) == 0x6400U);
        const bool isD2D3 = (read16(base + 0U) == 0x0642U && read16(base + 4U) == 0x0643U &&
                             read16(base + 8U) == 0x9478U && read16(base + 10U) == 0xA4F2U &&
                             read16(base + 12U) == 0x9678U && read16(base + 14U) == 0xA4F6U &&
                             read16(base + 16U) == 0x0C42U && read16(base + 20U) == 0x6400U &&
                             read16(base + 24U) == 0x0C43U && read16(base + 28U) == 0x6400U);
        if (isD0D1 || isD2D3) {
            patchWord16(base + 2U,  expandSprites ? 0x0060U : 0x0040U); // margen X (96px / 64px)
            patchWord16(base + 6U,  expandSprites ? 0x0060U : 0x0040U); // margen Y (96px / 64px)
            patchWord16(base + 18U, expandSprites ? 0x0200U : 0x01C0U); // rango X (512px / 448px)
            patchWord16(base + 26U, expandSprites ? 0x01A0U : 0x0160U); // rango Y (416px / 352px)
        }
    }

    // 3) Posicion vertical del HUD (manzana, corazones, oro y barra secundaria):
    //    En 8:7 (-19px) y 1:1 (-37px) lo sube hasta el borde superior de la pantalla.
    const int shiftY = std::clamp(hudOffsetY, 0, 48);
    struct HudYEntry {
        uint32_t immAddr;
        uint16_t origY;
    };
    static constexpr HudYEntry kHudYEntries[] = {
        {0x006F6EU, 0x0088U}, // Icono de manzana
        {0x006F84U, 0x0090U}, // Contador x0 + fila de corazones + MAX
        {0x007028U, 0x0088U}, // Icono de moneda + digitos de oro
        {0x007058U, 0x00A8U}, // Icono de barra secundaria / jefe
        {0x00707AU, 0x00B0U}  // Contador y barra secundaria / jefe
    };
    for (const auto& entry : kHudYEntries) {
        if (read16(entry.immAddr - 2U) == 0x363CU && read16(entry.immAddr - 6U) == 0x343CU) {
            patchWord16(entry.immAddr, static_cast<uint16_t>(entry.origY - shiftY));
        }
    }
}

std::string RomImage::summaryLine() const {
    if (!loaded_) {
        return "Sin ROM cargada";
    }
    char hexBuf[16];
    std::snprintf(hexBuf, sizeof(hexBuf), "0x%04X", header_.headerChecksum);

    const std::string title = !header_.overseasTitle.empty()
                                  ? header_.overseasTitle
                                  : (!header_.domesticTitle.empty() ? header_.domesticTitle : "MEGA DRIVE");
    const std::string regionLabel = header_.isPal ? "PAL 50Hz" : "NTSC 60Hz";
    const size_t sizeKb = header_.sizeBytes / 1024U;
    const std::string checksumLabel = header_.checksumValid ? "OK" : "Aviso";

    return title + " (" + regionLabel + ") | " + std::to_string(sizeKb) + " KB | Checksum " +
           checksumLabel + " (" + hexBuf + ")";
}

} // namespace soleil
