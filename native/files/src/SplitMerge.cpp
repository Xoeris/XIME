#include <XIME/Utilities/Files/SplitMerge.hpp>

#include <algorithm>
#include <array>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <string>

namespace XIME::Utilities::Files {
namespace {

namespace fs = std::filesystem;

std::string partName(const std::string& base, int num) {
    char suffix[8]{};
    std::snprintf(suffix, sizeof(suffix), ".%03d", num);
    return base + suffix;
}

bool parsePartSuffix(const std::string& name, std::string& baseOut, int& numOut) {
    if (name.size() < 5) return false;
    size_t dot = name.rfind('.');
    if (dot == std::string::npos || dot == 0 || name.size() - dot != 4) return false;
    for (size_t i = dot + 1; i < name.size(); ++i) {
        if (name[i] < '0' || name[i] > '9') return false;
    }
    int n = std::stoi(name.substr(dot + 1));
    if (n <= 0) return false;
    baseOut = name.substr(0, dot);
    numOut = n;
    return true;
}

}  // namespace

bool splitFile(std::string_view srcPath, uint64_t partBytes, std::string_view outDir, int32_t& outParts) noexcept {
    try {
        outParts = 0;
        if (srcPath.empty() || outDir.empty() || partBytes == 0) return false;

        fs::path src(srcPath);
        fs::path dir(outDir);
        std::error_code ec;
        if (!fs::is_regular_file(src, ec)) return false;
        uint64_t fileSize = fs::file_size(src, ec);
        if (ec) return false;

        uint64_t parts = std::max<uint64_t>(1, (fileSize + partBytes - 1) / partBytes);
        if (parts > 999) return false;

        fs::create_directories(dir, ec);
        if (ec) return false;

        std::string name = src.filename().string();
        for (int i = 1; i <= static_cast<int>(parts); ++i) {
            if (fs::exists(dir / partName(name, i), ec)) return false;
        }

        std::ifstream in(src, std::ios::binary);
        if (!in.is_open()) return false;

        std::array<char, 65536> buf{};
        int made = 0;
        bool ok = true;
        for (int i = 1; i <= static_cast<int>(parts); ++i) {
            made = i;
            std::ofstream out(dir / partName(name, i), std::ios::binary | std::ios::trunc);
            if (!out.is_open()) { ok = false; break; }
            uint64_t left = partBytes;
            while (left > 0 && in.good()) {
                auto want = static_cast<std::streamsize>(std::min<uint64_t>(buf.size(), left));
                in.read(buf.data(), want);
                std::streamsize got = in.gcount();
                if (got <= 0) break;
                out.write(buf.data(), got);
                if (!out.good()) { ok = false; break; }
                left -= static_cast<uint64_t>(got);
            }
            if (!ok) break;
        }
        if (in.bad()) ok = false;

        if (!ok) {
            for (int i = 1; i <= made; ++i) fs::remove(dir / partName(name, i), ec);
            return false;
        }

        outParts = static_cast<int32_t>(parts);
        return true;
    } catch (...) {
        return false;
    }
}

bool mergeFiles(std::string_view firstPartPath, std::string_view outPath) noexcept {
    try {
        if (firstPartPath.empty() || outPath.empty()) return false;
        fs::path first(firstPartPath);
        fs::path target(outPath);
        std::error_code ec;
        if (!fs::is_regular_file(first, ec)) return false;

        std::string base;
        int firstNum = 0;
        if (!parsePartSuffix(first.filename().string(), base, firstNum) || firstNum != 1) return false;

        fs::path dir = first.parent_path();
        if (dir.empty()) dir = ".";

        bool ok = true;
        int number = 1;
        {
            std::ofstream out(target, std::ios::binary | std::ios::trunc);
            if (!out.is_open()) return false;
            std::array<char, 65536> buf{};
            for (fs::path part = first; fs::is_regular_file(part, ec); part = dir / partName(base, ++number)) {
                std::ifstream in(part, std::ios::binary);
                if (!in.is_open()) { ok = false; break; }
                while (in.good()) {
                    in.read(buf.data(), static_cast<std::streamsize>(buf.size()));
                    std::streamsize got = in.gcount();
                    if (got > 0) {
                        out.write(buf.data(), got);
                        if (!out.good()) { ok = false; break; }
                    }
                }
                if (in.bad() || !ok) { ok = false; break; }
            }
            if (ok) {
                // Gap check: any higher numbered part means a part is missing.
                for (const auto& entry : fs::directory_iterator(dir, ec)) {
                    std::string eb;
                    int en = 0;
                    if (parsePartSuffix(entry.path().filename().string(), eb, en) && eb == base && en > number) {
                        ok = false;
                        break;
                    }
                }
            }
        }
        if (!ok) {
            fs::remove(target, ec);
            return false;
        }
        return true;
    } catch (...) {
        return false;
    }
}

}  // namespace XIME::Utilities::Files
