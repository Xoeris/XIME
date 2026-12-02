#include <XIME/Utilities/Files/Checksum.hpp>

#include <openssl/evp.h>
#include <zlib.h>

#include <array>
#include <cstdio>
#include <fstream>
#include <string>

namespace XIME::Utilities::Files {
namespace {

std::string toLowerHex(const unsigned char* data, unsigned int len) {
    static constexpr char kHex[] = "0123456789abcdef";
    std::string out;
    out.resize(len * 2);
    for (unsigned int i = 0; i < len; ++i) {
        out[i * 2] = kHex[(data[i] >> 4) & 0x0F];
        out[i * 2 + 1] = kHex[data[i] & 0x0F];
    }
    return out;
}

struct EvpGuard {
    EVP_MD_CTX* ctx = nullptr;
    EvpGuard() : ctx(EVP_MD_CTX_new()) {}
    ~EvpGuard() { if (ctx) EVP_MD_CTX_free(ctx); }
};

}  // namespace

bool computeChecksums(std::string_view path, FileChecksums& out) noexcept {
    try {
        if (path.empty()) return false;
        std::string p(path);
        std::ifstream in(p, std::ios::binary);
        if (!in.is_open()) return false;

        EvpGuard md5, sha1, sha256;
        if (!md5.ctx || !sha1.ctx || !sha256.ctx) return false;
        if (EVP_DigestInit_ex(md5.ctx, EVP_md5(), nullptr) != 1) return false;
        if (EVP_DigestInit_ex(sha1.ctx, EVP_sha1(), nullptr) != 1) return false;
        if (EVP_DigestInit_ex(sha256.ctx, EVP_sha256(), nullptr) != 1) return false;

        uLong crc = ::crc32(0L, Z_NULL, 0);
        std::array<char, 65536> buf{};

        while (in.good()) {
            in.read(buf.data(), static_cast<std::streamsize>(buf.size()));
            std::streamsize n = in.gcount();
            if (n > 0) {
                auto u = static_cast<size_t>(n);
                crc = ::crc32(crc, reinterpret_cast<const Bytef*>(buf.data()), static_cast<uInt>(u));
                if (EVP_DigestUpdate(md5.ctx, buf.data(), u) != 1) return false;
                if (EVP_DigestUpdate(sha1.ctx, buf.data(), u) != 1) return false;
                if (EVP_DigestUpdate(sha256.ctx, buf.data(), u) != 1) return false;
            }
        }
        if (in.bad()) return false;

        unsigned char dMd5[EVP_MAX_MD_SIZE]{};
        unsigned char dSha1[EVP_MAX_MD_SIZE]{};
        unsigned char dSha256[EVP_MAX_MD_SIZE]{};
        unsigned int lMd5 = 0, lSha1 = 0, lSha256 = 0;
        if (EVP_DigestFinal_ex(md5.ctx, dMd5, &lMd5) != 1) return false;
        if (EVP_DigestFinal_ex(sha1.ctx, dSha1, &lSha1) != 1) return false;
        if (EVP_DigestFinal_ex(sha256.ctx, dSha256, &lSha256) != 1) return false;

        out.md5 = toLowerHex(dMd5, lMd5);
        out.sha1 = toLowerHex(dSha1, lSha1);
        out.sha256 = toLowerHex(dSha256, lSha256);

        char crcHex[9]{};
        std::snprintf(crcHex, sizeof(crcHex), "%08lx", static_cast<unsigned long>(crc & 0xFFFFFFFFUL));
        out.crc32 = crcHex;
        return true;
    } catch (...) {
        return false;
    }
}

}  // namespace XIME::Utilities::Files
