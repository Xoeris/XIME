// The FFmpeg decoder on every format a music library holds. The files are made with the ffmpeg program.
// usage: test_decoder <directory for temporary files> <path to ffmpeg>
#include "Decoder.hpp"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

using XIME::Media::Decoder;

#define CHECK(x)                                                                 \
    do {                                                                         \
        if (!(x)) {                                                              \
            std::fprintf(stderr, "line %d [%s]: %s\n", __LINE__, current.c_str(), #x); \
            std::exit(1);                                                        \
        }                                                                        \
    } while (0)

namespace {

    std::string current;
    constexpr double kPi = 3.14159265358979323846;

    // A rising tone, so audio that arrives early or late does not match. The right channel is the left turned over.
    double tone(double seconds) { return 0.5 * std::sin(2 * kPi * (200 * seconds + 150 * seconds * seconds)); }

    void writeWav(std::string const& path, std::uint32_t rate, int channels, std::size_t frames) {
        std::ofstream out(std::filesystem::path(std::u8string(path.begin(), path.end())), std::ios::binary);
        auto put = [&](std::uint32_t v, int bytes) {
            for (int i = 0; i < bytes; ++i) out.put(static_cast<char>(v >> (8 * i)));
        };
        auto const size = static_cast<std::uint32_t>(frames * channels * 2);
        out << "RIFF";
        put(36 + size, 4);
        out << "WAVEfmt ";
        put(16, 4); put(1, 2); put(channels, 2); put(rate, 4); put(rate * channels * 2, 4); put(channels * 2, 2); put(16, 2);
        out << "data";
        put(size, 4);
        for (std::size_t f = 0; f < frames; ++f) {
            auto const v = static_cast<std::int16_t>(std::lround(tone(static_cast<double>(f) / rate) * 32767));
            for (int c = 0; c < channels; ++c) put(static_cast<std::uint16_t>(c == 0 ? v : -v), 2);
        }
    }

    std::vector<float> readAll(Decoder& d) {
        std::vector<float> all, block(2 * 997); // an odd size, to cross the codec's frame edges
        while (std::size_t const got = d.read(block.data(), 997)) {
            all.insert(all.end(), block.begin(), block.begin() + got * 2);
            if (all.size() > 2 * 48000 * 60) break;
        }
        return all;
    }

    // Root mean square difference from the tone, over the left channel, away from the ends.
    double error(std::vector<float> const& audio, std::uint32_t rate) {
        double sum = 0;
        std::size_t const from = rate / 10, to = audio.size() / 2 - rate / 10;
        for (std::size_t f = from; f < to; ++f) {
            double const d = audio[f * 2] - tone(static_cast<double>(f) / rate);
            sum += d * d;
        }
        return std::sqrt(sum / static_cast<double>(to - from));
    }

} // namespace

int main(int argc, char** argv) {
    CHECK(argc == 3);
    std::string const dir = argv[1], ffmpeg = argv[2];
    constexpr std::uint32_t kRate = 44100;
    std::size_t const frames = kRate * 3;
    std::string const wav = dir + "/decoder-source.wav", mono = dir + "/decoder-mono.wav";
    writeWav(wav, kRate, 2, frames);
    writeWav(mono, kRate, 1, frames);

    struct Format {
        char const* name;
        char const* options;
        std::uint32_t rate; // what the codec produces
        bool lossless;
    };
    Format const formats[] = {
        {"source.wav", nullptr, kRate, true},
        {"a.flac", "-c:a flac", kRate, true},
        {"alac.m4a", "-c:a alac", kRate, true},
        {"a.mp3", "-c:a libmp3lame -b:a 192k", kRate, false},
        {"vbr.mp3", "-c:a libmp3lame -q:a 2", kRate, false},
        {"aac.m4a", "-c:a aac -b:a 192k", kRate, false},
        {"a.ogg", "-c:a libvorbis -q:a 6", kRate, false},
        {"a.opus", "-c:a libopus -b:a 160k", 48000, false},
        {"a.webm", "-c:a libopus -b:a 160k", 48000, false},
    };

    for (auto const& format : formats) {
        current = format.name;
        std::string const path = format.options ? dir + "/decoder-" + format.name : wav;
        if (format.options) {
            std::string const command = "\"" + ffmpeg + "\" -v error -y -i \"" + wav + "\" " + format.options + " \"" + path + "\"";
#ifdef _WIN32
            CHECK(std::system(("\"" + command + "\"").c_str()) == 0); // cmd.exe strips one pair of quotes
#else
            CHECK(std::system(command.c_str()) == 0);
#endif
        }

        auto d = Decoder::open(path, 0, 2);
        CHECK(d && d->rate() == format.rate);
        double const expected = 3.0 * format.rate;
        auto const all = readAll(*d);
        double const count = static_cast<double>(all.size() / 2);
        std::printf("%-12s frames %.0f (length %llu, expected %.0f) error %.4f", format.name, count,
                    static_cast<unsigned long long>(d->length()), expected, error(all, format.rate));
        // Codecs pad to whole packets; priming at the start would show as an error against the tone.
        CHECK(std::fabs(count - expected) < 0.06 * format.rate);
        CHECK(std::fabs(static_cast<double>(d->length()) - expected) < 0.06 * format.rate);
        CHECK(error(all, format.rate) < (format.lossless ? 1e-4 : 0.03));

        // Seeking lands on the same samples as reading straight through.
        double worst = 0;
        for (std::size_t const at : {std::size_t(format.rate * 2), std::size_t(12345), std::size_t(0), std::size_t(7)}) {
            CHECK(d->seek(at));
            std::vector<float> block(2 * 2000);
            CHECK(d->read(block.data(), 2000) == 2000);
            double sum = 0;
            for (std::size_t i = 0; i < block.size(); ++i) sum += std::pow(block[i] - all[at * 2 + i], 2.0);
            worst = std::max(worst, std::sqrt(sum / static_cast<double>(block.size())));
        }
        std::printf(" seek %.5f\n", worst);
        CHECK(worst < (format.lossless ? 1e-6 : 0.01));

        CHECK(d->seek(format.rate * 10)); // past the end
        float nothing[2];
        CHECK(d->read(nothing, 1) == 0);
        CHECK(d->seek(0) && d->read(nothing, 1) == 1); // and back again

        auto resampled = Decoder::open(path, 48000, 2);
        CHECK(resampled && resampled->rate() == 48000);
        auto const converted = readAll(*resampled);
        CHECK(std::fabs(static_cast<double>(converted.size() / 2) - 3.0 * 48000) < 0.06 * 48000);
        CHECK(error(converted, 48000) < (format.lossless ? 2e-3 : 0.03));
    }

    current = "mono";
    auto d = Decoder::open(mono, 0, 2);
    CHECK(d);
    auto const both = readAll(*d);
    CHECK(both.size() == frames * 2 && error(both, kRate) < 1e-4);
    for (std::size_t f = 0; f < frames; ++f) CHECK(both[f * 2] == both[f * 2 + 1]);

    current = "names";
#ifdef _WIN32
    std::string const named = dir + "/decoder \xc3\xa9 \xe9\x9f\xb3.wav";
#else
    std::string const named = dir + "/decoder:colon \xc3\xa9 \xe9\x9f\xb3.wav";
#endif
    writeWav(named, kRate, 2, 100);
    CHECK(Decoder::open(named, 0, 2));
    std::string const junk = dir + "/decoder-junk.mp3";
    std::ofstream(junk) << "not audio";
    CHECK(!Decoder::open(junk, 0, 2) && !Decoder::open(dir + "/missing.m4a", 0, 2));
    CHECK(!Decoder::open("http://127.0.0.1:9/a.mp3", 0, 2));
    return 0;
}
