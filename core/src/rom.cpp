#include "soleil/rom.h"

#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstring>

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
    h.ioSupport = readAsciiTrimmed(data_, 0x190, 16);
    h.romStart = readBe32(data_, 0x1A0);
    h.romEnd = readBe32(data_, 0x1A4);
    h.regionCodes = readAsciiTrimmed(data_, 0x1F0, 16);
    h.hasSixButton = (h.ioSupport.find('6') != std::string::npos);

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

    // Detectar PAL (tanto formato clasico 'E' sin 'U'/'J' como mascara hexadecimal de Sega 1994+:
    // '8' = Europa PAL en Story of Thor, 'A' = Europa/Asia PAL en Light Crusader).
    bool isPalRegion = false;
    if (h.regionCodes.size() == 1U) {
        const char rc = static_cast<char>(std::toupper(static_cast<unsigned char>(h.regionCodes[0])));
        if (rc == 'E') {
            isPalRegion = true;
        } else if ((rc >= '0' && rc <= '9') || (rc >= 'A' && rc <= 'F')) {
            const int mask = (rc <= '9') ? (rc - '0') : (10 + (rc - 'A'));
            const bool euPal = (mask & 0x08) != 0;
            const bool usNtsc = (mask & 0x04) != 0;
            const bool jpNtsc = (mask & 0x01) != 0;
            isPalRegion = euPal && !usNtsc && !jpNtsc;
        }
    } else {
        const bool hasE = (h.regionCodes.find('E') != std::string::npos);
        const bool hasU = (h.regionCodes.find('U') != std::string::npos);
        const bool hasJ = (h.regionCodes.find('J') != std::string::npos);
        isPalRegion = hasE && !hasU && !hasJ;
    }
    h.isPal = isPalRegion;

    // Detectar juego de la trilogia "Sol, Luz y Leyenda"
    std::string upperTitle = h.overseasTitle + " " + h.domesticTitle;
    std::transform(upperTitle.begin(), upperTitle.end(), upperTitle.begin(),
                   [](unsigned char c) { return static_cast<char>(std::toupper(c)); });
    if (upperTitle.find("SOLEIL") != std::string::npos ||
        upperTitle.find("CENTY") != std::string::npos ||
        upperTitle.find("RAGNA") != std::string::npos) {
        h.gameId = GameId::Soleil;
    } else if (upperTitle.find("STORY OF THOR") != std::string::npos ||
               upperTitle.find("BEYOND OASIS") != std::string::npos ||
               upperTitle.find("THOR") != std::string::npos) {
        h.gameId = GameId::StoryOfThor;
    } else if (upperTitle.find("LIGHT CRUSADER") != std::string::npos) {
        h.gameId = GameId::LightCrusader;
        // Fase 7L: habilitar mando de 6 botones para accesos directos X (Mapa), Y (Inventario) y Z (Magia)
        h.hasSixButton = true;
    } else {
        h.gameId = GameId::Unknown;
    }
    h.isSoleil = (h.gameId == GameId::Soleil);

    header_ = h;
    const size_t sz = data_.size();
    sizeMask_ = (sz > 0U && (sz & (sz - 1U)) == 0U) ? (sz - 1U) : 0U;
    loaded_ = true;
    if (header_.isSoleil) {
        scanSoleilSpritePatches();
    } else if (header_.gameId == GameId::StoryOfThor) {
        scanThorData();
    } else if (header_.gameId == GameId::LightCrusader) {
        scanLightCrusaderData();
    }
    errorOut.clear();
    return true;
}

void RomImage::clear() {
    data_.clear();
    sizeMask_ = 0;
    soleilSpritePatches_.clear();
    thorSpritePatches_.clear();
    thorZones_.clear();
    lightCrusaderRooms_.clear();
    thorHooksInstalled_ = false;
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
    const size_t offset = (sizeMask_ != 0U)
                              ? (static_cast<size_t>(address) & sizeMask_)
                              : (static_cast<size_t>(address) % data_.size());
    return data_[offset];
}

uint16_t RomImage::read16(uint32_t address) const {
    if (!loaded_ || data_.empty()) {
        return 0xFFFF;
    }
    const uint32_t aligned = address & ~1U;
    if (static_cast<size_t>(aligned) + 1U < data_.size()) {
        const uint8_t* p = data_.data() + aligned;
        return static_cast<uint16_t>((static_cast<uint16_t>(p[0]) << 8) | p[1]);
    }
    const uint16_t hi = read8(aligned);
    const uint16_t lo = read8(aligned + 1U);
    return static_cast<uint16_t>((hi << 8) | lo);
}

uint32_t RomImage::read32(uint32_t address) const {
    if (!loaded_ || data_.empty()) {
        return 0xFFFFFFFFU;
    }
    const uint32_t aligned = address & ~1U;
    if (static_cast<size_t>(aligned) + 3U < data_.size()) {
        const uint8_t* p = data_.data() + aligned;
        return (static_cast<uint32_t>(p[0]) << 24) |
               (static_cast<uint32_t>(p[1]) << 16) |
               (static_cast<uint32_t>(p[2]) << 8) |
               static_cast<uint32_t>(p[3]);
    }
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

void RomImage::scanSoleilSpritePatches() {
    soleilSpritePatches_.clear();
    if (!loaded_ || !header_.isSoleil || data_.size() < 0x40000U) {
        return;
    }

    // Correccion de bug original de Soleil (1994): en Pueblo de Iris (Sala 0x19, script 0x0150F0),
    // la chica fuera de la casa de Ciro (0x015144: 0001 0018 0002 0000) llama al grupo 0x18 que
    // comparte puntero 0x1C6CAE con el grupo 0x19 (casa de Ciro), por lo que B628=0x0002 mostraba
    // por error el dialogo del perro Ciro ("CIRO: No me gustan los heroes...") en lugar del texto
    // ininteligible humano "<F3>" (B628=0x0001). Ciro dentro de la casa (0x01520E) queda intacto.
    if (data_.size() > 0x01514CU &&
        read16(0x015144U) == 0x0001U &&
        read16(0x015146U) == 0x0018U &&
        read16(0x015148U) == 0x0002U &&
        read16(0x01514AU) == 0x0000U) {
        patchWord16(0x015148U, 0x0001U);
    }

    // Correccion en memoria de saltos de linea mal partidos en textos castellanos de Soleil (Fase 8K):
    // 1) Sala 0x6E (0x1CE26E): "tienes una buena espada, ¡por\n" (29 car. -> partia "po / r")
    //    -> "tienes una buena espada,\n¡por " (misma longitud exacta, 2 bytes).
    if (data_.size() > 0x1CE290U &&
        data_[0x1CE285U] == 0x3FU && data_[0x1CE286U] == 0x00U &&
        data_[0x1CE287U] == 0x55U && data_[0x1CE288U] == 0x34U &&
        data_[0x1CE289U] == 0x33U && data_[0x1CE28AU] == 0x36U &&
        data_[0x1CE28BU] == 0xFEU) {
        data_[0x1CE286U] = 0xFEU;
        data_[0x1CE28BU] = 0x00U;
    }
    // 2) Sala 0x85 Iglesia pasado (0x1D0062, 0x1D01C6, 0x1D033A):
    //    "Intenté hablarle, pero no hubo\nrespuesta. Probablemente\nya esté muerto.\n" (30 car. -> "hu / bo")
    //    -> "Intenté hablarle, pero no\nhubo respuesta.\nProbablemente ya esté\nmuerto.\n" (exactamente 72 B).
    static constexpr uint32_t kSoleilHuboTexts[3] = {0x1D0062U, 0x1D01C6U, 0x1D033AU};
    for (uint32_t base : kSoleilHuboTexts) {
        if (data_.size() > base + 72U &&
            data_[base + 25U] == 0x00U && data_[base + 26U] == 0x2CU &&
            data_[base + 27U] == 0x39U && data_[base + 28U] == 0x26U &&
            data_[base + 29U] == 0x33U && data_[base + 30U] == 0xFEU &&
            data_[base + 41U] == 0x00U && data_[base + 55U] == 0xFEU &&
            data_[base + 63U] == 0x00U) {
            data_[base + 25U] = 0xFEU;
            data_[base + 30U] = 0x00U;
            data_[base + 41U] = 0xFEU;
            data_[base + 55U] = 0x00U;
            data_[base + 63U] = 0xFEU;
        }
    }

    const uint32_t scanEnd = static_cast<uint32_t>(std::min<size_t>(data_.size(), 0x40000U));
    auto addPatch = [this](uint32_t addr, uint16_t origVal, uint16_t extVal) {
        soleilSpritePatches_.push_back(RuntimeWordPatch{addr, origVal, extVal});
    };

    for (uint32_t base = 0x200U; base + 36U <= scanEnd; base += 2U) {
        const uint16_t w0 = read16(base);

        // 1) Patron A — Emisores de piezas de sprite (0x00BA8C, 0x00D4CA, 0x019528):
        //    cmpi.w #$0060,d2; ble.w; cmpi.w #$0060,d3; ble.w;
        //    cmpi.w #$01C0,d2; bge.w; cmpi.w #$0160,d3; bge.w
        if (w0 == 0x0C42U &&
            read16(base + 2U) == 0x0060U &&
            read16(base + 4U) == 0x6F00U &&
            read16(base + 8U) == 0x0C43U &&
            read16(base + 10U) == 0x0060U &&
            read16(base + 12U) == 0x6F00U &&
            read16(base + 16U) == 0x0C42U &&
            read16(base + 18U) == 0x01C0U &&
            read16(base + 20U) == 0x6C00U &&
            read16(base + 24U) == 0x0C43U &&
            read16(base + 26U) == 0x0160U &&
            read16(base + 28U) == 0x6C00U) {
            addPatch(base + 2U,  0x0060U, 0x0024U); // min rawX (-92px, siempre > 0 para evitar mascara X=0)
            addPatch(base + 10U, 0x0060U, 0x0030U); // min rawY (-80px)
            addPatch(base + 18U, 0x01C0U, 0x01F8U); // max rawX (+376px, < 512)
            addPatch(base + 26U, 0x0160U, 0x0190U); // max rawY (+272px, seguro en tabla $FFBC00)
            continue;
        }

        // 2) Patron B — Todos los comprobadores de visibilidad por entidad (52 en la ROM):
        //    addi.w #mX,dX; addi.w #mY,dY; sub.w ($A4F2).w,dX; sub.w ($A4F6).w,dY;
        //    cmpi.w #limX,dX; bcc(.w/.s); cmpi.w #limY,dY; bcc(.w/.s)
        const bool isD0D1 = (w0 == 0x0640U &&
                             read16(base + 4U) == 0x0641U &&
                             read16(base + 8U) == 0x9078U && read16(base + 10U) == 0xA4F2U &&
                             read16(base + 12U) == 0x9278U && read16(base + 14U) == 0xA4F6U &&
                             read16(base + 16U) == 0x0C40U);
        const bool isD2D3 = (w0 == 0x0642U &&
                             read16(base + 4U) == 0x0643U &&
                             read16(base + 8U) == 0x9478U && read16(base + 10U) == 0xA4F2U &&
                             read16(base + 12U) == 0x9678U && read16(base + 14U) == 0xA4F6U &&
                             read16(base + 16U) == 0x0C42U);
        if (isD0D1 || isD2D3) {
            const uint16_t br1 = read16(base + 20U);
            if ((br1 & 0xFF00U) == 0x6400U) {
                const uint32_t off2 = (br1 == 0x6400U) ? 24U : 22U;
                const uint16_t expectedCmp2 = isD0D1 ? 0x0C41U : 0x0C43U;
                const uint16_t br2 = read16(base + off2 + 4U);
                if (read16(base + off2) == expectedCmp2 && (br2 & 0xFF00U) == 0x6400U) {
                    const uint16_t mX = read16(base + 2U);
                    const uint16_t mY = read16(base + 6U);
                    const uint16_t limX = read16(base + 18U);
                    const uint16_t limY = read16(base + off2 + 2U);
                    if (mX <= 0x0080U && mY <= 0x0080U &&
                        limX >= 0x0140U && limX <= 0x0240U &&
                        limY >= 0x00E0U && limY <= 0x01E0U) {
                        // +64px a cada lado en X (cubre 16:9 +/-53px con holgura)
                        // +48px arriba y abajo en Y (cubre 1:1 +/-37px con holgura)
                        addPatch(base + 2U,        mX,   static_cast<uint16_t>(mX + 0x0040U));
                        addPatch(base + 6U,        mY,   static_cast<uint16_t>(mY + 0x0030U));
                        addPatch(base + 18U,       limX, static_cast<uint16_t>(limX + 0x0080U));
                        addPatch(base + off2 + 2U, limY, static_cast<uint16_t>(limY + 0x0060U));
                        continue;
                    }
                }
            }
        }

        // 3) Patron C — Comprobadores con d4 de objetos/estatuas/NPCs del pueblo (0x02EE6E, 0x02EF68):
        //    move.w d2,d4; sub.w ($A4F2).w,d4; addi.w #mX,d4; cmpi.w #limX,d4; bcc.w;
        //    move.w d3,d4; sub.w ($A4F6).w,d4; addi.w #mY,d4; cmpi.w #limY,d4; bcc.w
        if (w0 == 0x3802U &&
            read16(base + 2U) == 0x9878U && read16(base + 4U) == 0xA4F2U &&
            read16(base + 6U) == 0x0644U &&
            read16(base + 10U) == 0x0C44U &&
            read16(base + 14U) == 0x6400U &&
            read16(base + 18U) == 0x3803U &&
            read16(base + 20U) == 0x9878U && read16(base + 22U) == 0xA4F6U &&
            read16(base + 24U) == 0x0644U &&
            read16(base + 28U) == 0x0C44U &&
            read16(base + 32U) == 0x6400U) {
            const uint16_t mX = read16(base + 8U);
            const uint16_t limX = read16(base + 12U);
            const uint16_t mY = read16(base + 26U);
            const uint16_t limY = read16(base + 30U);
            addPatch(base + 8U,  mX,   static_cast<uint16_t>(mX + 0x0040U));
            addPatch(base + 12U, limX, static_cast<uint16_t>(limX + 0x0080U));
            addPatch(base + 26U, mY,   static_cast<uint16_t>(mY + 0x0030U));
            addPatch(base + 30U, limY, static_cast<uint16_t>(limY + 0x0060U));
            continue;
        }

        // 4) Patron D — Subrutina compartida de visibilidad de NPCs/objetos (0x02EF24):
        //    moveq #0,d0; cmpi.w #-$40,d2; ble.w; cmpi.w #$0180,d2; bge.w;
        //    cmpi.w #-$40,d3; ble.w; cmpi.w #$0120,d3; bge.w
        if (w0 == 0x7000U &&
            read16(base + 2U) == 0x0C42U && read16(base + 4U) == 0xFFC0U &&
            read16(base + 6U) == 0x6F00U &&
            read16(base + 10U) == 0x0C42U && read16(base + 12U) == 0x0180U &&
            read16(base + 14U) == 0x6C00U &&
            read16(base + 18U) == 0x0C43U && read16(base + 20U) == 0xFFC0U &&
            read16(base + 22U) == 0x6F00U &&
            read16(base + 26U) == 0x0C43U && read16(base + 28U) == 0x0120U &&
            read16(base + 30U) == 0x6C00U) {
            addPatch(base + 4U,  0xFFC0U, 0xFF80U); // min X: -64 -> -128
            addPatch(base + 12U, 0x0180U, 0x01C0U); // max X: +384 -> +448
            addPatch(base + 20U, 0xFFC0U, 0xFF90U); // min Y: -64 -> -112
            addPatch(base + 28U, 0x0120U, 0x0150U); // max Y: +288 -> +336
            continue;
        }
    }
}

void RomImage::applySoleilRuntimePatches(bool expandSprites, int hudOffsetY) {
    if (!loaded_ || !header_.isSoleil || data_.size() < 0x40000U) {
        return;
    }

    // 0) Desactivar el bloqueo por pantalla roja de checksum en arranque (0x000328..0x000352):
    //    RomImage ya valido el checksum oficial al cargar la ROM; si el usuario cambia de
    //    relacion de aspecto durante los primeros 2.5s de arranque, el bucle del 68000 ya habria
    //    sumado los bytes anteriores y compararia contra el nuevo $018E mostrando pantalla roja.
    for (uint32_t addr = 0x0200U; addr + 10U <= 0x0800U; addr += 2U) {
        if (read16(addr) == 0x41F8U &&
            read16(addr + 2U) == 0x018EU &&
            read16(addr + 4U) == 0xB250U &&
            read16(addr + 6U) == 0x6600U) {
            patchWord16(addr + 6U, 0x4E71U); // nop
            patchWord16(addr + 8U, 0x4E71U); // nop
            if (addr >= 0x0222U &&
                read16(addr - 0x22U) == 0x41F8U &&
                read16(addr - 0x20U) == 0x01A4U) {
                patchWord16(addr - 0x22U, 0x6000U); // bra.w +$2A -> salta el bucle redundante
                patchWord16(addr - 0x20U, 0x002AU);
            }
            break;
        }
    }

    // 1) Parches de recorte/visibilidad de sprites y entidades (Patrones A, B, C y D)
    for (const auto& patch : soleilSpritePatches_) {
        patchWord16(patch.address, expandSprites ? patch.extendedValue : patch.originalValue);
    }

    // 2) Posicion vertical del HUD (manzana azul, corazones, oro y barras secundarias):
    //    En 8:7 (-19px) y 1:1 (-37px) lo sube alineado hasta el borde superior de la pantalla.
    const int shiftY = std::clamp(hudOffsetY, 0, 48);
    struct HudYEntry {
        uint32_t immAddr;
        uint16_t origY;
    };
    static constexpr HudYEntry kHudYEntries[] = {
        {0x006F6CU, 0x0088U}, // Icono de manzana azul (move.w #$0088,d3 en 0x006F6A)
        {0x006F84U, 0x0090U}, // Contador x0 + fila de corazones + MAX
        {0x007028U, 0x0088U}, // Icono de moneda + digitos de oro
        {0x007058U, 0x00A8U}, // Icono de barra secundaria / jefe
        {0x00707CU, 0x00B0U}, // Contador y barra secundaria / jefe (move.w #$00B0,d3 en 0x00707A)
        {0x0070C8U, 0x00A8U}, // Barra secundaria alternativa
        {0x007130U, 0x0090U}  // Indicador HUD derecho
    };
    for (const auto& entry : kHudYEntries) {
        if (read16(entry.immAddr - 2U) == 0x363CU && read16(entry.immAddr - 6U) == 0x343CU) {
            patchWord16(entry.immAddr, static_cast<uint16_t>(entry.origY - shiftY));
        }
    }

    // 3) Trampolin One Shot para Soleil (0x01C506 -> 0x1F7C00):
    //    Lee el registro virtual universal $00A130DE (0 = normal, 1 = enemigos/jefes mueren de 1 golpe).
    //    Intercepta la resta universal de HP de entidades en $FFC800 (respetando entidades invencibles $FFFF).
    if (data_.size() >= 0x1F8000U &&
        read16(0x01C506U) == 0x4268U && read16(0x01C508U) == 0x0024U &&
        read16(0x01C50AU) == 0x9168U && read16(0x01C50CU) == 0x0002U) {
        bool stubFree = true;
        for (uint32_t a = 0x1F7C00U; a < 0x1F7C28U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                stubFree = false;
                break;
            }
        }
        if (stubFree) {
            static constexpr uint16_t kSoleilOneShotStub[] = {
                // 0x1F7C00:
                0x4268U, 0x0024U,                   // clr.w  $0024(a0)
                0x4A79U, 0x00A1U, 0x30DEU,          // tst.w  ($00A130DE).l
                0x670CU,                            // beq.s  +12 (0x1F7C18)
                0x0C68U, 0xFFFFU, 0x0002U,          // cmpi.w #$FFFF, $0002(a0)
                0x6704U,                            // beq.s  +4  (0x1F7C18)
                0x3028U, 0x0002U,                   // move.w $0002(a0), d0 (1-hit kill)
                // normal (0x1F7C18):
                0x9168U, 0x0002U,                   // sub.w  d0, $0002(a0)
                0x4EF9U, 0x0001U, 0xC50EU           // jmp    ($0001C50E).l
            };
            for (size_t i = 0; i < sizeof(kSoleilOneShotStub) / sizeof(kSoleilOneShotStub[0]); ++i) {
                patchWord16(0x1F7C00U + static_cast<uint32_t>(i * 2U), kSoleilOneShotStub[i]);
            }
            patchWord16(0x01C506U, 0x4EF9U);
            patchWord16(0x01C508U, 0x001FU);
            patchWord16(0x01C50AU, 0x7C00U);
            patchWord16(0x01C50CU, 0x4E71U);
        }
    }

    // 4) Ordenacion Y de sprites sin envoltorio en franja superior mdY < 0 de 1:1 / 8:7 (Fase 8O):
    //    En 0x01957E y 0x0306C4, Soleil hacia `andi.w #$01FF, d5; lsl.w #6, d5`. Las entidades
    //    calculan d5 = mdY + 32, que vale 0 o 1 justo en mdY = -32 / -31 (franja superior de 1:1/8:7),
    //    chocando con las sombras de suelo (d5 = 1). Distinguimos las sombras directamente por su
    //    tile fijo en word2 (-4(a1) == 0x0014 o 0x8014 -> d5 = 0, SIEMPRE detras de todo) y
    //    desplazamos el resto de sprites en +128 dentro de [1..0x01FF] sin saltos ni discontinuidades.
    if (data_.size() >= 0x1F8000U &&
        read16(0x01957EU) == 0x0245U && read16(0x019580U) == 0x01FFU && read16(0x019582U) == 0xED4DU &&
        read16(0x0306C4U) == 0x0245U && read16(0x0306C6U) == 0x01FFU && read16(0x0306C8U) == 0xED4DU) {
        bool sortFree = true;
        for (uint32_t a = 0x1F7C40U; a < 0x1F7C78U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                sortFree = false;
                break;
            }
        }
        if (sortFree) {
            static constexpr uint16_t kSoleilSpriteSortStub[] = {
                // 0x1F7C40:
                0x0C69U, 0x0014U, 0xFFFCU, // cmpi.w #$0014, -4(a1) (sombra de suelo baja prioridad)
                0x6708U,                   // beq.s  0x1F7C50 (is_shadow)
                0x0C69U, 0x8014U, 0xFFFCU, // cmpi.w #$8014, -4(a1) (sombra de suelo alta prioridad)
                0x6606U,                   // bne.s  0x1F7C56 (not_shadow)
                // is_shadow (0x1F7C50):
                0x3A3CU, 0x0000U,          // move.w #$0000, d5 (sombra siempre detras de todo)
                0x601AU,                   // bra.s  0x1F7C70 (done)
                // not_shadow (0x1F7C56):
                0x0645U, 0x0080U,          // addi.w #$0080, d5 ([-127..+383] -> [1..511], siempre >= 1)
                0x0C45U, 0x0001U,          // cmpi.w #$0001, d5
                0x6C06U,                   // bge.s  0x1F7C66 (check_max)
                0x3A3CU, 0x0001U,          // move.w #$0001, d5 (word: conserva 16 bits altos de d5)
                0x600AU,                   // bra.s  0x1F7C70 (done)
                // check_max (0x1F7C66):
                0x0C45U, 0x01FFU,          // cmpi.w #$01FF, d5
                0x6F04U,                   // ble.s  0x1F7C70 (done)
                0x3A3CU, 0x01FFU,          // move.w #$01FF, d5
                // done (0x1F7C70):
                0xED4DU,                   // lsl.w  #6, d5
                0x4E75U                    // rts
            };
            for (size_t i = 0; i < sizeof(kSoleilSpriteSortStub) / sizeof(kSoleilSpriteSortStub[0]); ++i) {
                patchWord16(0x1F7C40U + static_cast<uint32_t>(i * 2U), kSoleilSpriteSortStub[i]);
            }
            patchWord16(0x01957EU, 0x4EB9U);
            patchWord16(0x019580U, 0x001FU);
            patchWord16(0x019582U, 0x7C40U);
            patchWord16(0x0306C4U, 0x4EB9U);
            patchWord16(0x0306C6U, 0x001FU);
            patchWord16(0x0306C8U, 0x7C40U);
        }
    }
}

void RomImage::scanThorData() {
    thorSpritePatches_.clear();
    thorZones_.clear();
    thorHooksInstalled_ = false;
    if (!loaded_ || header_.gameId != GameId::StoryOfThor || data_.size() < 0x60000U) {
        return;
    }

    // 1) Escanear los 9 recortadores de sprites de The Story of Thor (0x00AD00..0x00B940):
    //    Y: subi.w #$0060,dN; cmpi.w #$0110,dN -> ampliar a #$0030 / #$0170 (-80..+288 px)
    //    X: subi.w #$0060,dN; cmpi.w #$0160,dN -> ampliar a #$0024 / #$01D8 (-92..+380 px, >0 y <512)
    const uint32_t scanEnd = static_cast<uint32_t>(std::min<size_t>(data_.size(), 0x20000U));
    for (uint32_t addr = 0x008000U; addr + 10U <= scanEnd; addr += 2U) {
        const uint16_t opSub = read16(addr);
        const uint16_t immSub = read16(addr + 2U);
        const uint16_t opCmp = read16(addr + 4U);
        const uint16_t immCmp = read16(addr + 6U);
        const uint16_t opBr = read16(addr + 8U);
        if ((opSub & 0xFFF8U) == 0x0440U &&
            immSub == 0x0060U &&
            opCmp == static_cast<uint16_t>(0x0C40U | (opSub & 0x0007U)) &&
            (opBr & 0xFF00U) == 0x6200U) {
            if (immCmp == 0x0110U) {
                thorSpritePatches_.push_back(RuntimeWordPatch{addr + 2U, 0x0060U, 0x0030U});
                thorSpritePatches_.push_back(RuntimeWordPatch{addr + 6U, 0x0110U, 0x0170U});
            } else if (immCmp == 0x0160U) {
                thorSpritePatches_.push_back(RuntimeWordPatch{addr + 2U, 0x0060U, 0x0024U});
                thorSpritePatches_.push_back(RuntimeWordPatch{addr + 6U, 0x0160U, 0x01D8U});
            }
        }
    }

    // 2) Leer la tabla oficial de zonas del selector de desarrollo (referenciada en 0x004EEC / 0x004F5E):
    //    En la ROM europea/espanola reside en 0x05D918; buscar la instruccion lea ($05D918).l,a0 para robustez.
    uint32_t areaTableAddr = 0U;
    if (read16(0x004EECU) == 0x41F9U) {
        areaTableAddr = read32(0x004EEEU);
    }
    if (areaTableAddr < 0x10000U || areaTableAddr + 64U >= data_.size()) {
        return;
    }

    for (uint32_t area = 0U; area < 0x18U; ++area) {
        const uint32_t entryPtr = areaTableAddr + area * 2U;
        if (entryPtr + 2U > data_.size()) {
            break;
        }
        const int16_t areaOff = static_cast<int16_t>(read16(entryPtr));
        if (areaOff <= 0 || areaOff > 0x4000) {
            continue;
        }
        const uint32_t areaBase = entryPtr + static_cast<uint32_t>(areaOff);
        if (areaBase + 4U > data_.size()) {
            continue;
        }
        const uint16_t maxRoom = read16(areaBase);
        if (maxRoom > 64U) {
            continue;
        }
        for (uint32_t r = 0U; r <= maxRoom; ++r) {
            const uint32_t roomSlot = areaBase + 2U + r * 2U;
            if (roomSlot + 2U > data_.size()) {
                break;
            }
            const int16_t roomOff = static_cast<int16_t>(read16(roomSlot));
            if (roomOff <= 0 || roomOff > 0x2000) {
                continue;
            }
            const uint32_t rPtr = roomSlot + static_cast<uint32_t>(roomOff);
            if (rPtr + 3U > data_.size()) {
                continue;
            }
            ThorZoneEntry z{};
            z.roomId = static_cast<uint16_t>((area << 8) | r);
            z.spawnX = static_cast<uint16_t>(static_cast<uint16_t>(data_[rPtr]) << 3);
            z.spawnY = static_cast<uint16_t>(static_cast<uint16_t>(data_[rPtr + 1U]) << 3);
            for (uint32_t k = 2U; k < 24U && (rPtr + k) < data_.size(); ++k) {
                const uint8_t ch = data_[rPtr + k];
                if (ch == 0U || ch == 0xFFU) {
                    break;
                }
                if (ch >= 32U && ch <= 126U) {
                    z.name.push_back(static_cast<char>(ch));
                }
            }
            if (z.name.empty()) {
                char buf[16];
                std::snprintf(buf, sizeof(buf), "%02X-%02X", area, r);
                z.name = buf;
            }
            thorZones_.push_back(std::move(z));
        }
    }
}

void RomImage::applyThorRuntimePatches(bool expandSprites) {
    if (!loaded_ || header_.gameId != GameId::StoryOfThor || data_.size() < 0x300000U) {
        return;
    }

    // 1) Evitar la pantalla roja de checksum en arranque al cambiar relacion de aspecto en vivo
    //    (0x00034E: tst.w ($00018E).l; beq.w $0003C6 -> bra.w $0003C6).
    if (read16(0x00034EU) == 0x4A79U &&
        read16(0x000350U) == 0x0000U &&
        read16(0x000352U) == 0x018EU &&
        read16(0x000354U) == 0x6700U) {
        patchWord16(0x000354U, 0x6000U);
    }

    // 1b) Zona 0C-00 (Territorio del Mal): elevar la altura inicial Z de las 6 rocas que caen
    //     del cielo (script 0x04E7CA..0x04E83C) de 0x00E0 (224 px) a 0x0128 (296 px), para que
    //     queden fuera de escena tambien en 1:1 (mdY >= -37) y 8:7 (mdY >= -19) antes de caer
    //     y entren suavemente desde el borde superior real de la pantalla.
    static constexpr uint32_t k0C00RockZAddrs[6] = {
        0x04E7D8U, 0x04E7ECU, 0x04E800U, 0x04E814U, 0x04E828U, 0x04E83CU
    };
    for (uint32_t zAddr : k0C00RockZAddrs) {
        if (read16(zAddr - 14U) == 0x1603U &&
            read16(zAddr - 12U) == 0x0046U &&
            read16(zAddr) == 0x00E0U) {
            patchWord16(zAddr, 0x0128U);
        }
    }

    // 2) Instalar trampolines en espacio libre al final de la ROM (0x2FFC00..0x2FFD40, fuera de SRAM):
    //    - 0x2FFC00 (hook en 0x008D22): salto seguro de zonas Debug via $A130E0..$A130E7 -> $00CBB8
    //    - 0x2FFC60 (hook en 0x00D250): recorte suave de camara para 16:9, 8:7 y 1:1 via $A130E8..$A130EB
    //    - 0x2FFCE0 (hook en 0x06042A): interceptar comandos del driver de sonido Ancient via $A130EC
    //    - 0x2FFD00 (hook en 0x060090): disparo de pistas BGM Debug desde cualquier pantalla via $A130EE
    if (!thorHooksInstalled_) {
        bool tailFree = true;
        for (uint32_t a = 0x2FFC00U; a < 0x2FFE00U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                tailFree = false;
                break;
            }
        }
        if (tailFree) {
            if (read16(0x008D22U) == 0x1039U &&
                read16(0x008D24U) == 0x00FFU &&
                read16(0x008D26U) == 0x1864U) {
                static constexpr uint16_t kWarpStub[] = {
                    0x4A79U, 0x00A1U, 0x30E0U,          // tst.w ($A130E0).l
                    0x660CU,                             // bne.s +12 (0x2FFC14)
                    0x1039U, 0x00FFU, 0x1864U,          // move.b ($FF1864).l,d0
                    0x4EF9U, 0x0000U, 0x8D28U,          // jmp ($00008D28).l
                    // do_warp (0x2FFC14):
                    0x4279U, 0x00A1U, 0x30E0U,          // clr.w ($A130E0).l
                    0x4EB9U, 0x0000U, 0xCB46U,          // jsr ($0000CB46).l
                    0x4279U, 0x00FFU, 0x16EAU,          // clr.w ($FF16EA).l
                    0x33FCU, 0x0002U, 0x00FFU, 0x19E8U, // move.w #$0002,($FF19E8).l
                    0x51F9U, 0x00FFU, 0x185DU,          // sf ($FF185D).l
                    0x3039U, 0x00A1U, 0x30E2U,          // move.w ($A130E2).l,d0
                    0x3639U, 0x00A1U, 0x30E4U,          // move.w ($A130E4).l,d3
                    0x3839U, 0x00A1U, 0x30E6U,          // move.w ($A130E6).l,d4
                    0x4EF9U, 0x0000U, 0xCBB8U           // jmp ($0000CBB8).l
                };
                for (size_t i = 0; i < sizeof(kWarpStub) / sizeof(kWarpStub[0]); ++i) {
                    patchWord16(0x2FFC00U + static_cast<uint32_t>(i * 2U), kWarpStub[i]);
                }
                patchWord16(0x008D22U, 0x4EF9U);
                patchWord16(0x008D24U, 0x002FU);
                patchWord16(0x008D26U, 0xFC00U);
            }

            if (read16(0x00D250U) == 0x6100U &&
                read16(0x00D252U) == 0x00CAU &&
                read16(0x00D254U) == 0x6000U &&
                read16(0x00D256U) == 0x01F2U) {
                static constexpr uint16_t kCamClampStub[] = {
                    0x48E7U, 0x1800U,                   // movem.l d3-d4,-(a7)
                    // X clamp:
                    0x3639U, 0x00A1U, 0x30E8U,          // move.w ($A130E8).l,d3 (padX)
                    0x6F22U,                             // ble.s skip_x (0x2FFC8E)
                    0x3839U, 0x00FFU, 0x177AU,          // move.w ($FF177A).l,d4 (maxX)
                    0x6F1AU,                             // ble.s skip_x (0x2FFC8E)
                    0x3004U,                             // move.w d4,d0
                    0x9043U,                             // sub.w d3,d0 (effMaxX = maxX - padX)
                    0xB043U,                             // cmp.w d3,d0
                    0x6C06U,                             // bge.s x_clamp_range (0x2FFC82)
                    0xE24CU,                             // lsr.w #1,d4
                    0x3204U,                             // move.w d4,d1
                    0x600CU,                             // bra.s skip_x (0x2FFC8E)
                    // x_clamp_range (0x2FFC82):
                    0xB243U,                             // cmp.w d3,d1
                    0x6C02U,                             // bge.s x_hi (0x2FFC88)
                    0x3203U,                             // move.w d3,d1
                    // x_hi (0x2FFC88):
                    0xB240U,                             // cmp.w d0,d1
                    0x6F02U,                             // ble.s skip_x (0x2FFC8E)
                    0x3200U,                             // move.w d0,d1
                    // skip_x / Y clamp (0x2FFC8E):
                    0x3639U, 0x00A1U, 0x30EAU,          // move.w ($A130EA).l,d3 (padY)
                    0x6F32U,                             // ble.s done (0x2FFCC8)
                    0x3839U, 0x00FFU, 0x177CU,          // move.w ($FF177C).l,d4 (maxY = roomH - 240)
                    0x6F2AU,                             // ble.s done (0x2FFCC8)
                    0x3004U,                             // move.w d4,d0
                    0x0640U, 0x0010U,                   // addi.w #$0010,d0 (maxY + 16)
                    0x9043U,                             // sub.w d3,d0 (effMaxY = maxY + 16 - padY)
                    0xB043U,                             // cmp.w d3,d0
                    0x6C12U,                             // bge.s y_clamp_range (0x2FFCBC)
                    0x3004U,                             // move.w d4,d0
                    0x0640U, 0x0010U,                   // addi.w #$0010,d0
                    0xE248U,                             // lsr.w #1,d0
                    0xB044U,                             // cmp.w d4,d0
                    0x6F02U,                             // ble.s y_mid_ok (0x2FFCB8)
                    0x3004U,                             // move.w d4,d0
                    // y_mid_ok (0x2FFCB8):
                    0x3400U,                             // move.w d0,d2
                    0x600CU,                             // bra.s done (0x2FFCC8)
                    // y_clamp_range (0x2FFCBC):
                    0xB443U,                             // cmp.w d3,d2
                    0x6C02U,                             // bge.s y_hi (0x2FFCC2)
                    0x3403U,                             // move.w d3,d2
                    // y_hi (0x2FFCC2):
                    0xB440U,                             // cmp.w d0,d2
                    0x6F02U,                             // ble.s done (0x2FFCC8)
                    0x3400U,                             // move.w d0,d2
                    // done (0x2FFCC8):
                    0x4CDFU, 0x0018U,                   // movem.l (a7)+,d3-d4
                    0x4EB9U, 0x0000U, 0xD31CU,          // jsr ($0000D31C).l
                    0x4EF9U, 0x0000U, 0xD448U           // jmp ($0000D448).l
                };
                for (size_t i = 0; i < sizeof(kCamClampStub) / sizeof(kCamClampStub[0]); ++i) {
                    patchWord16(0x2FFC60U + static_cast<uint32_t>(i * 2U), kCamClampStub[i]);
                }
                patchWord16(0x00D250U, 0x4EF9U);
                patchWord16(0x00D252U, 0x002FU);
                patchWord16(0x00D254U, 0xFC60U);
                patchWord16(0x00D256U, 0x4E71U);
            }

            // Hook de comandos de sonido Ancient (0x06042A -> 0x2FFCE0): notifica d0 en $A130EC
            if (read16(0x06042AU) == 0x40E7U &&
                read16(0x06042CU) == 0x007CU &&
                read16(0x06042EU) == 0x0700U) {
                static constexpr uint16_t kSoundCmdStub[] = {
                    0x33C0U, 0x00A1U, 0x30ECU, // move.w d0, ($00A130EC).l
                    0x40E7U,                   // move   sr, -(a7)
                    0x007CU, 0x0700U,          // ori    #$0700, sr
                    0x4EF9U, 0x0006U, 0x0430U  // jmp    ($00060430).l
                };
                for (size_t i = 0; i < sizeof(kSoundCmdStub) / sizeof(kSoundCmdStub[0]); ++i) {
                    patchWord16(0x2FFCE0U + static_cast<uint32_t>(i * 2U), kSoundCmdStub[i]);
                }
                patchWord16(0x06042AU, 0x4EF9U);
                patchWord16(0x06042CU, 0x002FU);
                patchWord16(0x06042EU, 0xFCE0U);
            }

            // Hook de tick de sonido VBlank (0x060090 -> 0x2FFD00): ejecuta BGM Debug pendiente de $A130EE
            if (read16(0x060090U) == 0x40E7U &&
                read16(0x060092U) == 0x007CU &&
                read16(0x060094U) == 0x0700U) {
                static constexpr uint16_t kSoundTickStub[] = {
                    0x4A79U, 0x00A1U, 0x30EEU, // tst.w   ($00A130EE).l
                    0x671AU,                   // beq.s   +26 (0x2FFD22)
                    0x48E7U, 0x8000U,          // movem.l d0, -(a7)
                    0x3039U, 0x00A1U, 0x30EEU, // move.w  ($00A130EE).l, d0
                    0x4279U, 0x00A1U, 0x30EEU, // clr.w   ($00A130EE).l
                    0x4EB9U, 0x0006U, 0x0004U, // jsr     ($00060004).l
                    0x4CDFU, 0x0001U,          // movem.l (a7)+, d0
                    // done (0x2FFD22):
                    0x40E7U,                   // move    sr, -(a7)
                    0x007CU, 0x0700U,          // ori     #$0700, sr
                    0x4EF9U, 0x0006U, 0x0096U  // jmp     ($00060096).l
                };
                for (size_t i = 0; i < sizeof(kSoundTickStub) / sizeof(kSoundTickStub[0]); ++i) {
                    patchWord16(0x2FFD00U + static_cast<uint32_t>(i * 2U), kSoundTickStub[i]);
                }
                patchWord16(0x060090U, 0x4EF9U);
                patchWord16(0x060092U, 0x002FU);
                patchWord16(0x060094U, 0xFD00U);
            }

            // Hooks One Shot para The Story of Thor (0x00C07A -> 0x2FFD40, 0x00C178 -> 0x2FFD80, 0x0115BA -> 0x2FFDC0):
            // Lee $00A130DE; si activo y el objetivo a0 no es Ali ($FF19E8) ni Espiritu ($FF1AA4) y el golpe tiene
            // dano > 0 (bits 0..11 != 0), eleva el dano a $0FFF (4095) preservando los bits de elemento/flag (12..15).
            if (read16(0x00C07AU) == 0x4846U &&
                read16(0x00C07CU) == 0x3146U &&
                read16(0x00C07EU) == 0x0086U) {
                static constexpr uint16_t kThorOneShot1[] = {
                    // 0x2FFD40:
                    0x4846U,                            // swap    d6
                    0x4A79U, 0x00A1U, 0x30DEU,          // tst.w   ($00A130DE).l
                    0x671EU,                            // beq.s   +30 (0x2FFD68)
                    0xB1FCU, 0x00FFU, 0x19E8U,          // cmpa.l  #$00FF19E8, a0 (Ali)
                    0x6716U,                            // beq.s   +22 (0x2FFD68)
                    0xB1FCU, 0x00FFU, 0x1AA4U,          // cmpa.l  #$00FF1AA4, a0 (Espiritu)
                    0x670EU,                            // beq.s   +14 (0x2FFD68)
                    0x3F06U,                            // move.w  d6, -(a7)
                    0x0257U, 0x0FFFU,                   // andi.w  #$0FFF, (a7)
                    0x544FU,                            // addq.w  #2, a7 (no altera CCR)
                    0x6704U,                            // beq.s   +4  (0x2FFD68)
                    0x0046U, 0x0FFFU,                   // ori.w   #$0FFF, d6
                    // done (0x2FFD68):
                    0x3146U, 0x0086U,                   // move.w  d6, $0086(a0)
                    0x4EF9U, 0x0000U, 0xC080U           // jmp     ($0000C080).l
                };
                for (size_t i = 0; i < sizeof(kThorOneShot1) / sizeof(kThorOneShot1[0]); ++i) {
                    patchWord16(0x2FFD40U + static_cast<uint32_t>(i * 2U), kThorOneShot1[i]);
                }
                patchWord16(0x00C07AU, 0x4EF9U);
                patchWord16(0x00C07CU, 0x002FU);
                patchWord16(0x00C07EU, 0xFD40U);
            }

            if (read16(0x00C178U) == 0x4846U &&
                read16(0x00C17AU) == 0x3146U &&
                read16(0x00C17CU) == 0x0086U) {
                static constexpr uint16_t kThorOneShot2[] = {
                    // 0x2FFD80:
                    0x4846U,                            // swap    d6
                    0x4A79U, 0x00A1U, 0x30DEU,          // tst.w   ($00A130DE).l
                    0x671EU,                            // beq.s   +30 (0x2FFDA8)
                    0xB1FCU, 0x00FFU, 0x19E8U,          // cmpa.l  #$00FF19E8, a0
                    0x6716U,                            // beq.s   +22 (0x2FFDA8)
                    0xB1FCU, 0x00FFU, 0x1AA4U,          // cmpa.l  #$00FF1AA4, a0
                    0x670EU,                            // beq.s   +14 (0x2FFDA8)
                    0x3F06U,                            // move.w  d6, -(a7)
                    0x0257U, 0x0FFFU,                   // andi.w  #$0FFF, (a7)
                    0x544FU,                            // addq.w  #2, a7
                    0x6704U,                            // beq.s   +4  (0x2FFDA8)
                    0x0046U, 0x0FFFU,                   // ori.w   #$0FFF, d6
                    // done (0x2FFDA8):
                    0x3146U, 0x0086U,                   // move.w  d6, $0086(a0)
                    0x4EF9U, 0x0000U, 0xC17EU           // jmp     ($0000C17E).l
                };
                for (size_t i = 0; i < sizeof(kThorOneShot2) / sizeof(kThorOneShot2[0]); ++i) {
                    patchWord16(0x2FFD80U + static_cast<uint32_t>(i * 2U), kThorOneShot2[i]);
                }
                patchWord16(0x00C178U, 0x4EF9U);
                patchWord16(0x00C17AU, 0x002FU);
                patchWord16(0x00C17CU, 0xFD80U);
            }

            if (read16(0x0115BAU) == 0x3019U &&
                read16(0x0115BCU) == 0x3140U &&
                read16(0x0115BEU) == 0x0086U) {
                static constexpr uint16_t kThorOneShot3[] = {
                    // 0x2FFDC0:
                    0x3019U,                            // move.w  (a1)+, d0
                    0x4A79U, 0x00A1U, 0x30DEU,          // tst.w   ($00A130DE).l
                    0x671EU,                            // beq.s   +30 (0x2FFDE8)
                    0xB1FCU, 0x00FFU, 0x19E8U,          // cmpa.l  #$00FF19E8, a0
                    0x6716U,                            // beq.s   +22 (0x2FFDE8)
                    0xB1FCU, 0x00FFU, 0x1AA4U,          // cmpa.l  #$00FF1AA4, a0
                    0x670EU,                            // beq.s   +14 (0x2FFDE8)
                    0x3F00U,                            // move.w  d0, -(a7)
                    0x0257U, 0x0FFFU,                   // andi.w  #$0FFF, (a7)
                    0x544FU,                            // addq.w  #2, a7
                    0x6704U,                            // beq.s   +4  (0x2FFDE8)
                    0x0040U, 0x0FFFU,                   // ori.w   #$0FFF, d0
                    // done (0x2FFDE8):
                    0x3140U, 0x0086U,                   // move.w  d0, $0086(a0)
                    0x4EF9U, 0x0001U, 0x15C0U           // jmp     ($000115C0).l
                };
                for (size_t i = 0; i < sizeof(kThorOneShot3) / sizeof(kThorOneShot3[0]); ++i) {
                    patchWord16(0x2FFDC0U + static_cast<uint32_t>(i * 2U), kThorOneShot3[i]);
                }
                patchWord16(0x0115BAU, 0x4EF9U);
                patchWord16(0x0115BCU, 0x002FU);
                patchWord16(0x0115BEU, 0xFDC0U);
            }
            thorHooksInstalled_ = true;
        }

        // 2b) Ampliacion segura del limite original de 80 sprites (0x50) a 127 sprites (0x7F)
        //     para evitar que desaparezcan puertas/antorchas en jefes con alta carga (Golem de piedra):
        //     - Redirige la SAT WRAM ($00FF13CC) al buffer virtual extendido de 1024 B ($00A13100..$00A134FF)
        //     - Actualiza el origen DMA de SAT en VBlank (0x001FB8: $007F89E6 -> $00509880)
        //     - Sube los 12 topes cmpi.w #$0050,dN en 0x00A500..0x00B940 a #$007F (127 sprites)
        if (read16(0x001FB8U) == 0x95E6U &&
            read16(0x001FBAU) == 0x9689U &&
            read16(0x001FBCU) == 0x977FU) {
            for (uint32_t a = 0x000200U; a + 4U <= 0x040000U; a += 2U) {
                if (read16(a) == 0x00FFU && read16(a + 2U) == 0x13CCU) {
                    patchWord16(a, 0x00A1U);
                    patchWord16(a + 2U, 0x3100U);
                }
            }
            patchWord16(0x001FB8U, 0x9580U);
            patchWord16(0x001FBAU, 0x9698U);
            patchWord16(0x001FBCU, 0x9750U);

            for (uint32_t a = 0x00A500U; a + 4U <= 0x00B940U; a += 2U) {
                const uint16_t op = read16(a);
                if ((op & 0xFFF8U) == 0x0C40U && read16(a + 2U) == 0x0050U) {
                    patchWord16(a + 2U, 0x007FU);
                }
            }
        }
    }

    // 3) Ampliar o restaurar los 9 recortadores de sprites segun relacion de aspecto
    for (const auto& patch : thorSpritePatches_) {
        patchWord16(patch.address, expandSprites ? patch.extendedValue : patch.originalValue);
    }
}

const std::vector<RomImage::ThorZoneEntry>& RomImage::thorZones() const {
    return thorZones_;
}

bool RomImage::findThorZone(int roomId, ThorZoneEntry& out) const {
    const uint16_t target = static_cast<uint16_t>(roomId & 0xFFFF);
    for (const auto& z : thorZones_) {
        if (z.roomId == target) {
            out = z;
            return true;
        }
    }
    return false;
}

void RomImage::scanLightCrusaderData() {
    lightCrusaderRooms_.clear();
    lightCrusaderMapMarkers_.clear();
    if (!loaded_ || header_.gameId != GameId::LightCrusader || data_.size() < 0x30000U) {
        return;
    }

    // Tabla oficial de plantas en 0x007152:
    //   0x007152: uint16 numFloors (8)
    //   0x007154: uint32[8] punteros a cada planta (en ptr - 2 reside uint16 numRooms)
    const uint16_t numFloors = read16(0x007152U);
    if (numFloors == 0U || numFloors > 16U) {
        return;
    }

    // Tabla de cuadriculas 16x16 del mapa (leida en 0x02216A desde 0x0002803E).
    const uint32_t mapGridTable = read32(0x0002803EU);

    static constexpr const char* kFloorNames[8] = {
        "Ciudad",
        "Planta B1",
        "Planta B2",
        "Planta B3",
        "Planta B4",
        "Planta B5",
        "Planta B6",
        "Final"
    };

    for (uint32_t floor = 0U; floor < numFloors; ++floor) {
        const uint32_t fPtr = read32(0x007154U + floor * 4U);
        if (fPtr < 0x10000U || fPtr >= data_.size()) {
            continue;
        }
        const uint16_t nRooms = read16(fPtr - 2U);
        if (nRooms == 0U || nRooms > 128U) {
            continue;
        }

        uint32_t floorGridBase = 0U;
        if (floor < 7U && mapGridTable >= 0x10000U && mapGridTable + floor * 2U + 2U <= data_.size()) {
            const int16_t gridRel = static_cast<int16_t>(read16(mapGridTable + floor * 2U));
            const int64_t gSigned = static_cast<int64_t>(mapGridTable + floor * 2U) + static_cast<int64_t>(gridRel);
            if (gSigned >= 0 && static_cast<uint64_t>(gSigned + 256U) <= data_.size()) {
                floorGridBase = static_cast<uint32_t>(gSigned);
            }
        }

        const char* floorName = (floor < 8U) ? kFloorNames[floor] : "Planta";
        for (uint32_t r = 0U; r < nRooms; ++r) {
            LightCrusaderRoomEntry entry{};
            entry.roomId = static_cast<uint16_t>((floor << 8) | r);
            entry.spawnX = 0x0080U;
            entry.spawnY = 0x0080U;

            bool foundSpawn = false;
            bool hasSavePoint = false;
            bool hasHealFountain = false;

            // Extraer coordenadas (isoX, isoY) de la primera puerta oficial (registro 0xCxxx)
            // y detectar automaticamente puntos de guardado (0xC001) y fuentes curativas (0x3003).
            const uint32_t roomEntryAddr = fPtr + r * 4U;
            if (roomEntryAddr + 4U <= data_.size()) {
                const int16_t relOff = static_cast<int16_t>(read16(roomEntryAddr + 2U));
                const int64_t listAddrSigned = static_cast<int64_t>(roomEntryAddr + 2U) + static_cast<int64_t>(relOff);
                if (listAddrSigned >= 0 && static_cast<uint64_t>(listAddrSigned + 8U) <= data_.size()) {
                    uint32_t p = static_cast<uint32_t>(listAddrSigned);
                    for (int k = 0; k < 64 && p + 6U <= data_.size(); ++k) {
                        const uint16_t w0 = read16(p);
                        if (w0 == 0xFFFFU) {
                            break;
                        }
                        if (w0 == 0xC001U) {
                            hasSavePoint = true;
                        } else if (w0 == 0x3003U) {
                            hasHealFountain = true;
                        }
                        if ((w0 & 0x8000U) != 0U) {
                            if (!foundSpawn && (w0 & 0xF000U) == 0xC000U && p + 8U <= data_.size()) {
                                const uint16_t w1 = read16(p + 2U);
                                uint16_t sx = read16(p + 4U);
                                uint16_t sy = read16(p + 6U);
                                // Las puertas de salida (0xC000, 0xC004, 0xC00E) tienen sus coordenadas
                                // justo sobre el disparador de salida del borde de la sala.
                                // Desplazamos +48 px (0x30) hacia el interior segun los 2 bits altos de w1
                                // (0=Sur->Y-, 1=Oeste->X+, 2=Norte->Y+, 3=Este->X-) para aparecer siempre
                                // dentro del area jugable sin cambiar instantaneamente de pantalla.
                                if (w0 == 0xC000U || w0 == 0xC004U || w0 == 0xC00EU) {
                                    constexpr uint16_t kInwardStep = 0x0030U;
                                    switch ((w1 >> 14) & 0x03U) {
                                        case 0U: sy = (sy > kInwardStep) ? static_cast<uint16_t>(sy - kInwardStep) : sy; break;
                                        case 1U: sx = static_cast<uint16_t>(sx + kInwardStep); break;
                                        case 2U: sy = static_cast<uint16_t>(sy + kInwardStep); break;
                                        case 3U: sx = (sx > kInwardStep) ? static_cast<uint16_t>(sx - kInwardStep) : sx; break;
                                        default: break;
                                    }
                                }
                                entry.spawnX = sx;
                                entry.spawnY = sy;
                                foundSpawn = true;
                            }
                            p += 8U;
                        } else {
                            p += 6U;
                        }
                    }
                }
            }

            if ((hasSavePoint || hasHealFountain) && floorGridBase != 0U) {
                int sumX = 0;
                int sumY = 0;
                int cnt = 0;
                for (int gy = 0; gy < 16; ++gy) {
                    for (int gx = 0; gx < 16; ++gx) {
                        if ((data_[floorGridBase + static_cast<uint32_t>(gy * 16 + gx)] & 0x3FU) == r) {
                            sumX += gx * 2 + 1;
                            sumY += gy * 2 + 1;
                            ++cnt;
                        }
                    }
                }
                if (cnt > 0) {
                    int mx = (sumX + cnt / 2) / cnt;
                    int my = (sumY + cnt / 2) / cnt;
                    // Si el centroide cae fuera de la sala (p. ej. sala en L), usar la celda mas cercana.
                    const int cgx = std::clamp(mx >> 1, 0, 15);
                    const int cgy = std::clamp(my >> 1, 0, 15);
                    if ((data_[floorGridBase + static_cast<uint32_t>(cgy * 16 + cgx)] & 0x3FU) != r) {
                        int bestDist = 1 << 20;
                        int bestMx = mx;
                        int bestMy = my;
                        for (int gy = 0; gy < 16; ++gy) {
                            for (int gx = 0; gx < 16; ++gx) {
                                if ((data_[floorGridBase + static_cast<uint32_t>(gy * 16 + gx)] & 0x3FU) == r) {
                                    const int tx = gx * 2 + 1;
                                    const int ty = gy * 2 + 1;
                                    const int d = (tx - mx) * (tx - mx) + (ty - my) * (ty - my);
                                    if (d < bestDist) {
                                        bestDist = d;
                                        bestMx = tx;
                                        bestMy = ty;
                                    }
                                }
                            }
                        }
                        mx = bestMx;
                        my = bestMy;
                    }
                    LightCrusaderMapMarker marker{};
                    marker.floor = static_cast<uint8_t>(floor);
                    marker.room = static_cast<uint8_t>(r);
                    marker.screenX = static_cast<int16_t>((mx - my) * 4 + 128);
                    marker.screenY = static_cast<int16_t>((mx + my) * 4);
                    marker.glyph = hasSavePoint ? 'S' : 'H';
                    lightCrusaderMapMarkers_.push_back(marker);
                }
            }

            char buf[48];
            std::snprintf(buf, sizeof(buf), "P%u-%02X — %s (Sala %u)", floor, r, floorName, r);
            entry.name = buf;
            lightCrusaderRooms_.push_back(std::move(entry));
        }
    }
}

void RomImage::applyLightCrusaderRuntimePatches() {
    if (!loaded_ || header_.gameId != GameId::LightCrusader || data_.size() < 0x40000U) {
        return;
    }

    // Omitir el bucle redundante de verificacion de checksum en arranque (0x00038E..0x0003AE):
    // RomImage ya valido el checksum oficial al cargar la ROM. Evita esperas en arranque
    // y cualquier pantalla roja si se cambia de relacion de aspecto o se aplican parches en memoria.
    if (read16(0x00038EU) == 0x207CU &&
        read16(0x000390U) == 0x0000U &&
        read16(0x000392U) == 0x0200U &&
        read16(0x0003AAU) == 0xB251U &&
        read16(0x0003ACU) == 0x6600U) {
        patchWord16(0x00038EU, 0x6000U); // bra.w +$20 -> 0x0003B0
        patchWord16(0x000390U, 0x0020U);
        patchWord16(0x0003ACU, 0x4E71U); // nop
        patchWord16(0x0003AEU, 0x4E71U); // nop
    }

    // 0b) Idioma por defecto en Español (lang 3 = ESPANOL) cuando la SRAM es nueva:
    //     En 0x000342 la ROM europea inicializa $FFFFF0 = 0x0001 (ENGLISH); cambiándolo a 0x0003
    //     (ESPANOL), si la SRAM aún no tiene idioma guardado (0xFF), arranca directamente en español.
    //     Si el jugador cambia el idioma en el menú IDIOMA, su elección en SRAM se respeta.
    if (read16(0x000342U) == 0x31FCU &&
        read16(0x000344U) == 0x0001U &&
        read16(0x000346U) == 0xFFF0U) {
        patchWord16(0x000344U, 0x0003U);
    }

    // Verificar espacio libre en cola de ROM (0x1FFD00..0x1FFD80) para helpers seguros de Fase 7B.
    bool tailFree = (data_.size() >= 0x200000U);
    if (tailFree) {
        for (uint32_t a = 0x1FFD00U; a < 0x1FFD80U; a += 2U) {
            const uint16_t w = read16(a);
            if (w != 0xFFFFU && w != 0x0000U) {
                tailFree = false;
                break;
            }
        }
    }
    if (!tailFree) {
        return;
    }

    auto writeHelper = [&](uint32_t addr, const uint16_t* words, size_t count) {
        for (size_t i = 0; i < count; ++i) {
            patchWord16(addr + static_cast<uint32_t>(i * 2U), words[i]);
        }
    };

    // 1) Evitar envoltorio de 9 bits (512 px) en coordenada X de sprites en 16:9:
    //    En la ROM original, 0x001844 / 0x0018D4 / 0x00193A / 0x001A2A hacen "andi.w #$01FF,d0",
    //    de modo que sprites situados a la derecha (d0 >= 512) o izquierda (d0 < 0) envuelven
    //    hacia el margen opuesto de 16:9 (jardineras, vacas, etc. fuera de escena).
    //    El helper en 0x1FFD00 fija cualquier d0 <= 0 o d0 >= 512 a 1 (sprX = -127, siempre oculto).
    static constexpr uint16_t kLcSpriteClampX[] = {
        0x5340U,          // subq.w #1,d0
        0x0C40U, 0x01FEU, // cmpi.w #$01FE,d0
        0x6302U,          // bls.s  +2
        0x4240U,          // clr.w  d0
        0x5240U,          // addq.w #1,d0
        0x38C0U,          // move.w d0,(a4)+
        0x4E75U           // rts
    };
    writeHelper(0x1FFD00U, kLcSpriteClampX, sizeof(kLcSpriteClampX) / sizeof(kLcSpriteClampX[0]));

    static constexpr uint32_t kLcSpriteXMaskSites[] = {
        0x001844U, 0x0018D4U, 0x00193AU, 0x001A2AU
    };
    for (uint32_t site : kLcSpriteXMaskSites) {
        if (read16(site) == 0x0240U &&
            read16(site + 2U) == 0x01FFU &&
            read16(site + 4U) == 0x6602U &&
            read16(site + 6U) == 0x5240U &&
            read16(site + 8U) == 0x38C0U) {
            patchWord16(site + 0U, 0x4EB9U); // jsr $001FFD00.l
            patchWord16(site + 2U, 0x001FU);
            patchWord16(site + 4U, 0xFD00U);
            patchWord16(site + 6U, 0x4E71U); // nop
            patchWord16(site + 8U, 0x4E71U); // nop
        }
    }

    // 1b) Ampliar los limites de recorte 4:3 del cuerpo Plane A del Jefe Escorpion (P4-2C, tabla 0x005924
    //     usada por 0x00589A -> bsr.w 0x005758): en la ROM original (0100, 0200, 0080, 0180) al salir de
    //     4:3 el juego devolvia d1=0x0100 aparcando el torso fuera de pantalla en 16:9, 8:7 y 1:1.
    if (read16(0x00589AU) == 0x41FAU && read16(0x00589CU) == 0x0088U &&
        read16(0x005924U) == 0x0100U && read16(0x005926U) == 0x0200U &&
        read16(0x005928U) == 0x0080U && read16(0x00592AU) == 0x0180U) {
        patchWord16(0x005924U, 0x0180U);
        patchWord16(0x005926U, 0x0300U);
        patchWord16(0x005928U, 0x0100U);
        patchWord16(0x00592AU, 0x0280U);
    }

    // 1c) Ampliar los limites de recorte 4:3 del cuerpo Plane A del Jefe Dragon (P5-31, rutina 0x005D38):
    //     evita que el cuerpo/alas desaparezcan prematuramente en los bordes de 16:9, 8:7 y 1:1.
    if (read16(0x005D38U) == 0x0640U && read16(0x005D3AU) == 0x0100U &&
        read16(0x005D3CU) == 0x0C40U && read16(0x005D3EU) == 0x0200U &&
        read16(0x005D4EU) == 0x0640U && read16(0x005D50U) == 0x0080U &&
        read16(0x005D52U) == 0x0C40U && read16(0x005D54U) == 0x01E0U) {
        patchWord16(0x005D3AU, 0x0180U);
        patchWord16(0x005D3EU, 0x0300U);
        patchWord16(0x005D50U, 0x0100U);
        patchWord16(0x005D54U, 0x0280U);
    }

    // 2) Suavizado del desplazamiento horizontal isometrico (eliminacion de vibracion 2-4-2-4 px):
    //    Todas las entidades almacenan (isoX, isoY, isoZ) en punto fijo 16.16 (+$0A.l, +$0E.l, +$12.l).
    //    La ROM original truncaba a enteros ANTES de restar (int(isoX) - int(isoY)), generando saltos
    //    de 2 y 4 px alternos al caminar en horizontal (vx=+1.41, vy=-1.41).
    //    Restar y promediar en 32 bits antes de truncar (tanto en camara 0x005A14 como en sprites
    //    0x0017B2) mantiene la velocidad, colisiones y alineacion 100% intactas pero con barrido suave.
    if (read16(0x0017B2U) == 0x3A2DU && read16(0x0017B4U) == 0x000AU &&
        read16(0x0017B6U) == 0x3C2DU && read16(0x0017B8U) == 0x000EU &&
        read16(0x0017BAU) == 0x3005U && read16(0x0017BCU) == 0xE240U &&
        read16(0x0017BEU) == 0x9A46U && read16(0x0017C0U) == 0xE246U &&
        read16(0x0017C2U) == 0xDC40U &&
        read16(0x005A14U) == 0x3229U && read16(0x005A16U) == 0x000AU &&
        read16(0x005A18U) == 0x3429U && read16(0x005A1AU) == 0x000EU &&
        read16(0x005A1CU) == 0x3629U && read16(0x005A1EU) == 0x0012U &&
        read16(0x005A20U) == 0x6100U && read16(0x005A22U) == 0xBCEEU) {
        static constexpr uint16_t kLcEntProj32[] = {
            0x2A2DU, 0x000AU, // move.l $0A(a5),d5
            0x2C2DU, 0x000EU, // move.l $0E(a5),d6
            0x2005U,          // move.l d5,d0
            0x9A86U,          // sub.l  d6,d5
            0x4845U,          // swap   d5
            0xD086U,          // add.l  d6,d0
            0xE280U,          // asr.l  #1,d0
            0x4840U,          // swap   d0
            0x3C00U,          // move.w d0,d6
            0x4E75U           // rts
        };
        writeHelper(0x1FFD20U, kLcEntProj32, sizeof(kLcEntProj32) / sizeof(kLcEntProj32[0]));

        patchWord16(0x0017B2U, 0x4EB9U); // jsr $001FFD20.l
        patchWord16(0x0017B4U, 0x001FU);
        patchWord16(0x0017B6U, 0xFD20U);
        for (uint32_t a = 0x0017B8U; a < 0x0017C4U; a += 2U) {
            patchWord16(a, 0x4E71U); // nop
        }

        static constexpr uint16_t kLcCamProj32[] = {
            0x2229U, 0x000AU, // move.l $0A(a1),d1
            0x2429U, 0x000EU, // move.l $0E(a1),d2
            0x3629U, 0x0012U, // move.w $12(a1),d3
            0x2001U,          // move.l d1,d0
            0x9282U,          // sub.l  d2,d1
            0x4841U,          // swap   d1
            0xD082U,          // add.l  d2,d0
            0xE280U,          // asr.l  #1,d0
            0x4840U,          // swap   d0
            0x3400U,          // move.w d0,d2
            0x9443U,          // sub.w  d3,d2
            0x0441U, 0x0120U, // subi.w #$0120,d1
            0x0442U, 0x0100U, // subi.w #$0100,d2
            0x4E75U           // rts
        };
        writeHelper(0x1FFD50U, kLcCamProj32, sizeof(kLcCamProj32) / sizeof(kLcCamProj32[0]));

        patchWord16(0x005A14U, 0x4EB9U); // jsr $001FFD50.l
        patchWord16(0x005A16U, 0x001FU);
        patchWord16(0x005A18U, 0xFD50U);
        for (uint32_t a = 0x005A1AU; a < 0x005A24U; a += 2U) {
            patchWord16(a, 0x4E71U); // nop
        }
    }

    // 3) Traduccion al castellano de los menus de Light Crusader (en memoria, sin tocar la ROM en disco):
    //    La ROM europea trae dialogos y objetos en espanol, pero dejo los menus codificados en ingles.
    auto patchAsciiInPlace = [&](uint32_t addr, const char* expected, const char* replacement) {
        const size_t expLen = std::strlen(expected);
        const size_t repLen = std::strlen(replacement);
        if (repLen > expLen || addr + expLen + 1U > data_.size()) {
            return;
        }
        for (size_t i = 0; i < expLen; ++i) {
            if (data_[addr + i] != static_cast<uint8_t>(expected[i])) {
                return;
            }
        }
        if (data_[addr + expLen] != 0x00U) {
            return;
        }
        for (size_t i = 0; i < repLen; ++i) {
            data_[addr + i] = static_cast<uint8_t>(replacement[i]);
        }
        data_[addr + repLen] = 0x00U;
    };

    patchAsciiInPlace(0x022492U, "GAME_START",    "EMPEZAR");
    patchAsciiInPlace(0x022556U, "COPY_FILE",     "COPIAR");
    patchAsciiInPlace(0x0225DAU, "COPY_TO",       "DESTINO");
    patchAsciiInPlace(0x0226F4U, "DELETE_FILE",   "BORRAR");
    patchAsciiInPlace(0x022852U, "LIFE",          "VIDA");
    patchAsciiInPlace(0x022858U, "LOAD_SELECT",   "SELECCIONAR");
    patchAsciiInPlace(0x022A3CU, "FILE ",         "DATO ");
    patchAsciiInPlace(0x022A49U, "NEW GAME ",     "NUEVA    ");
    patchAsciiInPlace(0x022BA2U, "PRESS START",   "PULSA START");
    patchAsciiInPlace(0x0238AAU, "PRESS START",   "PULSA START");
    patchAsciiInPlace(0x02631EU, "ARE_YOU_SURE?", "ESTAS_SEGURO?");
    patchAsciiInPlace(0x02657EU, "MODE",          "MODO");
    patchAsciiInPlace(0x0265A8U, "DAMAGE NUMBER", "NUM. DE DANO");
    patchAsciiInPlace(0x0265B6U, "WINDOW ON",     "VENTANA");
    patchAsciiInPlace(0x0265C0U, "ITEM AUTO USE", "USO AUTO.");
    patchAsciiInPlace(0x0265CEU, "MOUSE ENABLE",  "ACTIV. RATON");
    patchAsciiInPlace(0x0265DBU, "MODE0",         "MODO0");
    patchAsciiInPlace(0x0265E1U, "MODE1",         "MODO1");
    patchAsciiInPlace(0x0265E7U, "MODE2",         "MODO2");
    patchAsciiInPlace(0x0265EDU, "MODE3",         "MODO3");
    patchAsciiInPlace(0x0266A2U, "MAIN",          "MENU");
    patchAsciiInPlace(0x0268BCU, "SORT",          "ORD.");
    patchAsciiInPlace(0x026D0CU, "MAGIC",         "MAGIA");
    patchAsciiInPlace(0x027028U, "DOCUMENT",      "NOTAS");
    patchAsciiInPlace(0x0273B6U, "LIFE ",         "VIDA ");
    patchAsciiInPlace(0x0273C0U, "GOLD ",         "ORO  ");
    patchAsciiInPlace(0x0273C8U, "PLAY TIME ",    "TIEMPO    ");
    patchAsciiInPlace(0x02786AU, "FLOOR ",        "PISO  ");
    patchAsciiInPlace(0x027962U, "FLOOR",         "PISO");
    patchAsciiInPlace(0x027CB4U, "LANGUAGE",      "IDIOMA");
    patchAsciiInPlace(0x027CD6U, "LANGUAGE",      "IDIOMA");
    // Opcion YES -> SI en los cuadros de eleccion de dialogos (texto 0x1B2A53 + boton grafico 4bpp
    // 4x2 tiles en 0x1AB436 [activo], 0x1AB536 [inactivo] y 0x1AB636 [pulsado], tabla iconos 0x04FCCA).
    patchAsciiInPlace(0x1B2A53U, "YES",           "SI");
    if (data_.size() >= 0x1AB736U &&
        read16(0x04FD5EU) == 0x8D1AU && read16(0x04FD60U) == 0xB436U &&
        read16(0x04FD62U) == 0x8D1AU && read16(0x04FD64U) == 0xB536U) {
        static constexpr const char* kSiGlyph[7] = {
            ".#####...####",
            "##...##...##.",
            "###.......##.",
            ".####.....##.",
            "...###....##.",
            "##...##...##.",
            ".#####...####",
        };
        auto patchYesButton4x2 = [&](uint32_t baseAddr, uint8_t stoneNibble, uint8_t letterNibble, uint8_t shadowNibble) {
            auto setPx = [&](int x, int y, uint8_t nib) {
                const int col = x >> 3;
                const int tileRow = y >> 3;
                const int lx = x & 7;
                const int ly = y & 7;
                const uint32_t byteAddr = baseAddr + static_cast<uint32_t>((col * 2 + tileRow) * 32 + ly * 4 + (lx >> 1));
                if ((lx & 1) == 0) {
                    data_[byteAddr] = static_cast<uint8_t>((data_[byteAddr] & 0x0FU) | ((nib & 0x0FU) << 4));
                } else {
                    data_[byteAddr] = static_cast<uint8_t>((data_[byteAddr] & 0xF0U) | (nib & 0x0FU));
                }
            };
            // Limpiar el area interior del boton (conservando bordes, biseles y remaches)
            for (int y = 4; y <= 11; ++y) {
                for (int x = 4; x <= 27; ++x) {
                    setPx(x, y, stoneNibble);
                }
            }
            // Sombra 1 px abajo + letras SI centradas en x=10..22, y=4..10
            for (int r = 0; r < 7; ++r) {
                for (int c = 0; c < 13; ++c) {
                    if (kSiGlyph[r][c] == '#') {
                        setPx(10 + c, 4 + r + 1, shadowNibble);
                    }
                }
            }
            for (int r = 0; r < 7; ++r) {
                for (int c = 0; c < 13; ++c) {
                    if (kSiGlyph[r][c] == '#') {
                        setPx(10 + c, 4 + r, letterNibble);
                    }
                }
            }
        };
        patchYesButton4x2(0x1AB436U, 0x0CU, 0x01U, 0x0DU); // Icono 0x25: SI seleccionado (brillante)
        patchYesButton4x2(0x1AB536U, 0x0DU, 0x01U, 0x0EU); // Icono 0x26: SI sin seleccionar (atenuado)
        patchYesButton4x2(0x1AB636U, 0x0EU, 0x0DU, 0x0FU); // Icono 0x27: SI pulsado (oscuro)
    }

    // 5 etiquetas ligeramente mas largas en castellano (INICIO, INVENTARIO, GUARDAR, EQUIPO, MAPA)
    // alojadas en el hueco libre 0xFF verificado de 0x027D50..0x027DC0 (dentro de +-32 KB).
    bool menuFreeSpace = (data_.size() >= 0x027DC0U);
    if (menuFreeSpace) {
        for (uint32_t a = 0x027D50U; a < 0x027DC0U; ++a) {
            if (data_[a] != 0xFFU) {
                menuFreeSpace = false;
                break;
            }
        }
    }
    if (menuFreeSpace) {
        uint32_t cursor = 0x027D50U;
        auto redirectMenuString = [&](uint32_t offsetFieldAddr, uint16_t expectedRel, const char* text) {
            if (read16(offsetFieldAddr) != expectedRel) {
                return;
            }
            const size_t len = std::strlen(text);
            if (cursor + len + 2U > 0x027DC0U) {
                return;
            }
            const uint32_t strAddr = cursor;
            for (size_t i = 0; i < len; ++i) {
                data_[cursor++] = static_cast<uint8_t>(text[i]);
            }
            data_[cursor++] = 0x00U;
            if ((cursor & 1U) != 0U) {
                data_[cursor++] = 0xFFU;
            }
            const int32_t rel = static_cast<int32_t>(strAddr) - static_cast<int32_t>(offsetFieldAddr);
            if (rel >= -32768 && rel <= 32767) {
                patchWord16(offsetFieldAddr, static_cast<uint16_t>(static_cast<int16_t>(rel)));
            }
        };

        redirectMenuString(0x02243EU, 0xFFF6U, "INICIO");
        redirectMenuString(0x026816U, 0xFFF2U, "INVENTARIO");
        redirectMenuString(0x026AA2U, 0xFFF6U, "GUARDAR");
        redirectMenuString(0x026B78U, 0xFFF6U, "EQUIPO");
        redirectMenuString(0x027176U, 0xFFF8U, "MAPA");
        redirectMenuString(0x02784CU, 0x0025U, "CIUDAD");
    }

    // 4) Traduccion al castellano de los 16 conjuros de magia (tabla fija en 0x163E7E..0x163F2E):
    patchAsciiInPlace(0x163E7EU, "NO MAGIC  ",  "SIN MAGIA ");
    patchAsciiInPlace(0x163E89U, "  WIND    ",  " VIENTO   ");
    patchAsciiInPlace(0x163E94U, "  FIRE    ",  "  FUEGO   ");
    patchAsciiInPlace(0x163E9FU, "EARTHQUAKE",  "TERREMOTO ");
    patchAsciiInPlace(0x163EAAU, "  HEAL    ",  "  CURAR   ");
    patchAsciiInPlace(0x163EB5U, "FIRE WIND ",  "TORBELLINO");
    patchAsciiInPlace(0x163EC0U, "  METEOR  ",  " METEORO  ");
    patchAsciiInPlace(0x163ECBU, " GUARDIAN ",  " GUARDIAN ");
    patchAsciiInPlace(0x163ED6U, "  ICE     ",  "  HIELO   ");
    patchAsciiInPlace(0x163EE1U, " THUNDER  ",  "  TRUENO  ");
    patchAsciiInPlace(0x163EECU, "  CURE    ",  "  SANAR   ");
    patchAsciiInPlace(0x163EF7U, "NEEDLCRCK ",  "  AGUJAS  ");
    patchAsciiInPlace(0x163F02U, " SHIELD   ",  "  ESCUDO  ");
    patchAsciiInPlace(0x163F0DU, "TURN UNDEAD", " EXORCISMO ");
    patchAsciiInPlace(0x163F19U, " CONFUSE  ",  " CONFUSION");
    patchAsciiInPlace(0x163F24U, "JUDGEMENT ",  "  JUICIO  ");

    // 5) Traduccion al castellano de las 16 categorias de equipo e inventario
    //    (5 tablas de offsets relativos que apuntan al mismo bloque compartido 0x1B2258..0x1B22C9:
    //     0x1B1E3E, 0x1B21D0, 0x1B2620, 0x1B29B0 [ES] y 0x1B2D36):
    if (data_.size() >= 0x1B2E00U &&
        read16(0x1B21D0U) == 0x0088U && read16(0x1B21EEU) == 0x00D5U &&
        data_[0x1B2258U] == 'E' && data_[0x1B22C3U] == 'G') {
        static constexpr const char* kEsCategories[16] = {
            "ELEM.",    // 0: ELEMENT
            "ARMA",     // 1: WEAPON
            "ARMADURA", // 2: ARMOUR
            "GUANTE",   // 3: GAUNTLET
            "AMULETO",  // 4: AMULET
            "BOTA",     // 5: BOOT
            "COMIDA",   // 6: FOOD
            "BEBIDA",   // 7: DRINK
            "MEDICINA", // 8: MEDICINE
            "LLAVE",    // 9: KEY
            "ESPECIAL", // 10: SPECIAL
            "NOTAS",    // 11: DOCUMENT
            "ARMAS",    // 12: WEAPONS
            "ESCUDO",   // 13: SHIELD
            "AMULETOS", // 14: AMULETS
            "GUANTES",  // 15: GLOVES
        };
        static constexpr uint32_t kCategoryTables[5] = {
            0x1B1E3EU, 0x1B21D0U, 0x1B2620U, 0x1B29B0U, 0x1B2D36U
        };
        uint32_t catCursor = 0x1B2258U;
        for (uint32_t i = 0; i < 16U; ++i) {
            const char* s = kEsCategories[i];
            const size_t len = std::strlen(s);
            if (catCursor + len + 1U > 0x1B22CAU) {
                break;
            }
            for (uint32_t tableBase : kCategoryTables) {
                const uint32_t entryAddr = tableBase + i * 2U;
                const uint16_t rel = static_cast<uint16_t>(
                    static_cast<int32_t>(catCursor) - static_cast<int32_t>(entryAddr));
                patchWord16(entryAddr, rel);
            }
            for (size_t k = 0; k < len; ++k) {
                data_[catCursor++] = static_cast<uint8_t>(s[k]);
            }
            data_[catCursor++] = 0x00U;
        }
    }

    // 6) Trampolines de Modo Dios y One Shot para Light Crusader en espacio libre al final de la ROM
    //    (0x1FFF40..0x1FFFA7 — reubicados desde 0x1FFD00 porque 0x1FFD00..0x1FFD6F lo ocupan los helpers 7B):
    //    - Hook A (0x0122C2 -> 0x1FFF40, $A130EC): si a5 == ($AA0A).w o ($E88C).w (Sir David), devuelve C=1 al instante
    //      (invulnerabilidad total: 0 dano, 0 retroceso, 0 estados alterados).
    //    - Hook B (0x012310 -> 0x1FFF80, $A130DE): si a5 != Sir David (enemigo/jefe) y el golpe ha superado defensa,
    //      ajusta d2 = $0038(a5) (vida restante exacta) para derrotar de 1 solo golpe de forma limpia.
    if (data_.size() >= 0x200000U &&
        read16(0x0122C2U) == 0x4A6DU && read16(0x0122C4U) == 0x0038U && read16(0x0122C6U) == 0x6774U &&
        read16(0x012310U) == 0x082DU && read16(0x012312U) == 0x0001U && read16(0x012314U) == 0x0007U) {
        bool tailFree = true;
        for (uint32_t a = 0x1FFF40U; a < 0x1FFFB0U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                tailFree = false;
                break;
            }
        }
        if (tailFree) {
            static constexpr uint16_t kGodInvulnStub[] = {
                // 0x1FFF40:
                0x4A79U, 0x00A1U, 0x30ECU, // tst.w ($00A130EC).l
                0x6718U,                   // beq.s +24 (0x1FFF60)
                0xBAF8U, 0xAA0AU,          // cmpa.w ($AA0A).w, a5
                0x6706U,                   // beq.s +6  (0x1FFF54)
                0xBAF8U, 0xE88CU,          // cmpa.w ($E88C).w, a5
                0x660CU,                   // bne.s +12 (0x1FFF60)
                // immune (0x1FFF54):
                0x003CU, 0x0001U,          // ori #1, ccr
                0x4E75U,                   // rts
                0x4E71U, 0x4E71U, 0x4E71U, // nop padding hasta 0x1FFF60
                // normal (0x1FFF60):
                0x4A6DU, 0x0038U,          // tst.w $0038(a5)
                0x6706U,                   // beq.s +6  (0x1FFF6C)
                0x4EF9U, 0x0001U, 0x22C8U, // jmp ($000122C8).l
                // dead (0x1FFF6C):
                0x4EF9U, 0x0001U, 0x233CU  // jmp ($0001233C).l
            };
            for (size_t i = 0; i < sizeof(kGodInvulnStub) / sizeof(kGodInvulnStub[0]); ++i) {
                patchWord16(0x1FFF40U + static_cast<uint32_t>(i * 2U), kGodInvulnStub[i]);
            }
            patchWord16(0x0122C2U, 0x4EF9U);
            patchWord16(0x0122C4U, 0x001FU);
            patchWord16(0x0122C6U, 0xFF40U);

            static constexpr uint16_t kGodOneHitStub[] = {
                // 0x1FFF80 (controlado independientemente por One Shot en $00A130DE):
                0x4A79U, 0x00A1U, 0x30DEU, // tst.w ($00A130DE).l
                0x6710U,                   // beq.s +16 (0x1FFF98)
                0xBAF8U, 0xAA0AU,          // cmpa.w ($AA0A).w, a5
                0x670AU,                   // beq.s +10 (0x1FFF98)
                0xBAF8U, 0xE88CU,          // cmpa.w ($E88C).w, a5
                0x6704U,                   // beq.s +4  (0x1FFF98)
                0x342DU, 0x0038U,          // move.w $0038(a5), d2 (1-hit kill)
                // resume (0x1FFF98):
                0x023CU, 0x00FEU,          // andi #$FE, ccr (garantizar C=0)
                0x082DU, 0x0001U, 0x0007U, // btst #1, $0007(a5)
                0x4EF9U, 0x0001U, 0x2316U  // jmp ($00012316).l
            };
            for (size_t i = 0; i < sizeof(kGodOneHitStub) / sizeof(kGodOneHitStub[0]); ++i) {
                patchWord16(0x1FFF80U + static_cast<uint32_t>(i * 2U), kGodOneHitStub[i]);
            }
            patchWord16(0x012310U, 0x4EF9U);
            patchWord16(0x012312U, 0x001FU);
            patchWord16(0x012314U, 0xFF80U);
        }
    }

    // 6b) Debug "Abrir todas las puertas" ($00A130DC != 0) en espacio libre 0x1FFFA8..0x1FFFF5:
    //     3 hooks verificados al byte contra la ROM (0x00CEE4..0x00CEF5 y 0x00CF54..0x00CFD2 100% intactos):
    //     - Hook 1 (0x00CEF6 -> 0x1FFFA8): escaleras y pasadizos ocultos siempre abiertos.
    //     - Hook 2 (0x00CF0A -> 0x1FFFC2): al cargar cada sala, abre pasadizos en 0x00CF10.
    //     - Hook 3 (0x01578E -> 0x1FFFDC): comprobador maestro de puertas azules bloqueadas
    //       (puzles de rayos como P1-02, salas de enemigos, llaves y sellos "Puerta blocada" como P1-05):
    //       si $A130DC != 0 salta a 0x0157D0 (abre la puerta al instante sin pedir llave ni puzle).
    //     Con $A130DC == 0 (cheat OFF), los 3 hooks ejecutan exactamente el codigo original.
    if (data_.size() >= 0x200000U &&
        read16(0x00CEF6U) == 0x026DU && read16(0x00CEF8U) == 0x7FFFU && read16(0x00CEFAU) == 0x0006U &&
        read16(0x00CF0AU) == 0xB078U && read16(0x00CF0CU) == 0xF018U && read16(0x00CF0EU) == 0x6602U &&
        read16(0x01578EU) == 0x4EB9U && read16(0x015790U) == 0x0001U && read16(0x015792U) == 0xB14AU) {
        bool freeA8 = true;
        for (uint32_t a = 0x1FFFA8U; a < 0x1FFFF8U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                freeA8 = false;
                break;
            }
        }
        if (freeA8) {
            static constexpr uint16_t kOpenDoorsStubs[] = {
                // Stub 1 @ 0x1FFFA8 (Hook 0x00CEF6 — escaleras/pasadizos):
                0x4A79U, 0x00A1U, 0x30DCU, // tst.w ($00A130DC).l
                0x660CU,                   // bne.s +12 (0x1FFFBC -> ABRIR!)
                0x026DU, 0x7FFFU, 0x0006U, // andi.w #$7FFF, $0006(a5) (cierre original)
                0x4EF9U, 0x0000U, 0xCEFCU, // jmp ($0000CEFC).l
                // open @ 0x1FFFBC:
                0x4EF9U, 0x0000U, 0xCEE8U, // jmp ($0000CEE8).l (ABRIR!)

                // Stub 2 @ 0x1FFFC2 (Hook 0x00CF0A — init pasadizos):
                0x4A79U, 0x00A1U, 0x30DCU, // tst.w ($00A130DC).l
                0x6606U,                   // bne.s +6  (0x1FFFD0 -> ABRIR!)
                0xB078U, 0xF018U,          // cmp.w ($F018).w, d0
                0x6606U,                   // bne.s +6  (0x1FFFD6 -> normal)
                // init_open @ 0x1FFFD0:
                0x4EF9U, 0x0000U, 0xCF10U, // jmp ($0000CF10).l (bsr 0x00CEE8 -> ABRIR!)
                // init_normal @ 0x1FFFD6:
                0x4EF9U, 0x0000U, 0xCF12U, // jmp ($0000CF12).l

                // Stub 3 @ 0x1FFFDC (Hook 0x01578E — puertas azules de puzles/rayos/enemigos/llaves):
                0x4A79U, 0x00A1U, 0x30DCU, // tst.w ($00A130DC).l
                0x660CU,                   // bne.s +12 (0x1FFFF0 -> ABRIR PUERTA AZUL!)
                0x4EB9U, 0x0001U, 0xB14AU, // jsr ($0001B14A).l (comprobacion original)
                0x4EF9U, 0x0001U, 0x5794U, // jmp ($00015794).l (bcs.s rts original)
                // blue_open @ 0x1FFFF0:
                0x4EF9U, 0x0001U, 0x57D0U  // jmp ($000157D0).l (abrir puerta + C=0!)
            };
            for (size_t i = 0; i < sizeof(kOpenDoorsStubs) / sizeof(kOpenDoorsStubs[0]); ++i) {
                patchWord16(0x1FFFA8U + static_cast<uint32_t>(i * 2U), kOpenDoorsStubs[i]);
            }
            patchWord16(0x00CEF6U, 0x4EF9U);
            patchWord16(0x00CEF8U, 0x001FU);
            patchWord16(0x00CEFAU, 0xFFA8U);

            patchWord16(0x00CF0AU, 0x4EF9U);
            patchWord16(0x00CF0CU, 0x001FU);
            patchWord16(0x00CF0EU, 0xFFC2U);

            patchWord16(0x01578EU, 0x4EF9U);
            patchWord16(0x015790U, 0x001FU);
            patchWord16(0x015792U, 0xFFDCU);
        }
    }

    // 6c) Hook 4 de "Abrir todas las puertas" ($00A130DC != 0) en espacio libre 0x1FFCC0..0x1FFCF3:
    //     Intercepta el generador oficial de objetos de sala (0x006F86) para NO generar las puertas
    //     bloqueadoras: 0xB013 (34 puertas azules de rayos como P1-02, enemigos, llaves como P1-05),
    //     0xB00C (77 puertas de rejas/explosiones/llaves), 0xB00D (10 compuertas selladas) y 0xB015
    //     (61 controladores "Puerta blocada."), dejando libres todos los pasos 0xC000.
    //     Con $A130DC == 0 ejecuta exactamente las instrucciones originales (andi.w #$7FFF,d1; move.w (a0)+,d6).
    if (data_.size() >= 0x200000U &&
        read16(0x006F86U) == 0x0241U && read16(0x006F88U) == 0x7FFFU && read16(0x006F8AU) == 0x3C18U) {
        bool freeC0 = true;
        for (uint32_t a = 0x1FFCC0U; a < 0x1FFCF8U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                freeC0 = false;
                break;
            }
        }
        if (freeC0) {
            static constexpr uint16_t kSpawnerSkipDoorsStub[] = {
                // Stub 4 @ 0x1FFCC0 (Hook 0x006F86 — omitir puertas bloqueadoras al cargar sala):
                0x4A79U, 0x00A1U, 0x30DCU, // tst.w ($00A130DC).l
                0x6718U,                   // beq.s +24 (0x1FFCE0 -> normal)
                0x0C41U, 0xB013U,          // cmpi.w #$B013, d1 (puerta azul: rayos/enemigos/llaves)
                0x671EU,                   // beq.s +30 (0x1FFCEC -> skip!)
                0x0C41U, 0xB00CU,          // cmpi.w #$B00C, d1 (puerta rejas/explosion/llave)
                0x6718U,                   // beq.s +24 (0x1FFCEC -> skip!)
                0x0C41U, 0xB00DU,          // cmpi.w #$B00D, d1 (compuerta sellada)
                0x6712U,                   // beq.s +18 (0x1FFCEC -> skip!)
                0x0C41U, 0xB015U,          // cmpi.w #$B015, d1 (controlador "Puerta blocada.")
                0x670CU,                   // beq.s +12 (0x1FFCEC -> skip!)
                // normal @ 0x1FFCE0:
                0x0241U, 0x7FFFU,          // andi.w #$7FFF, d1
                0x3C18U,                   // move.w (a0)+, d6
                0x4EF9U, 0x0000U, 0x6F8CU, // jmp ($00006F8C).l
                // skip @ 0x1FFCEC:
                0x5C88U,                   // addq.l #6, a0 (saltar w1, x, y)
                0x4EF9U, 0x0000U, 0x6F7AU  // jmp ($00006F7A).l (siguiente objeto)
            };
            for (size_t i = 0; i < sizeof(kSpawnerSkipDoorsStub) / sizeof(kSpawnerSkipDoorsStub[0]); ++i) {
                patchWord16(0x1FFCC0U + static_cast<uint32_t>(i * 2U), kSpawnerSkipDoorsStub[i]);
            }
            patchWord16(0x006F86U, 0x4EF9U);
            patchWord16(0x006F88U, 0x001FU);
            patchWord16(0x006F8AU, 0xFCC0U);
        }
    }

    // 7) Correccion de auto-repeticion de cruceta en menus/inventario (0x001DFC -> 0x1FFD80):
    //    La rutina original no limpiaba ($EBA1).w al soltar la cruceta, por lo que al dar varias
    //    pulsaciones cortas en la misma direccion el contador ($EBA0).w seguia bajando hasta 0 y
    //    disparaba un movimiento doble inesperado. Al limpiar ($EBA1).w al soltar, cada toque corto
    //    mueve exactamente 1 casilla mientras mantener pulsado conserva el desplazamiento continuo.
    if (data_.size() >= 0x200000U &&
        read16(0x001DFCU) == 0x1038U && read16(0x001DFEU) == 0xEBA6U &&
        read16(0x001E00U) == 0x0200U && read16(0x001E02U) == 0x000FU &&
        read16(0x001E04U) == 0x6724U) {
        bool free80 = true;
        for (uint32_t a = 0x1FFD80U; a < 0x1FFD9CU; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                free80 = false;
                break;
            }
        }
        if (free80) {
            static constexpr uint16_t kMenuRepeatFixStub[] = {
                // 0x1FFD80:
                0x1038U, 0xEBA6U,          // move.b ($EBA6).w, d0
                0x0200U, 0x000FU,          // andi.b #$0F, d0
                0x660AU,                   // bne.s  0x1FFD94
                0x4238U, 0xEBA1U,          // clr.b  ($EBA1).w (limpiar direccion previa al soltar)
                0x4EF9U, 0x0000U, 0x1E2AU, // jmp    ($00001E2A).l
                // 0x1FFD94:
                0x4EF9U, 0x0000U, 0x1E06U  // jmp    ($00001E06).l
            };
            for (size_t i = 0; i < sizeof(kMenuRepeatFixStub) / sizeof(kMenuRepeatFixStub[0]); ++i) {
                patchWord16(0x1FFD80U + static_cast<uint32_t>(i * 2U), kMenuRepeatFixStub[i]);
            }
            patchWord16(0x001DFCU, 0x4EF9U);
            patchWord16(0x001DFEU, 0x001FU);
            patchWord16(0x001E00U, 0xFD80U);
            patchWord16(0x001E02U, 0x4E71U);
            patchWord16(0x001E04U, 0x4E71U);
        }
    }

    // 8) Mecanica de Doble Salto (Debug / futuro Cheat) en 0x00DB92 -> 0x1FFDA0:
    //    Lee $A130EE (habilitado) y $A130EA (usado en el salto actual, limpiado al tocar suelo).
    //    Si Sir David esta en el aire (bit 11 de $0006(a5) == 0) y pulsa C (d1 == 6), aplica un
    //    segundo impulso vertical saltando limpiamente a la rutina oficial de salto (0x00DBD4).
    if (data_.size() >= 0x200000U &&
        read16(0x00DB92U) == 0x41FBU && read16(0x00DB94U) == 0x1006U &&
        read16(0x00DB96U) == 0xD0D0U && read16(0x00DB98U) == 0x4ED0U) {
        bool freeA0 = true;
        for (uint32_t a = 0x1FFDA0U; a < 0x1FFDD8U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                freeA0 = false;
                break;
            }
        }
        if (freeA0) {
            static constexpr uint16_t kDoubleJumpStub[] = {
                // 0x1FFDA0:
                0x0C41U, 0x0006U,                   // cmpi.w #6, d1 (boton C / Salto recien pulsado?)
                0x6626U,                            // bne.s  0x1FFDCC
                0x4A79U, 0x00A1U, 0x30EEU,          // tst.w  ($00A130EE).l (Doble Salto activo?)
                0x671EU,                            // beq.s  0x1FFDCC
                0x4A79U, 0x00A1U, 0x30EAU,          // tst.w  ($00A130EA).l (ya usado en este salto?)
                0x6616U,                            // bne.s  0x1FFDCC
                0x082DU, 0x000BU, 0x0006U,          // btst   #11, $0006(a5) (ya en el suelo?)
                0x660EU,                            // bne.s  0x1FFDCC
                0x33FCU, 0x0001U, 0x00A1U, 0x30EAU, // move.w #1, ($00A130EA).l (marcar usado)
                0x4EF9U, 0x0000U, 0xDBD4U,          // jmp    ($0000DBD4).l (lanzar impulso de salto)
                // normal dispatch (0x1FFDCC):
                0x41F9U, 0x0000U, 0xDB9AU,          // lea    ($0000DB9A).l, a0
                0xD0C1U,                            // adda.w d1, a0
                0xD0D0U,                            // adda.w (a0), a0
                0x4ED0U                             // jmp    (a0)
            };
            for (size_t i = 0; i < sizeof(kDoubleJumpStub) / sizeof(kDoubleJumpStub[0]); ++i) {
                patchWord16(0x1FFDA0U + static_cast<uint32_t>(i * 2U), kDoubleJumpStub[i]);
            }
            patchWord16(0x00DB92U, 0x4EF9U);
            patchWord16(0x00DB94U, 0x001FU);
            patchWord16(0x00DB96U, 0xFDA0U);
            patchWord16(0x00DB98U, 0x4E71U);
        }
    }

    // 9) Accesos directos de 6 botones (X=Mapa, Y=Inventario, Z=Magia) en 0x1FFDE0..0x1FFE73:
    //    - Hook A (0x00378A -> 0x1FFDE0): en partida, Start abre MAIN (0) y X/Y/Z ($A130E8=1/2/3)
    //      guardan el destino en $A130E6 y abren el menu de pausa ($EA06=$0014) tras las comprobaciones.
    //    - Hook B (0x003AB4 -> 0x1FFE20): selecciona la pantalla raiz ($EC14) segun $A130E6:
    //      0=MAIN (0x0266A8), 1=MAP (0x027172), 2=INVENTORY (0x026812), 3=MAGIC (0x026D12).
    //    - Hook C (0x003B0A -> 0x1FFE50): volver a pulsar el mismo boton X/Y/Z cierra el menu.
    if (data_.size() >= 0x200000U &&
        read16(0x00378AU) == 0x0838U && read16(0x00378CU) == 0x0007U && read16(0x00378EU) == 0xEBA7U &&
        read16(0x003AB4U) == 0x21FCU && read16(0x003AB6U) == 0x0002U && read16(0x003AB8U) == 0x66A8U &&
        read16(0x003B0AU) == 0x0838U && read16(0x003B0CU) == 0x0007U && read16(0x003B0EU) == 0xEBA7U) {
        bool freeE0 = true;
        for (uint32_t a = 0x1FFDE0U; a < 0x1FFE78U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                freeE0 = false;
                break;
            }
        }
        if (freeE0) {
            static constexpr uint16_t kShortcutOpenStub[] = {
                // 0x1FFDE0:
                0x0838U, 0x0007U, 0xEBA7U, // btst   #7, ($EBA7).w (Start?)
                0x670EU,                   // beq.s  0x1FFDF6
                0x4279U, 0x00A1U, 0x30E6U, // clr.w  ($00A130E6).l (target = 0 MAIN)
                0x4EF9U, 0x0000U, 0x3792U, // jmp    ($00003792).l
                0x4E71U,                   // nop
                // 0x1FFDF6:
                0x3039U, 0x00A1U, 0x30E8U, // move.w ($00A130E8).l, d0 (1=X, 2=Y, 3=Z)
                0x670EU,                   // beq.s  0x1FFE0C
                0x33C0U, 0x00A1U, 0x30E6U, // move.w d0, ($00A130E6).l
                0x4EF9U, 0x0000U, 0x37AAU, // jmp    ($000037AA).l (comprobar vivo/sin escena -> pausa)
                0x4E71U,                   // nop
                // 0x1FFE0C:
                0x4EF9U, 0x0000U, 0x37DAU  // jmp    ($000037DA).l
            };
            for (size_t i = 0; i < sizeof(kShortcutOpenStub) / sizeof(kShortcutOpenStub[0]); ++i) {
                patchWord16(0x1FFDE0U + static_cast<uint32_t>(i * 2U), kShortcutOpenStub[i]);
            }
            patchWord16(0x00378AU, 0x4EF9U);
            patchWord16(0x00378CU, 0x001FU);
            patchWord16(0x00378EU, 0xFDE0U);
            patchWord16(0x003790U, 0x4E71U);

            static constexpr uint16_t kShortcutRootStub[] = {
                // 0x1FFE20:
                0x3039U, 0x00A1U, 0x30E6U, // move.w ($00A130E6).l, d0
                0x0240U, 0x0003U,          // andi.w #3, d0
                0xE548U,                   // lsl.w  #2, d0
                0x41FAU, 0x000AU,          // lea    (10,pc), a0 -> 0x1FFE38
                0x21F0U, 0x0000U, 0xEC14U, // move.l (0,a0,d0.w), ($EC14).w
                0x4E75U,                   // rts
                // Tabla de pantallas raiz (0x1FFE38):
                0x0002U, 0x66A8U,          // [0] MAIN
                0x0002U, 0x7172U,          // [1] MAP (X)
                0x0002U, 0x6812U,          // [2] INVENTORY (Y)
                0x0002U, 0x6D12U           // [3] MAGIC (Z)
            };
            for (size_t i = 0; i < sizeof(kShortcutRootStub) / sizeof(kShortcutRootStub[0]); ++i) {
                patchWord16(0x1FFE20U + static_cast<uint32_t>(i * 2U), kShortcutRootStub[i]);
            }
            patchWord16(0x003AB4U, 0x4EF9U);
            patchWord16(0x003AB6U, 0x001FU);
            patchWord16(0x003AB8U, 0xFE20U);
            patchWord16(0x003ABAU, 0x4E71U);

            static constexpr uint16_t kShortcutCloseStub[] = {
                // 0x1FFE50:
                0x0838U, 0x0007U, 0xEBA7U, // btst   #7, ($EBA7).w (Start?)
                0x6610U,                   // bne.s  0x1FFE68
                0x3039U, 0x00A1U, 0x30E8U, // move.w ($00A130E8).l, d0 (X/Y/Z?)
                0x670EU,                   // beq.s  0x1FFE6E
                0xB079U, 0x00A1U, 0x30E6U, // cmp.w  ($00A130E6).l, d0 (mismo boton que lo abrio?)
                0x6606U,                   // bne.s  0x1FFE6E
                // 0x1FFE68 (cerrar menu):
                0x4EF9U, 0x0000U, 0x3B12U, // jmp    ($00003B12).l
                // 0x1FFE6E (seguir en menu):
                0x4EF9U, 0x0000U, 0x3B2EU  // jmp    ($00003B2E).l
            };
            for (size_t i = 0; i < sizeof(kShortcutCloseStub) / sizeof(kShortcutCloseStub[0]); ++i) {
                patchWord16(0x1FFE50U + static_cast<uint32_t>(i * 2U), kShortcutCloseStub[i]);
            }
            patchWord16(0x003B0AU, 0x4EF9U);
            patchWord16(0x003B0CU, 0x001FU);
            patchWord16(0x003B0EU, 0xFE50U);
            patchWord16(0x003B10U, 0x4E71U);
        }
    }

    // 10) Sonda de pantalla de Mapa activa (0x02731A -> 0x1FFE80) + Cheats Sin Hielo ($A130E4)
    //     y Sin Viento ($A130E2) en 0x1FFE80..0x1FFF34 (Fase 7N):
    if (data_.size() >= 0x200000U) {
        bool freeM = true;
        for (uint32_t a = 0x1FFE80U; a < 0x1FFF40U; ++a) {
            if (data_[a] != 0xFFU && data_[a] != 0x00U) {
                freeM = false;
                break;
            }
        }
        if (freeM) {
            // 10a) Mapa abierto (0x02731A: jsr $000221C6): marca $A130E0 = 1 cada fotograma del mapa.
            if (read16(0x02731AU) == 0x4EB9U && read16(0x02731CU) == 0x0002U && read16(0x02731EU) == 0x21C6U) {
                static constexpr uint16_t kMapActiveStub[] = {
                    0x33FCU, 0x0001U, 0x00A1U, 0x30E0U, // move.w #1, ($00A130E0).l
                    0x4EF9U, 0x0002U, 0x21C6U           // jmp    ($000221C6).l
                };
                for (size_t i = 0; i < sizeof(kMapActiveStub) / sizeof(kMapActiveStub[0]); ++i) {
                    patchWord16(0x1FFE80U + static_cast<uint32_t>(i * 2U), kMapActiveStub[i]);
                }
                patchWord16(0x02731AU, 0x4EB9U);
                patchWord16(0x02731CU, 0x001FU);
                patchWord16(0x02731EU, 0xFE80U);
            }

            // 10b) Cheat Sin Hielo ($A130E4): enmascara el bit 1 de $FFEB38 en 0x00DE6E y 0x00E5BA.
            if (read16(0x00DE6EU) == 0x1E38U && read16(0x00DE70U) == 0xEB38U &&
                read16(0x00DE72U) == 0x6100U && read16(0x00DE74U) == 0x01E6U &&
                read16(0x00E5BAU) == 0x0838U && read16(0x00E5BCU) == 0x0001U && read16(0x00E5BEU) == 0xEB38U) {
                static constexpr uint16_t kNoIceMoveStub[] = {
                    0x1E38U, 0xEB38U,                   // move.b ($EB38).w, d7
                    0x4A79U, 0x00A1U, 0x30E4U,          // tst.w  ($00A130E4).l
                    0x6704U,                            // beq.s  +4
                    0x0207U, 0x00FDU,                   // andi.b #$FD, d7
                    0x4EF9U, 0x0000U, 0xE05AU           // jmp    ($0000E05A).l
                };
                for (size_t i = 0; i < sizeof(kNoIceMoveStub) / sizeof(kNoIceMoveStub[0]); ++i) {
                    patchWord16(0x1FFE90U + static_cast<uint32_t>(i * 2U), kNoIceMoveStub[i]);
                }
                patchWord16(0x00DE6EU, 0x4EB9U);
                patchWord16(0x00DE70U, 0x001FU);
                patchWord16(0x00DE72U, 0xFE90U);
                patchWord16(0x00DE74U, 0x4E71U);

                static constexpr uint16_t kNoIceStopStub[] = {
                    0x4A79U, 0x00A1U, 0x30E4U,          // tst.w  ($00A130E4).l
                    0x6608U,                            // bne.s  +8 -> ori #$04, ccr
                    0x0838U, 0x0001U, 0xEB38U,          // btst   #1, ($EB38).w
                    0x4E75U,                            // rts
                    0x003CU, 0x0004U,                   // ori    #$04, ccr (Z=1)
                    0x4E75U                             // rts
                };
                for (size_t i = 0; i < sizeof(kNoIceStopStub) / sizeof(kNoIceStopStub[0]); ++i) {
                    patchWord16(0x1FFEB0U + static_cast<uint32_t>(i * 2U), kNoIceStopStub[i]);
                }
                patchWord16(0x00E5BAU, 0x4EB9U);
                patchWord16(0x00E5BCU, 0x001FU);
                patchWord16(0x00E5BEU, 0xFEB0U);
            }

            // 10c) Cheat Sin Viento ni Corrientes ($A130E2):
            //      - B075 (0x00AFEC): anula empuje y particulas de viento a rafagas (P4-08).
            //      - B02E (0x00AEA8 y 0x00AE70): omite SOLO el empuje de corriente (jsr $0001673A) y sus
            //        particulas, ejecutando siempre 0x00AEAE (bset #5,$0007(a4) + evento $36) para conservar
            //        la natacion normal en salas de agua (P1-27, P2-2B/2C/2E, P3-35/36).
            if (read16(0x00AFECU) == 0x4A6DU && read16(0x00AFEEU) == 0x0008U && read16(0x00AFF0U) == 0x670AU) {
                static constexpr uint16_t kNoWindB075Stub[] = {
                    0x4A79U, 0x00A1U, 0x30E2U,          // tst.w  ($00A130E2).l
                    0x670AU,                            // beq.s  +10
                    0x42ADU, 0x0028U,                   // clr.l  $0028(a5)
                    0x42ADU, 0x002CU,                   // clr.l  $002C(a5)
                    0x4E75U,                            // rts
                    0x4A6DU, 0x0008U,                   // tst.w  $0008(a5)
                    0x6706U,                            // beq.s  +6
                    0x4EF9U, 0x0000U, 0xAFF2U,          // jmp    ($0000AFF2).l
                    0x4EF9U, 0x0000U, 0xAFFCU           // jmp    ($0000AFFC).l
                };
                for (size_t i = 0; i < sizeof(kNoWindB075Stub) / sizeof(kNoWindB075Stub[0]); ++i) {
                    patchWord16(0x1FFF10U + static_cast<uint32_t>(i * 2U), kNoWindB075Stub[i]);
                }
                patchWord16(0x00AFECU, 0x4EF9U);
                patchWord16(0x00AFEEU, 0x001FU);
                patchWord16(0x00AFF0U, 0xFF10U);
            }
            if (read16(0x00AEA8U) == 0x4EB9U && read16(0x00AEAAU) == 0x0001U && read16(0x00AEACU) == 0x673AU &&
                read16(0x00AE70U) == 0x532DU && read16(0x00AE72U) == 0x003CU && read16(0x00AE74U) == 0x6610U) {
                static constexpr uint16_t kNoCurrentPushStub[] = {
                    0x4A79U, 0x00A1U, 0x30E2U,          // tst.w  ($00A130E2).l
                    0x6702U,                            // beq.s  +2
                    0x4E75U,                            // rts (vuelve directo a 0x00AEAE -> natacion intacta)
                    0x4EF9U, 0x0001U, 0x673AU           // jmp    ($0001673A).l
                };
                for (size_t i = 0; i < sizeof(kNoCurrentPushStub) / sizeof(kNoCurrentPushStub[0]); ++i) {
                    patchWord16(0x1FFED0U + static_cast<uint32_t>(i * 2U), kNoCurrentPushStub[i]);
                }
                patchWord16(0x00AEA8U, 0x4EB9U);
                patchWord16(0x00AEAAU, 0x001FU);
                patchWord16(0x00AEACU, 0xFED0U);

                static constexpr uint16_t kNoCurrentPartStub[] = {
                    0x4A79U, 0x00A1U, 0x30E2U,          // tst.w  ($00A130E2).l
                    0x6702U,                            // beq.s  +2
                    0x4E75U,                            // rts
                    0x532DU, 0x003CU,                   // subq.b #1, $003C(a5)
                    0x6606U,                            // bne.s  +6 -> rts
                    0x4EF9U, 0x0000U, 0xAE76U,          // jmp    ($0000AE76).l
                    0x4E75U                             // rts
                };
                for (size_t i = 0; i < sizeof(kNoCurrentPartStub) / sizeof(kNoCurrentPartStub[0]); ++i) {
                    patchWord16(0x1FFEF0U + static_cast<uint32_t>(i * 2U), kNoCurrentPartStub[i]);
                }
                patchWord16(0x00AE70U, 0x4EF9U);
                patchWord16(0x00AE72U, 0x001FU);
                patchWord16(0x00AE74U, 0xFEF0U);
            }
        }
    }

    // Recalcular el checksum de cabecera (0x00018E) en memoria tras aplicar los parches de texto.
    if (data_.size() >= 0x202U) {
        uint16_t sum = 0U;
        for (size_t i = 0x200U; i + 1U < data_.size(); i += 2U) {
            sum = static_cast<uint16_t>(sum + readBe16(data_, i));
        }
        data_[0x18EU] = static_cast<uint8_t>((sum >> 8) & 0xFFU);
        data_[0x18FU] = static_cast<uint8_t>(sum & 0xFFU);
    }
}

const std::vector<RomImage::LightCrusaderRoomEntry>& RomImage::lightCrusaderRooms() const {
    return lightCrusaderRooms_;
}

const std::vector<RomImage::LightCrusaderMapMarker>& RomImage::lightCrusaderMapMarkers() const {
    return lightCrusaderMapMarkers_;
}

bool RomImage::findLightCrusaderRoom(int roomId, LightCrusaderRoomEntry& out) const {
    const uint16_t target = static_cast<uint16_t>(roomId & 0xFFFF);
    for (const auto& r : lightCrusaderRooms_) {
        if (r.roomId == target) {
            out = r;
            return true;
        }
    }
    return false;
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
