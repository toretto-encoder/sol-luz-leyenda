#pragma once

#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace soleil {

class StateWriter {
public:
    explicit StateWriter(std::vector<uint8_t>& out) : out_(out) {}

    void writeBytes(const void* data, size_t size) {
        if (size == 0U || data == nullptr) {
            return;
        }
        const auto* ptr = static_cast<const uint8_t*>(data);
        out_.insert(out_.end(), ptr, ptr + size);
    }

    void writeBool(bool v) {
        writeU8(v ? 1U : 0U);
    }

    void writeU8(uint8_t v) {
        out_.push_back(v);
    }

    void writeU16(uint16_t v) {
        out_.push_back(static_cast<uint8_t>(v & 0xFFU));
        out_.push_back(static_cast<uint8_t>((v >> 8U) & 0xFFU));
    }

    void writeU32(uint32_t v) {
        out_.push_back(static_cast<uint8_t>(v & 0xFFU));
        out_.push_back(static_cast<uint8_t>((v >> 8U) & 0xFFU));
        out_.push_back(static_cast<uint8_t>((v >> 16U) & 0xFFU));
        out_.push_back(static_cast<uint8_t>((v >> 24U) & 0xFFU));
    }

    void writeI32(int32_t v) {
        writeU32(static_cast<uint32_t>(v));
    }

    void writeU64(uint64_t v) {
        for (unsigned i = 0; i < 8U; ++i) {
            out_.push_back(static_cast<uint8_t>((v >> (i * 8U)) & 0xFFU));
        }
    }

    void writeDouble(double v) {
        uint64_t bits = 0U;
        std::memcpy(&bits, &v, sizeof(bits));
        writeU64(bits);
    }

    void writeBlob(const std::vector<uint8_t>& blob) {
        writeU32(static_cast<uint32_t>(blob.size()));
        if (!blob.empty()) {
            writeBytes(blob.data(), blob.size());
        }
    }

private:
    std::vector<uint8_t>& out_;
};

class StateReader {
public:
    StateReader(const uint8_t* data, size_t size) : data_(data), size_(size) {}

    bool ok() const { return ok_; }
    size_t remaining() const { return pos_ <= size_ ? (size_ - pos_) : 0U; }

    bool readBytes(void* out, size_t size) {
        if (!ok_ || size > remaining()) {
            ok_ = false;
            return false;
        }
        if (size > 0U && out != nullptr) {
            std::memcpy(out, data_ + pos_, size);
        }
        pos_ += size;
        return true;
    }

    bool readBool(bool& out) {
        uint8_t v = 0U;
        if (!readU8(v)) {
            return false;
        }
        out = (v != 0U);
        return true;
    }

    bool readU8(uint8_t& out) {
        if (!ok_ || remaining() < 1U) {
            ok_ = false;
            return false;
        }
        out = data_[pos_++];
        return true;
    }

    bool readU16(uint16_t& out) {
        uint8_t b[2]{};
        if (!readBytes(b, 2U)) {
            return false;
        }
        out = static_cast<uint16_t>(b[0]) | (static_cast<uint16_t>(b[1]) << 8U);
        return true;
    }

    bool readU32(uint32_t& out) {
        uint8_t b[4]{};
        if (!readBytes(b, 4U)) {
            return false;
        }
        out = static_cast<uint32_t>(b[0]) |
              (static_cast<uint32_t>(b[1]) << 8U) |
              (static_cast<uint32_t>(b[2]) << 16U) |
              (static_cast<uint32_t>(b[3]) << 24U);
        return true;
    }

    bool readI32(int32_t& out) {
        uint32_t u = 0U;
        if (!readU32(u)) {
            return false;
        }
        out = static_cast<int32_t>(u);
        return true;
    }

    bool readU64(uint64_t& out) {
        uint8_t b[8]{};
        if (!readBytes(b, 8U)) {
            return false;
        }
        out = 0U;
        for (unsigned i = 0; i < 8U; ++i) {
            out |= (static_cast<uint64_t>(b[i]) << (i * 8U));
        }
        return true;
    }

    bool readDouble(double& out) {
        uint64_t bits = 0U;
        if (!readU64(bits)) {
            return false;
        }
        std::memcpy(&out, &bits, sizeof(out));
        return true;
    }

    bool readBlob(std::vector<uint8_t>& out, size_t maxAllowedSize = 2U * 1024U * 1024U) {
        uint32_t len = 0U;
        if (!readU32(len) || len > maxAllowedSize || len > remaining()) {
            ok_ = false;
            return false;
        }
        out.resize(len);
        if (len > 0U && !readBytes(out.data(), len)) {
            return false;
        }
        return true;
    }

private:
    const uint8_t* data_{nullptr};
    size_t size_{0U};
    size_t pos_{0U};
    bool ok_{true};
};

} // namespace soleil
