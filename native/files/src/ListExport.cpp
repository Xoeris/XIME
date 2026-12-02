#include <XIME/Utilities/Files/ListExport.hpp>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

namespace XIME::Utilities::Files {
namespace {

namespace fs = std::filesystem;

std::string formatTime(fs::file_time_type ft) {
    auto sctp = std::chrono::time_point_cast<std::chrono::system_clock::duration>(
        ft - fs::file_time_type::clock::now() + std::chrono::system_clock::now());
    std::time_t tt = std::chrono::system_clock::to_time_t(sctp);
    std::tm tm{};
#if defined(_WIN32)
    localtime_s(&tm, &tt);
#else
    localtime_r(&tt, &tm);
#endif
    char buf[32]{};
    std::snprintf(buf, sizeof(buf), "%04d-%02d-%02d %02d:%02d:%02d",
                  tm.tm_year + 1900, tm.tm_mon + 1, tm.tm_mday, tm.tm_hour, tm.tm_min, tm.tm_sec);
    return buf;
}

void writeEntry(const fs::path& p, std::ofstream& out, int32_t& count, int depth) {
    if (depth > 64) return;
    std::error_code ec;
    bool isDir = fs::is_directory(p, ec);
    if (ec) return;
    uint64_t sz = isDir ? 0 : fs::file_size(p, ec);
    if (ec) sz = 0;
    auto mtime = fs::last_write_time(p, ec);
    std::string ts = ec ? "1970-01-01 00:00:00" : formatTime(mtime);
    out << (isDir ? "dir" : "file") << '\t' << sz << '\t' << ts << '\t' << p.string() << '\n';
    count++;
    if (isDir) {
        std::vector<fs::path> children;
        for (const auto& entry : fs::directory_iterator(p, ec)) {
            children.push_back(entry.path());
        }
        std::sort(children.begin(), children.end());
        for (const auto& c : children) writeEntry(c, out, count, depth + 1);
    }
}

}  // namespace

bool exportFileList(const std::vector<std::string>& paths, std::string_view outPath, int32_t& outCount) noexcept {
    try {
        outCount = 0;
        if (outPath.empty()) return false;
        fs::path target(outPath);
        std::ofstream out(target, std::ios::binary | std::ios::trunc);
        if (!out.is_open()) return false;
        out << "type\tsize\tmodified\tpath\n";
        for (const auto& s : paths) {
            if (!s.empty()) writeEntry(fs::path(s), out, outCount, 0);
        }
        if (!out.good()) {
            out.close();
            std::error_code ec;
            fs::remove(target, ec);
            return false;
        }
        return true;
    } catch (...) {
        return false;
    }
}

}  // namespace XIME::Utilities::Files
