// The playback engine, driven by hand so every sample is predictable, then with its own thread and a silent device.
// usage: test_player <directory for temporary files>
#ifndef __ANDROID__
#include <XIME/Media/AudioOutput.hpp>
#endif
#include <XIME/Media/Player.hpp>

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <random>
#include <string>
#include <thread>
#include <vector>

using XIME::Media::Player;
using State = Player::State;

#define CHECK(x)                                                                 \
    do {                                                                         \
        if (!(x)) {                                                              \
            std::fprintf(stderr, "line %d: %s\n", __LINE__, #x);                 \
            std::exit(1);                                                        \
        }                                                                        \
    } while (0)

namespace {

    constexpr std::uint32_t kRate = 48000;

    // Every frame of a test file tells which file and frame it is, so lost, repeated or reordered audio shows.
    std::int16_t sample(int file, std::size_t frame, int channel) {
        auto const value = static_cast<std::int16_t>(1 + (frame % 8000) + file * 8000); // never zero
        return channel == 0 ? value : static_cast<std::int16_t>(-value);
    }

    std::string writeWav(std::string const& directory, int file, std::size_t frames, std::uint32_t rate = kRate) {
        std::string const path = directory + "/player-" + std::to_string(file) + ".wav";
        std::ofstream out(path, std::ios::binary);
        auto put = [&](std::uint32_t v, int bytes) {
            for (int i = 0; i < bytes; ++i) out.put(static_cast<char>(v >> (8 * i)));
        };
        auto const size = static_cast<std::uint32_t>(frames * 4);
        out << "RIFF";
        put(36 + size, 4);
        out << "WAVEfmt ";
        put(16, 4); put(1, 2); put(2, 2); put(rate, 4); put(rate * 4, 4); put(4, 2); put(16, 2);
        out << "data";
        put(size, 4);
        for (std::size_t f = 0; f < frames; ++f)
            for (int c = 0; c < 2; ++c) put(static_cast<std::uint16_t>(sample(file, f, c)), 2);
        return path;
    }

    // Fills the buffer, then renders `frames`.
    std::vector<float> take(Player& player, std::size_t frames) {
        while (player.pump()) {}
        std::vector<float> out(frames * 2, 99.0f);
        player.render(out.data(), frames);
        return out;
    }

    // out[at, at+count) is exactly frames [from, from+count) of the file.
    bool is(std::vector<float> const& out, std::size_t at, int file, std::size_t from, std::size_t count) {
        for (std::size_t i = 0; i < count; ++i)
            for (int c = 0; c < 2; ++c)
                if (out[(at + i) * 2 + c] != sample(file, from + i, c) / 32768.0f) return false;
        return true;
    }

    bool silent(std::vector<float> const& out, std::size_t at, std::size_t count) {
        for (std::size_t i = at * 2; i < (at + count) * 2; ++i)
            if (out[i] != 0.0f) return false;
        return true;
    }

    float value(int file, std::size_t frame) { return sample(file, frame, 0) / 32768.0f; }

    // A crossfade: out[at+i] goes from track `a` (from frame fa) to track `b` (from frame fb) over `span` frames.
    bool mixes(std::vector<float> const& out, std::size_t at, int a, std::size_t fa, int b, std::size_t fb,
               std::size_t count, std::size_t span) {
        for (std::size_t i = 0; i < count; ++i) {
            float const in = static_cast<float>(i) / static_cast<float>(span);
            float const expected = value(a, fa + i) * (1 - in) + value(b, fb + i) * in;
            if (std::fabs(out[(at + i) * 2] - expected) > 1e-4f) return false;
        }
        return true;
    }

    // A fade: the file from frame `from`, scaled by a straight line between the two gains.
    bool ramp(std::vector<float> const& out, std::size_t at, int file, std::size_t from, std::size_t count, float g0,
              float g1) {
        for (std::size_t i = 0; i < count; ++i) {
            float const gain = g0 + (g1 - g0) * static_cast<float>(i + 1) / 480.0f;
            if (std::fabs(out[(at + i) * 2] - value(file, from + i) * gain) > 1e-3f) return false;
        }
        return true;
    }

} // namespace

int main(int argc, char** argv) {
    CHECK(argc == 2);
    std::string const dir = argv[1];
    std::size_t const lengthA = kRate + 123, lengthB = 30000, lengthC = 100; // C is shorter than one block
    auto const a = writeWav(dir, 0, lengthA), b = writeWav(dir, 1, lengthB), c = writeWav(dir, 2, lengthC);
    std::string const junk = dir + "/player-junk.mp3";
    std::ofstream(junk) << "not audio";

    { // nothing loaded, bad files
        Player p(kRate);
        CHECK(silent(take(p, 100), 0, 100) && p.snapshot().state == State::Idle);
        p.play();
        p.seek(10);
        CHECK(!p.setNext(a, 2));
        CHECK(!p.load(dir + "/missing.wav", 1) && !p.load(junk, 1) && p.snapshot().state == State::Idle);
    }
    { // play, pause, resume, a bad load changes nothing, end, play again
        Player p(kRate);
        CHECK(p.load(a, 7));
        CHECK(p.snapshot().state == State::Paused && p.snapshot().durationMs == 1002);
        CHECK(silent(take(p, 500), 0, 500));
        p.play();
        CHECK(is(take(p, 4800), 0, 0, 0, 4800));
        CHECK(p.snapshot().positionMs == 100 && p.snapshot().id == 7);
        p.pause();
        CHECK(silent(take(p, 1000), 0, 1000) && p.snapshot().positionMs == 100);
        p.play();
        CHECK(!p.load(junk, 8));
        CHECK(is(take(p, 777), 0, 0, 4800, 777));
        std::size_t at = 4800 + 777;
        while (at + 999 <= lengthA) {
            CHECK(is(take(p, 999), 0, 0, at, 999));
            at += 999;
        }
        auto const last = take(p, 999);
        CHECK(is(last, 0, 0, at, lengthA - at) && silent(last, lengthA - at, 999 - (lengthA - at)));
        take(p, 10);
        CHECK(p.snapshot().state == State::Ended && p.snapshot().positionMs == 1002);
        CHECK(p.snapshot().underruns == 0);
        p.play();
        CHECK(is(take(p, 100), 0, 0, 0, 100) && p.snapshot().state == State::Playing);
    }
    { // seek, playing and paused, before the start and past the end
        Player p(kRate);
        CHECK(p.load(a, 1));
        p.play();
        take(p, 100);
        p.seek(500);
        CHECK(p.snapshot().positionMs == 500);
        CHECK(is(take(p, 300), 0, 0, 24000, 300));
        p.pause();
        p.seek(250);
        CHECK(silent(take(p, 100), 0, 100) && p.snapshot().positionMs == 250);
        p.play();
        CHECK(is(take(p, 100), 0, 0, 12000, 100));
        p.seek(-5);
        CHECK(is(take(p, 100), 0, 0, 0, 100));
        p.seek(999999);
        take(p, 100);
        CHECK(p.snapshot().state == State::Ended);
        p.seek(0);
        CHECK(is(take(p, 100), 0, 0, 0, 100));
        p.stop();
        CHECK(silent(take(p, 100), 0, 100) && p.snapshot().state == State::Idle);
    }
    { // gapless, across a track shorter than a block, in odd-sized reads
        Player p(kRate);
        CHECK(p.load(c, 1) && p.setNext(b, 2));
        p.play();
        auto const out = take(p, 1000);
        CHECK(is(out, 0, 2, 0, lengthC) && is(out, lengthC, 1, 0, 900));
        CHECK(p.snapshot().id == 2 && p.snapshot().positionMs == 18);
    }
    { // gapless at a long boundary; the next track is chosen while the first is still decoding
        Player p(kRate);
        CHECK(p.load(b, 1));
        p.play();
        CHECK(is(take(p, 441), 0, 1, 0, 441));
        CHECK(p.setNext(a, 2));
        std::size_t at = 441;
        while (at + 441 < lengthB) {
            CHECK(is(take(p, 441), 0, 1, at, 441));
            at += 441;
            CHECK(p.snapshot().id == 1);
        }
        auto const out = take(p, 441);
        std::size_t const rest = lengthB - at;
        CHECK(is(out, 0, 1, at, rest) && is(out, rest, 0, 0, 441 - rest) && p.snapshot().id == 2);
        CHECK(p.snapshot().underruns == 0);
    }
    { // changing the next track after it was buffered, and seeking back while the next one is buffered
        Player p(kRate);
        CHECK(p.load(b, 1) && p.setNext(a, 2));
        p.play();
        take(p, 20000); // the buffer now reaches into A
        CHECK(p.setNext(c, 3));
        auto out = take(p, lengthB - 20000 + 50);
        CHECK(is(out, 0, 1, 20000, lengthB - 20000) && is(out, lengthB - 20000, 2, 0, 50) && p.snapshot().id == 3);

        CHECK(p.load(b, 1) && p.setNext(a, 2));
        take(p, 20000);
        p.seek(0);
        CHECK(p.snapshot().id == 1);
        out = take(p, 20000);
        CHECK(is(out, 0, 1, 0, 20000));
        out = take(p, lengthB - 20000 + 300); // A is joined again from its first frame
        CHECK(is(out, 0, 1, 20000, lengthB - 20000) && is(out, lengthB - 20000, 0, 0, 300));

        CHECK(p.load(b, 1) && p.setNext(a, 2));
        take(p, 20000);
        p.clearNext();
        out = take(p, lengthB);
        CHECK(is(out, 0, 1, 20000, lengthB - 20000) && silent(out, lengthB - 20000, 20000));
        CHECK(p.snapshot().state == State::Ended && p.snapshot().id == 1);
        // Naming a track after the end continues with it.
        CHECK(p.setNext(c, 3));
        CHECK(p.snapshot().state == State::Playing);
        CHECK(is(take(p, lengthC), 0, 2, 0, lengthC) && p.snapshot().id == 3);
    }
    { // its own decoding thread, a rendering thread, and a restless caller: only real audio comes out, then it recovers
        Player p(kRate);
        p.startDecoding();
        CHECK(p.load(a, 1));
        p.play();
        std::atomic<bool> stop{false};
        std::thread audio([&] {
            std::vector<float> out(480 * 2);
            while (!stop) {
                p.render(out.data(), 480);
                for (std::size_t i = 0; i < out.size(); i += 2) CHECK(out[i] >= 0 && std::fabs(out[i + 1] + out[i]) < 1e-6f);
                std::this_thread::sleep_for(std::chrono::microseconds(200));
            }
        });
        std::mt19937 random(1);
        std::string const files[] = {a, b, c};
        for (int i = 0; i < 3000; ++i) {
            auto const& file = files[random() % 3];
            if (random() % 50 == 0) {
                p.setCrossfade(random() % 2 ? 0 : 300);
                p.setFade(random() % 2 ? 0 : 5);
                p.crossfadeToNext();
            }
            switch (random() % 8) {
                case 0: CHECK(p.load(file, i)); break;
                case 1: p.setNext(file, i); break;
                case 2: p.clearNext(); break;
                case 3: p.seek(static_cast<std::int64_t>(random() % 1100)); break;
                case 4: p.pause(); break;
                case 5: p.play(); break;
                case 6: p.snapshot(); break;
                default:
                    if (random() % 20 == 0) p.stop();
                    else std::this_thread::sleep_for(std::chrono::milliseconds(1));
            }
        }
        p.setFade(0);
        CHECK(p.load(c, 9));
        p.play();
        for (int i = 0; i < 500 && p.snapshot().state != State::Ended; ++i) std::this_thread::sleep_for(std::chrono::milliseconds(10));
        CHECK(p.snapshot().state == State::Ended && p.snapshot().id == 9);
        stop = true;
        audio.join();
    }
    { // crossfade: the end of one track overlaps the start of the next, which then carries on
        Player p(kRate);
        p.setCrossfade(100); // 4800 frames
        CHECK(p.load(b, 1) && p.setNext(a, 2));
        p.play();
        std::size_t const start = lengthB - 4800;
        auto const out = take(p, start);
        CHECK(is(out, 0, 1, 0, start));
        auto const mixed = take(p, 4800);
        CHECK(mixes(mixed, 0, 1, start, 0, 0, 4800, 4800));
        CHECK(is(take(p, 500), 0, 0, 4800, 500) && p.snapshot().id == 2);
        // Seeking back during a buffered fade starts the next track from its beginning again.
        CHECK(p.load(b, 1) && p.setNext(a, 2));
        take(p, start + 100);
        p.seek(0);
        take(p, start);
        CHECK(mixes(take(p, 4800), 0, 1, start, 0, 0, 4800, 4800));
    }
    { // crossfade asked for in the middle of a track, and when it cannot happen
        Player p(kRate);
        CHECK(p.load(b, 1) && !p.crossfadeToNext());
        CHECK(p.setNext(a, 2) && !p.crossfadeToNext()); // crossfade is off
        p.setCrossfade(100);
        p.play();
        take(p, 1000);
        CHECK(p.crossfadeToNext());
        CHECK(mixes(take(p, 4800), 0, 1, 1000, 0, 0, 4800, 4800));
        CHECK(is(take(p, 300), 0, 0, 4800, 300) && p.snapshot().id == 2);
        CHECK(!p.crossfadeToNext()); // nothing follows
    }
    { // fades for pause, play and load
        Player p(kRate);
        p.setFade(10); // 480 frames
        CHECK(p.load(a, 1));
        p.play();
        auto out = take(p, 1000);
        CHECK(std::fabs(out[0]) < 0.001f && ramp(out, 0, 0, 0, 480, 0.0f, 1.0f) && is(out, 481, 0, 481, 519));
        p.pause();
        std::vector<float> buffer(1000 * 2);
        std::size_t const faded = p.render(buffer.data(), 1000);
        CHECK(faded >= 480 && faded <= 482 && ramp(buffer, 0, 0, 1000, 479, 1.0f, 0.0f) && silent(buffer, faded, 1000 - faded));
        auto const position = p.snapshot().positionMs;
        CHECK(p.render(buffer.data(), 1000) == 0 && p.snapshot().positionMs == position);
        p.play();
        out = take(p, 1000);
        CHECK(ramp(out, 0, 0, 1000 + faded, 480, 0.0f, 1.0f) && is(out, 481, 0, 1000 + faded + 481, 500));
        CHECK(p.load(b, 2)); // a new track fades in
        out = take(p, 1000);
        CHECK(std::fabs(out[0]) < 0.001f && is(out, 481, 1, 481, 519));
        p.seek(0); // a seek does not
        CHECK(is(take(p, 100), 0, 1, 0, 100));
    }
    { // every track at its own rate: render stops where the rate changes
        Player p(0);
        auto const slow = writeWav(dir, 3, 1000, 22050);
        CHECK(p.load(c, 1) && p.setNext(slow, 2));
        p.play();
        while (p.pump()) {}
        std::vector<float> out(500 * 2);
        std::uint32_t rate = 0;
        CHECK(p.render(out.data(), 500, &rate) == lengthC && rate == kRate && is(out, 0, 2, 0, lengthC));
        CHECK(p.render(out.data(), 500, &rate) == 500 && rate == 22050 && is(out, 0, 3, 0, 500));
        CHECK(p.snapshot().durationMs == 45 && p.snapshot().underruns == 0);
    }
    { // effects: normalization lifts a quiet signal towards the target, resonance filters, off changes nothing
        XIME::Media::Effects effects;
        std::vector<float> block(256 * 2);
        auto fill = [&] { for (std::size_t i = 0; i < block.size(); ++i) block[i] = (i / 2) % 2 ? 0.2f : -0.2f; };
        fill();
        effects.process(block.data(), 256, false, 0.8f, 0);
        CHECK(block[0] == -0.2f);
        for (int n = 0; n < 200; ++n) { fill(); effects.process(block.data(), 256, true, 0.3f, 0); }
        CHECK(std::fabs(std::fabs(block[0]) - 0.3f) < 0.001f);
        for (int n = 0; n < 200; ++n) { fill(); effects.process(block.data(), 256, true, 2.0f, 0); }
        CHECK(std::fabs(std::fabs(block[0]) - 0.4f) < 0.001f); // never more than twice
        std::fill(block.begin(), block.end(), 0.5f);
        effects.process(block.data(), 256, false, 0.8f, 50);
        CHECK(std::fabs(block[510]) < 0.01f); // a band-pass removes a constant level
    }
#ifndef __ANDROID__
    { // a device drives it in real time
        Player p(kRate);
        p.startDecoding();
        CHECK(p.load(a, 1) && p.setNext(b, 2));
        auto const output = XIME::Media::AudioOutput::open(p, true);
        CHECK(output != nullptr);
        p.play();
        std::this_thread::sleep_for(std::chrono::milliseconds(300));
        auto const early = p.snapshot();
        CHECK(early.id == 1 && early.positionMs >= 150 && early.positionMs <= 600);
        for (int i = 0; i < 500 && p.snapshot().state != State::Ended; ++i) std::this_thread::sleep_for(std::chrono::milliseconds(10));
        CHECK(p.snapshot().state == State::Ended && p.snapshot().id == 2);
    }
#endif
    std::puts("player ok");
    return 0;
}
