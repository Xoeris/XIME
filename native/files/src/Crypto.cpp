#include <XIME/Utilities/Files/Crypto.hpp>

#include <openssl/crypto.h>
#include <openssl/evp.h>
#include <openssl/rand.h>

#include <algorithm>
#include <array>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <vector>

namespace XIME::Utilities::Files {
namespace {

namespace fs = std::filesystem;

constexpr unsigned char kMagic[5] = {'X', 'E', 'N', 'C', '1'};
constexpr int kIterations = 210000;
constexpr size_t kSaltLen = 16;
constexpr size_t kPrefixLen = 4;
constexpr size_t kKeyLen = 32;
constexpr size_t kTagLen = 16;
constexpr size_t kChunkLen = 1u << 20;  // 1 MiB

struct KeyGuard {
    unsigned char key[kKeyLen]{};
    ~KeyGuard() { OPENSSL_cleanse(key, sizeof(key)); }
};

struct CipherGuard {
    EVP_CIPHER_CTX* ctx = nullptr;
    CipherGuard() : ctx(EVP_CIPHER_CTX_new()) {}
    ~CipherGuard() { if (ctx) EVP_CIPHER_CTX_free(ctx); }
};

bool deriveKey(std::string_view password, const unsigned char* salt, unsigned char* outKey) {
    return PKCS5_PBKDF2_HMAC(password.data(), static_cast<int>(password.size()),
                             salt, static_cast<int>(kSaltLen),
                             kIterations, EVP_sha256(), static_cast<int>(kKeyLen), outKey) == 1;
}

void buildNonce(const unsigned char* prefix, uint64_t chunkNum, unsigned char outNonce[12]) {
    std::memcpy(outNonce, prefix, kPrefixLen);
    for (int i = 0; i < 8; ++i) {
        outNonce[11 - i] = static_cast<unsigned char>((chunkNum >> (8 * i)) & 0xFFu);
    }
}

}  // namespace

bool encryptFile(std::string_view srcPath, std::string_view dstPath, std::string_view password) noexcept {
    try {
        if (srcPath.empty() || dstPath.empty() || password.empty()) return false;
        std::ifstream in(std::string(srcPath), std::ios::binary);
        if (!in.is_open()) return false;

        unsigned char salt[kSaltLen]{};
        unsigned char prefix[kPrefixLen]{};
        if (RAND_bytes(salt, static_cast<int>(kSaltLen)) != 1) return false;
        if (RAND_bytes(prefix, static_cast<int>(kPrefixLen)) != 1) return false;

        KeyGuard kg;
        if (!deriveKey(password, salt, kg.key)) return false;

        fs::path target(dstPath);
        bool ok = false;
        {
            std::ofstream out(target, std::ios::binary | std::ios::trunc);
            if (!out.is_open()) return false;
            out.write(reinterpret_cast<const char*>(kMagic), sizeof(kMagic));
            out.write(reinterpret_cast<const char*>(salt), kSaltLen);
            out.write(reinterpret_cast<const char*>(prefix), kPrefixLen);

            std::vector<unsigned char> cur(kChunkLen), next(kChunkLen), ct(kChunkLen + kTagLen);
            in.read(reinterpret_cast<char*>(cur.data()), static_cast<std::streamsize>(kChunkLen));
            size_t len = static_cast<size_t>(in.gcount());

            ok = true;
            for (uint64_t num = 0; ; ++num) {
                size_t following = 0;
                if (len == kChunkLen) {
                    in.read(reinterpret_cast<char*>(next.data()), static_cast<std::streamsize>(kChunkLen));
                    following = static_cast<size_t>(in.gcount());
                }
                bool last = (following == 0);
                unsigned char nonce[12]{};
                buildNonce(prefix, num, nonce);
                unsigned char aad = last ? 1 : 0;

                CipherGuard cg;
                int outLen = 0, finLen = 0;
                if (!cg.ctx
                    || EVP_EncryptInit_ex(cg.ctx, EVP_aes_256_gcm(), nullptr, kg.key, nonce) != 1
                    || EVP_EncryptUpdate(cg.ctx, nullptr, &outLen, &aad, 1) != 1
                    || (len > 0 && EVP_EncryptUpdate(cg.ctx, ct.data(), &outLen, cur.data(), static_cast<int>(len)) != 1)
                    || EVP_EncryptFinal_ex(cg.ctx, ct.data() + outLen, &finLen) != 1
                    || EVP_CIPHER_CTX_ctrl(cg.ctx, EVP_CTRL_GCM_GET_TAG, static_cast<int>(kTagLen), ct.data() + outLen + finLen) != 1) {
                    ok = false;
                    break;
                }
                out.write(reinterpret_cast<const char*>(ct.data()), static_cast<std::streamsize>(outLen + finLen + static_cast<int>(kTagLen)));
                if (!out.good()) { ok = false; break; }
                if (last) break;
                cur.swap(next);
                len = following;
            }
            if (in.bad()) ok = false;
        }
        if (!ok) {
            std::error_code ec;
            fs::remove(target, ec);
        }
        return ok;
    } catch (...) {
        return false;
    }
}

bool decryptFile(std::string_view srcPath, std::string_view dstPath, std::string_view password) noexcept {
    try {
        if (srcPath.empty() || dstPath.empty() || password.empty()) return false;
        fs::path src(srcPath);
        std::error_code ec;
        if (!fs::is_regular_file(src, ec)) return false;
        uint64_t totalSize = fs::file_size(src, ec);
        if (ec || totalSize < sizeof(kMagic) + kSaltLen + kPrefixLen + kTagLen) return false;

        std::ifstream in(src, std::ios::binary);
        if (!in.is_open()) return false;

        unsigned char magic[sizeof(kMagic)]{};
        unsigned char salt[kSaltLen]{};
        unsigned char prefix[kPrefixLen]{};
        in.read(reinterpret_cast<char*>(magic), sizeof(magic));
        in.read(reinterpret_cast<char*>(salt), kSaltLen);
        in.read(reinterpret_cast<char*>(prefix), kPrefixLen);
        if (!in.good() || std::memcmp(magic, kMagic, sizeof(kMagic)) != 0) return false;

        KeyGuard kg;
        if (!deriveKey(password, salt, kg.key)) return false;

        uint64_t left = totalSize - sizeof(kMagic) - kSaltLen - kPrefixLen;
        fs::path target(dstPath);
        bool ok = false;
        {
            std::ofstream out(target, std::ios::binary | std::ios::trunc);
            if (!out.is_open()) return false;

            std::vector<unsigned char> chunk(kChunkLen + kTagLen), pt(kChunkLen);
            ok = true;
            for (uint64_t num = 0; ; ++num) {
                size_t len = static_cast<size_t>(std::min<uint64_t>(chunk.size(), left));
                if (len < kTagLen) { ok = false; break; }
                in.read(reinterpret_cast<char*>(chunk.data()), static_cast<std::streamsize>(len));
                if (static_cast<size_t>(in.gcount()) != len) { ok = false; break; }
                left -= len;
                bool last = (left == 0);
                size_t ctLen = len - kTagLen;
                unsigned char nonce[12]{};
                buildNonce(prefix, num, nonce);
                unsigned char aad = last ? 1 : 0;

                CipherGuard cg;
                int outLen = 0, finLen = 0;
                if (!cg.ctx
                    || EVP_DecryptInit_ex(cg.ctx, EVP_aes_256_gcm(), nullptr, kg.key, nonce) != 1
                    || EVP_DecryptUpdate(cg.ctx, nullptr, &outLen, &aad, 1) != 1
                    || (ctLen > 0 && EVP_DecryptUpdate(cg.ctx, pt.data(), &outLen, chunk.data(), static_cast<int>(ctLen)) != 1)
                    || EVP_CIPHER_CTX_ctrl(cg.ctx, EVP_CTRL_GCM_SET_TAG, static_cast<int>(kTagLen), chunk.data() + ctLen) != 1
                    || EVP_DecryptFinal_ex(cg.ctx, pt.data() + outLen, &finLen) != 1) {
                    ok = false;
                    break;
                }
                if (outLen + finLen > 0) {
                    out.write(reinterpret_cast<const char*>(pt.data()), static_cast<std::streamsize>(outLen + finLen));
                    if (!out.good()) { ok = false; break; }
                }
                if (last) break;
            }
        }
        if (!ok) {
            fs::remove(target, ec);
        }
        return ok;
    } catch (...) {
        return false;
    }
}

}  // namespace XIME::Utilities::Files
