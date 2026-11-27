#include "soleil/vdp.h"

#include "soleil/memory_bus.h"
#include "soleil/rom.h"

#include <algorithm>
#include <cstdio>

namespace soleil {

namespace {

// Fuente minimalista 5x7 en pixeles (generada en codigo, sin assets con copyright)
// para mostrar el estado real de la ROM dentro del propio VDP de Mega Drive.
struct Glyph5x7 {
    char ch;
    uint8_t rows[7];
};

const uint8_t* lookupGlyph(char c) {
    if (c >= 'a' && c <= 'z') {
        c = static_cast<char>(c - 'a' + 'A');
    }
    static constexpr Glyph5x7 kFont[] = {
        {' ', {0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00}},
        {'+', {0x00, 0x04, 0x04, 0x1F, 0x04, 0x04, 0x00}},
        {'-', {0x00, 0x00, 0x00, 0x1F, 0x00, 0x00, 0x00}},
        {'.', {0x00, 0x00, 0x00, 0x00, 0x00, 0x06, 0x06}},
        {':', {0x00, 0x06, 0x06, 0x00, 0x06, 0x06, 0x00}},
        {'/', {0x01, 0x02, 0x04, 0x08, 0x10, 0x00, 0x00}},
        {'(', {0x02, 0x04, 0x08, 0x08, 0x08, 0x04, 0x02}},
        {')', {0x08, 0x04, 0x02, 0x02, 0x02, 0x04, 0x08}},
        {'0', {0x0E, 0x11, 0x13, 0x15, 0x19, 0x11, 0x0E}},
        {'1', {0x04, 0x0C, 0x04, 0x04, 0x04, 0x04, 0x0E}},
        {'2', {0x0E, 0x11, 0x01, 0x06, 0x08, 0x10, 0x1F}},
        {'3', {0x1E, 0x01, 0x01, 0x0E, 0x01, 0x01, 0x1E}},
        {'4', {0x02, 0x06, 0x0A, 0x12, 0x1F, 0x02, 0x02}},
        {'5', {0x1F, 0x10, 0x1E, 0x01, 0x01, 0x11, 0x0E}},
        {'6', {0x06, 0x08, 0x10, 0x1E, 0x11, 0x11, 0x0E}},
        {'7', {0x1F, 0x01, 0x02, 0x04, 0x08, 0x08, 0x08}},
        {'8', {0x0E, 0x11, 0x11, 0x0E, 0x11, 0x11, 0x0E}},
        {'9', {0x0E, 0x11, 0x11, 0x0F, 0x01, 0x02, 0x0C}},
        {'A', {0x0E, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11}},
        {'B', {0x1E, 0x11, 0x11, 0x1E, 0x11, 0x11, 0x1E}},
        {'C', {0x0E, 0x11, 0x10, 0x10, 0x10, 0x11, 0x0E}},
        {'D', {0x1C, 0x12, 0x11, 0x11, 0x11, 0x12, 0x1C}},
        {'E', {0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x1F}},
        {'F', {0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x10}},
        {'G', {0x0E, 0x11, 0x10, 0x17, 0x11, 0x11, 0x0E}},
        {'H', {0x11, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11}},
        {'I', {0x0E, 0x04, 0x04, 0x04, 0x04, 0x04, 0x0E}},
        {'J', {0x07, 0x02, 0x02, 0x02, 0x12, 0x12, 0x0C}},
        {'K', {0x11, 0x12, 0x14, 0x18, 0x14, 0x12, 0x11}},
        {'L', {0x10, 0x10, 0x10, 0x10, 0x10, 0x10, 0x1F}},
        {'M', {0x11, 0x1B, 0x15, 0x15, 0x11, 0x11, 0x11}},
        {'N', {0x11, 0x19, 0x15, 0x13, 0x11, 0x11, 0x11}},
        {'O', {0x0E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E}},
        {'P', {0x1E, 0x11, 0x11, 0x1E, 0x10, 0x10, 0x10}},
        {'Q', {0x0E, 0x11, 0x11, 0x11, 0x15, 0x12, 0x0D}},
        {'R', {0x1E, 0x11, 0x11, 0x1E, 0x14, 0x12, 0x11}},
        {'S', {0x0F, 0x10, 0x10, 0x0E, 0x01, 0x01, 0x1E}},
        {'T', {0x1F, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04}},
        {'U', {0x11, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E}},
        {'V', {0x11, 0x11, 0x11, 0x11, 0x11, 0x0A, 0x04}},
        {'W', {0x11, 0x11, 0x11, 0x15, 0x15, 0x1B, 0x11}},
        {'X', {0x11, 0x11, 0x0A, 0x04, 0x0A, 0x11, 0x11}},
        {'Y', {0x11, 0x11, 0x0A, 0x04, 0x04, 0x04, 0x04}},
        {'Z', {0x1F, 0x01, 0x02, 0x04, 0x08, 0x10, 0x1F}},
    };
    for (const auto& entry : kFont) {
        if (entry.ch == c) {
            return entry.rows;
        }
    }
    return kFont[0].rows;
}

uint16_t encodeMdColor(uint8_t r3, uint8_t g3, uint8_t b3) {
    return static_cast<uint16_t>(((b3 & 0x07U) << 9) | ((g3 & 0x07U) << 5) | ((r3 & 0x07U) << 1));
}

} // namespace

Vdp::Vdp() {
    reset();
}

void Vdp::reset() {
    vram_.fill(0);
    cram_.fill(0);
    vsram_.fill(0);
    regs_.fill(0);

    // Configuracion base estandar H40 (320x224) con planos 64x64 tiles (512x512 px)
    // para soportar ampliacion horizontal (16:9) y vertical (8:7, 1:1) sin repeticiones.
    regs_[1] = 0x44;   // Display ON, modo Mega Drive
    regs_[2] = 0x30;   // Plane A en 0xC000 (8 KB: 0xC000-0xDFFF)
    regs_[4] = 0x05;   // Plane B en 0xA000 (8 KB: 0xA000-0xBFFF)
    regs_[5] = 0x7C;   // Sprite Table en 0xF800
    regs_[12] = 0x81;  // Modo H40 (320px ancho)
    regs_[13] = 0x3F;  // HScroll Table en 0xFC00
    regs_[15] = 0x02;  // Auto-incremento estandar = 2 bytes
    regs_[16] = 0x11;  // Planos 64x64 tiles

    palMode_ = true;
    vblankActive_ = false;
    currentScanline_ = 0;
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

void Vdp::setScanline(int line) {
    currentScanline_ = line;
}

void Vdp::setRegister(uint8_t index, uint8_t value) {
    if (index < regs_.size()) {
        regs_[index] = value;
    }
}

uint8_t Vdp::getRegister(uint8_t index) const {
    return index < regs_.size() ? regs_[index] : 0;
}

void Vdp::writeCramColor(uint8_t index, uint16_t mdColor9Bit) {
    cram_[index & 0x3FU] = mdColor9Bit & 0x0EEEU;
}

void Vdp::writeVramByte(uint16_t addr, uint8_t value) {
    vram_[addr] = value;
}

void Vdp::writeVramWord(uint16_t addr, uint16_t value) {
    const uint16_t aligned = static_cast<uint16_t>(addr & 0xFFFEU);
    vram_[aligned] = static_cast<uint8_t>(value >> 8);
    vram_[static_cast<uint16_t>(aligned + 1U)] = static_cast<uint8_t>(value & 0xFFU);
}

void Vdp::advanceAddress() {
    addressReg_ = static_cast<uint16_t>(addressReg_ + regs_[15]);
}

uint16_t Vdp::readData16() {
    controlLatch_ = false;
    uint16_t result = 0;

    switch (commandCode_ & 0x0FU) {
        case 0x00: { // VRAM read
            const uint16_t addr = static_cast<uint16_t>(addressReg_ & 0xFFFEU);
            result = static_cast<uint16_t>((static_cast<uint16_t>(vram_[addr]) << 8) |
                                           vram_[static_cast<uint16_t>(addr + 1U)]);
            break;
        }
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
    uint16_t status = 0x3400U; // Bits fijos + FIFO vacia (bit 9)
    if (palMode_) {
        status |= 0x0001U;
    }
    if (vblankActive_) {
        status |= 0x0008U;
    }
    return status;
}

uint16_t Vdp::readHvCounter16() const {
    const uint8_t v = static_cast<uint8_t>(currentScanline_ & 0xFF);
    return static_cast<uint16_t>(v) << 8;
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
        vram_[addressReg_] = static_cast<uint8_t>(value & 0xFFU);
        for (uint32_t i = 0; i < length; ++i) {
            vram_[static_cast<uint16_t>(addressReg_ ^ 1U)] = fillByte;
            advanceAddress();
        }
        regs_[19] = 0;
        regs_[20] = 0;
        return;
    }

    switch (commandCode_ & 0x0FU) {
        case 0x01: // VRAM write
            writeVramWord(addressReg_, value);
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
            setRegister(regIdx, regVal);
            commandCode_ = 0;
            return;
        }
        firstControlWord_ = value;
        controlLatch_ = true;
        return;
    }

    controlLatch_ = false;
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
            vram_[addressReg_] = vram_[srcAddr++];
            advanceAddress();
        }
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
                    writeVramWord(addressReg_, word);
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
    }

    regs_[19] = 0;
    regs_[20] = 0;
}

void Vdp::decodeMdColor(uint16_t mdColor, uint8_t& r, uint8_t& g, uint8_t& b) {
    // Escala fiel de 3 bits (0..7) a 8 bits (0..255)
    static constexpr uint8_t kLut[8] = {0, 36, 73, 109, 146, 182, 219, 255};
    const uint8_t r3 = static_cast<uint8_t>((mdColor >> 1) & 0x07U);
    const uint8_t g3 = static_cast<uint8_t>((mdColor >> 5) & 0x07U);
    const uint8_t b3 = static_cast<uint8_t>((mdColor >> 9) & 0x07U);
    r = kLut[r3];
    g = kLut[g3];
    b = kLut[b3];
}

void Vdp::loadRomStatusScene(const RomImage& rom) {
    reset();
    if (!rom.isLoaded()) {
        return;
    }

    const RomHeader& h = rom.header();
    setPalMode(h.isPal);

    // Paleta 0: Fondo azul Mega Drive + texto blanco + detalles dorados
    writeCramColor(0, encodeMdColor(0, 0, 2));
    writeCramColor(1, encodeMdColor(1, 1, 3));
    writeCramColor(2, encodeMdColor(1, 2, 4));
    writeCramColor(3, encodeMdColor(7, 7, 7)); // Blanco texto
    writeCramColor(4, encodeMdColor(7, 6, 1)); // Dorado Soleil

    // Paleta 1: Verde confirmacion OK
    writeCramColor(16 + 3, encodeMdColor(2, 7, 3));
    // Paleta 2: Celeste tecnico
    writeCramColor(32 + 3, encodeMdColor(3, 6, 7));
    // Paleta 3: Dorado destacado
    writeCramColor(48 + 3, encodeMdColor(7, 6, 1));

    // Tile 1: patron de fondo suave para Plane B (rejilla sutil 8x8)
    for (int y = 0; y < 8; ++y) {
        for (int x = 0; x < 8; x += 2) {
            const uint8_t p0 = (y == 0 || x == 0) ? 2 : 1;
            const uint8_t p1 = (y == 0) ? 2 : 1;
            const uint16_t addr = static_cast<uint16_t>(1 * 32 + y * 4 + (x / 2));
            writeVramByte(addr, static_cast<uint8_t>((p0 << 4) | p1));
        }
    }

    // Tile 2: borde dorado de marco
    for (int y = 0; y < 8; ++y) {
        for (int x = 0; x < 8; x += 2) {
            const uint8_t p0 = (y == 3 || y == 4) ? 4 : 0;
            const uint8_t p1 = p0;
            const uint16_t addr = static_cast<uint16_t>(2 * 32 + y * 4 + (x / 2));
            writeVramByte(addr, static_cast<uint8_t>((p0 << 4) | p1));
        }
    }

    // Tiles 32..127: caracteres ASCII en formato real 4bpp de Mega Drive
    for (int code = 32; code < 127; ++code) {
        const uint8_t* rows = lookupGlyph(static_cast<char>(code));
        for (int y = 0; y < 8; ++y) {
            const uint8_t bits = (y < 7) ? rows[y] : 0;
            for (int x = 0; x < 8; x += 2) {
                const bool on0 = (x >= 1 && x <= 5) && ((bits & (1U << (5 - x))) != 0U);
                const bool on1 = ((x + 1) >= 1 && (x + 1) <= 5) && ((bits & (1U << (5 - (x + 1)))) != 0U);
                const uint8_t p0 = on0 ? 3 : 0;
                const uint8_t p1 = on1 ? 3 : 0;
                const uint16_t addr = static_cast<uint16_t>(code * 32 + y * 4 + (x / 2));
                writeVramByte(addr, static_cast<uint8_t>((p0 << 4) | p1));
            }
        }
    }

    // Llenar Plane B (0xA000, 64x64 tiles) con el tile de fondo 1
    for (int ty = 0; ty < 64; ++ty) {
        for (int tx = 0; tx < 64; ++tx) {
            const uint16_t cell = static_cast<uint16_t>(0xA000U + (ty * 64 + tx) * 2);
            writeVramWord(cell, 0x0001U);
        }
    }

    // Dibujar lineas separadoras en Plane A (0xC000)
    for (int tx = 2; tx < 38; ++tx) {
        writeVramWord(static_cast<uint16_t>(0xC000U + (4 * 64 + tx) * 2), 0x0002U);
        writeVramWord(static_cast<uint16_t>(0xC000U + (22 * 64 + tx) * 2), 0x0002U);
    }

    char checksumHex[16];
    std::snprintf(checksumHex, sizeof(checksumHex), "0X%04X", h.headerChecksum);
    char pcHex[16];
    std::snprintf(pcHex, sizeof(pcHex), "0X%06X", h.initialPc);
    char vintHex[16];
    std::snprintf(vintHex, sizeof(vintHex), "0X%06X", h.vIntVector);

    drawAsciiTextToPlaneA(3, 2, "SOLEIL RECOMP - FASE 1 (VDP 4:3)", 3);
    drawAsciiTextToPlaneA(3, 6, "ROM CARGADA Y VERIFICADA EN C++:", 2);
    drawAsciiTextToPlaneA(3, 8, "TITULO : " + (!h.overseasTitle.empty() ? h.overseasTitle : h.domesticTitle), 0);
    drawAsciiTextToPlaneA(3, 10, "SERIAL : " + h.serial, 0);
    drawAsciiTextToPlaneA(3, 12, std::string("REGION : ") + (h.isPal ? "EUROPA PAL (50HZ)" : "NTSC (60HZ)"), 0);
    drawAsciiTextToPlaneA(3, 14, "TAMANO : " + std::to_string(h.sizeBytes / 1024U) + " KB", 0);
    drawAsciiTextToPlaneA(3, 16, std::string("CHECKSUM: ") + checksumHex + (h.checksumValid ? " (OK)" : " (AVISO)"), h.checksumValid ? 1 : 3);
    drawAsciiTextToPlaneA(3, 18, std::string("SRAM   : ") + (h.hasSram ? "8 KB DETECTADA (LISTA)" : "NO"), 1);
    drawAsciiTextToPlaneA(3, 20, std::string("ENTRY  : ") + pcHex + "  V-INT: " + vintHex, 2);
    drawAsciiTextToPlaneA(3, 24, "BUS 68K Y VDP LISTOS PARA FASE 2", 1);
}

void Vdp::tickDemoScroll(uint64_t frameCounter) {
    // Escribe desplazamiento suave en la tabla HScroll real del VDP (0xFC00):
    // Word 0 = Plane A HScroll (fijo a 0), Word 1 = Plane B HScroll (scroll lento)
    const uint16_t scrollB = static_cast<uint16_t>((frameCounter / 2ULL) & 0x03FFU);
    writeVramWord(0xFC00U, 0x0000U);
    writeVramWord(0xFC02U, scrollB);
}

void Vdp::drawAsciiTextToPlaneA(int tileX, int tileY, const std::string& text, uint8_t paletteIndex) {
    const uint16_t palBits = static_cast<uint16_t>((paletteIndex & 0x03U) << 13);
    for (size_t i = 0; i < text.size(); ++i) {
        const int x = tileX + static_cast<int>(i);
        if (x < 0 || x >= 40 || tileY < 0 || tileY >= 28) {
            break;
        }
        unsigned char ch = static_cast<unsigned char>(text[i]);
        if (ch < 32 || ch >= 127) {
            ch = ' ';
        }
        const uint16_t cellAddr = static_cast<uint16_t>(0xC000U + (tileY * 64 + x) * 2);
        writeVramWord(cellAddr, static_cast<uint16_t>(palBits | ch));
    }
}

void Vdp::drawPlaneLayer(uint8_t* rgbaOut, int outW, int outH, uint16_t nametableBase,
                         int scrollX, int scrollY, bool priorityPass, bool opaqueZero) const {
    const int planeWidthTiles = ((regs_[16] & 0x03U) == 0x03U) ? 128 : (((regs_[16] & 0x03U) == 0x01U) ? 64 : 32);
    const int planeHeightTiles = (((regs_[16] >> 4) & 0x03U) == 0x03U) ? 128 : ((((regs_[16] >> 4) & 0x03U) == 0x01U) ? 64 : 32);
    const int planeWidthPx = planeWidthTiles * 8;
    const int planeHeightPx = planeHeightTiles * 8;

    // Centrar el area clasica 320x224 dentro de outW x outH sin recortar ni deformar
    const int offsetX = (outW - 320) / 2;
    const int offsetY = (outH - 224) / 2;

    for (int y = 0; y < outH; ++y) {
        const int mdY = y - offsetY;
        const int worldY = (mdY + scrollY) & (planeHeightPx - 1);
        const int tileY = worldY >> 3;
        const int fineY = worldY & 7;

        for (int x = 0; x < outW; ++x) {
            const int mdX = x - offsetX;
            const int worldX = (mdX - scrollX) & (planeWidthPx - 1);
            const int tileX = worldX >> 3;
            const int fineX = worldX & 7;

            const uint16_t entryAddr = static_cast<uint16_t>((nametableBase + (tileY * planeWidthTiles + tileX) * 2) & 0xFFFFU);
            const uint16_t entry = static_cast<uint16_t>((static_cast<uint16_t>(vram_[entryAddr]) << 8) |
                                                         vram_[static_cast<uint16_t>(entryAddr + 1U)]);

            const bool highPriority = (entry & 0x8000U) != 0U;
            if (highPriority != priorityPass) {
                continue;
            }

            const uint8_t palette = static_cast<uint8_t>((entry >> 13) & 0x03U);
            const bool vFlip = (entry & 0x1000U) != 0U;
            const bool hFlip = (entry & 0x0800U) != 0U;
            const uint16_t tileIndex = entry & 0x07FFU;

            const int py = vFlip ? (7 - fineY) : fineY;
            const int px = hFlip ? (7 - fineX) : fineX;

            const uint16_t tileByteAddr = static_cast<uint16_t>((tileIndex * 32U + py * 4U + (px >> 1)) & 0xFFFFU);
            const uint8_t packed = vram_[tileByteAddr];
            const uint8_t colorIdx = (px & 1) == 0 ? static_cast<uint8_t>(packed >> 4)
                                                   : static_cast<uint8_t>(packed & 0x0FU);

            if (colorIdx == 0 && !opaqueZero) {
                continue;
            }

            const uint16_t mdColor = cram_[((palette << 4) | colorIdx) & 0x3FU];
            uint8_t r = 0, g = 0, b = 0;
            decodeMdColor(mdColor, r, g, b);

            const size_t dst = (static_cast<size_t>(y) * static_cast<size_t>(outW) + static_cast<size_t>(x)) * 4U;
            rgbaOut[dst + 0] = r;
            rgbaOut[dst + 1] = g;
            rgbaOut[dst + 2] = b;
            rgbaOut[dst + 3] = 255;
        }
    }
}

void Vdp::drawSprites(uint8_t* rgbaOut, int outW, int outH, bool priorityPass) const {
    const uint16_t satBase = static_cast<uint16_t>((regs_[5] & 0x7EU) << 9);
    const int offsetX = (outW - 320) / 2;
    const int offsetY = (outH - 224) / 2;

    uint8_t spriteIndex = 0;
    for (int count = 0; count < 80; ++count) {
        const uint16_t base = static_cast<uint16_t>((satBase + spriteIndex * 8U) & 0xFFFFU);
        const uint16_t word0 = static_cast<uint16_t>((static_cast<uint16_t>(vram_[base + 0]) << 8) | vram_[base + 1]);
        const uint16_t word1 = static_cast<uint16_t>((static_cast<uint16_t>(vram_[base + 2]) << 8) | vram_[base + 3]);
        const uint16_t word2 = static_cast<uint16_t>((static_cast<uint16_t>(vram_[base + 4]) << 8) | vram_[base + 5]);
        const uint16_t word3 = static_cast<uint16_t>((static_cast<uint16_t>(vram_[base + 6]) << 8) | vram_[base + 7]);

        const int sprY = static_cast<int>(word0 & 0x03FFU) - 128 + offsetY;
        const int sizeH = static_cast<int>((word1 >> 10) & 0x03U) + 1;
        const int sizeV = static_cast<int>((word1 >> 8) & 0x03U) + 1;
        const uint8_t nextLink = static_cast<uint8_t>(word1 & 0x7FU);
        const bool highPriority = (word2 & 0x8000U) != 0U;
        const uint8_t palette = static_cast<uint8_t>((word2 >> 13) & 0x03U);
        const bool vFlip = (word2 & 0x1000U) != 0U;
        const bool hFlip = (word2 & 0x0800U) != 0U;
        const uint16_t baseTile = word2 & 0x07FFU;
        const int sprX = static_cast<int>(word3 & 0x03FFU) - 128 + offsetX;

        if (highPriority == priorityPass) {
            const int widthPx = sizeH * 8;
            const int heightPx = sizeV * 8;
            for (int sy = 0; sy < heightPx; ++sy) {
                const int dstY = sprY + sy;
                if (dstY < 0 || dstY >= outH) continue;
                const int sampleY = vFlip ? (heightPx - 1 - sy) : sy;
                const int tileRow = sampleY >> 3;
                const int fineY = sampleY & 7;

                for (int sx = 0; sx < widthPx; ++sx) {
                    const int dstX = sprX + sx;
                    if (dstX < 0 || dstX >= outW) continue;
                    const int sampleX = hFlip ? (widthPx - 1 - sx) : sx;
                    const int tileCol = sampleX >> 3;
                    const int fineX = sampleX & 7;

                    const uint16_t tileIdx = static_cast<uint16_t>(baseTile + tileCol * sizeV + tileRow);
                    const uint16_t byteAddr = static_cast<uint16_t>((tileIdx * 32U + fineY * 4U + (fineX >> 1)) & 0xFFFFU);
                    const uint8_t packed = vram_[byteAddr];
                    const uint8_t colorIdx = (fineX & 1) == 0 ? static_cast<uint8_t>(packed >> 4)
                                                              : static_cast<uint8_t>(packed & 0x0FU);
                    if (colorIdx == 0) continue;

                    uint8_t r = 0, g = 0, b = 0;
                    decodeMdColor(cram_[((palette << 4) | colorIdx) & 0x3FU], r, g, b);
                    const size_t dst = (static_cast<size_t>(dstY) * static_cast<size_t>(outW) + static_cast<size_t>(dstX)) * 4U;
                    rgbaOut[dst + 0] = r;
                    rgbaOut[dst + 1] = g;
                    rgbaOut[dst + 2] = b;
                    rgbaOut[dst + 3] = 255;
                }
            }
        }

        if (nextLink == 0) {
            break;
        }
        spriteIndex = nextLink;
    }
}

void Vdp::renderFrame(uint8_t* rgbaOut, int width, int height) const {
    if (rgbaOut == nullptr || width <= 0 || height <= 0) {
        return;
    }

    // Color de fondo (Registro 7: bits 5..4 paleta, bits 3..0 indice)
    const uint8_t bgIdx = regs_[7] & 0x3FU;
    uint8_t bgR = 0, bgG = 0, bgB = 0;
    decodeMdColor(cram_[bgIdx], bgR, bgG, bgB);

    const size_t totalPixels = static_cast<size_t>(width) * static_cast<size_t>(height);
    for (size_t i = 0; i < totalPixels; ++i) {
        rgbaOut[i * 4 + 0] = bgR;
        rgbaOut[i * 4 + 1] = bgG;
        rgbaOut[i * 4 + 2] = bgB;
        rgbaOut[i * 4 + 3] = 255;
    }

    // Display desactivado (bit 6 del Registro 1)
    if ((regs_[1] & 0x40U) == 0U) {
        return;
    }

    const uint16_t planeABase = static_cast<uint16_t>((regs_[2] & 0x38U) << 10);
    const uint16_t planeBBase = static_cast<uint16_t>((regs_[4] & 0x07U) << 13);
    const uint16_t hScrollBase = static_cast<uint16_t>((regs_[13] & 0x3FU) << 10);

    const int hScrollA = static_cast<int>(
        (static_cast<uint16_t>(vram_[hScrollBase]) << 8) | vram_[static_cast<uint16_t>(hScrollBase + 1U)]);
    const int hScrollB = static_cast<int>(
        (static_cast<uint16_t>(vram_[static_cast<uint16_t>(hScrollBase + 2U)]) << 8) |
        vram_[static_cast<uint16_t>(hScrollBase + 3U)]);
    const int vScrollA = static_cast<int>(vsram_[0] & 0x03FFU);
    const int vScrollB = static_cast<int>(vsram_[1] & 0x03FFU);

    // Orden oficial de prioridad del VDP:
    // Baja prioridad: Plane B -> Plane A -> Sprites
    // Alta prioridad: Plane B -> Plane A -> Sprites
    drawPlaneLayer(rgbaOut, width, height, planeBBase, hScrollB, vScrollB, false, false);
    drawPlaneLayer(rgbaOut, width, height, planeABase, hScrollA, vScrollA, false, false);
    drawSprites(rgbaOut, width, height, false);

    drawPlaneLayer(rgbaOut, width, height, planeBBase, hScrollB, vScrollB, true, false);
    drawPlaneLayer(rgbaOut, width, height, planeABase, hScrollA, vScrollA, true, false);
    drawSprites(rgbaOut, width, height, true);
}

} // namespace soleil
