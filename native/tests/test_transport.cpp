// The desktop playback rules, with a fake clock and the player driven by hand.
// usage: test_transport <directory for temporary files>
#include <XIME/Media/Player.hpp>
#include <XIME/Media/Transport.hpp>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <set>
#include <string>
#include <vector>

using XIME::Media::Player;
using XIME::Media::Queue;
using XIME::Media::Transport;
using State = Player::State;

#define CHECK(x)                                                 \
    do {                                                         \
        if (!(x)) {                                              \
            std::fprintf(stderr, "line %d: %s\n", __LINE__, #x); \
            std::exit(1);                                        \
        }                                                        \
    } while (0)

namespace {

    constexpr std::uint32_t kRate = 48000;

    // A constant level that says which song is heard.
    float level(int song) { return 0.1f * static_cast<float>(song + 1); }

    struct Rig {
        std::vector<std::string> songs;
        Player player{kRate};
        Transport transport{player, 7};
        std::int64_t now = 1000;
        int loads = 0;
        int chosen = -1;
        std::uint32_t seen = 0;

        explicit Rig(std::vector<std::string> list, std::int64_t crossfade = 0) : songs(std::move(list)) {
            transport.setCrossfade(crossfade);
        }
        int count() const { return static_cast<int>(songs.size()); }

        // What a caller does: remember the chosen track after each call, and load it when asked.
        void service() {
            if (transport.serial() != seen) {
                seen = transport.serial();
                chosen = transport.index();
            }
            if (int const load = transport.tick(count(), now); load >= 0) {
                if (transport.serial() != seen) {
                    seen = transport.serial();
                    chosen = load;
                }
                ++loads;
                transport.loaded(player.load(songs[static_cast<std::size_t>(chosen)], chosen + 1), now);
            }
        }

        // `milliseconds` of listening, 10 at a time. Returns the left channel.
        std::vector<float> listen(int milliseconds) {
            std::vector<float> heard, block(480 * 2);
            for (int t = 0; t < milliseconds; t += 10) {
                service();
                while (player.pump()) {}
                player.render(block.data(), 480);
                for (std::size_t i = 0; i < 480; ++i) heard.push_back(block[i * 2]);
                now += 10;
            }
            return heard;
        }
        void play(int index) {
            transport.change(count(), index, now);
            service();
        }
        std::uint64_t id() const { return player.snapshot().id; }
        State state() const { return player.snapshot().state; }
    };

    bool near(float a, float b) { return std::fabs(a - b) < 0.005f; }

    std::string writeWav(std::string const& directory, int song, int milliseconds) {
        std::string const path = directory + "/transport-" + std::to_string(song) + "-" + std::to_string(milliseconds) + ".wav";
        std::ofstream out(path, std::ios::binary);
        auto put = [&](std::uint32_t v, int bytes) {
            for (int i = 0; i < bytes; ++i) out.put(static_cast<char>(v >> (8 * i)));
        };
        std::uint32_t const frames = kRate / 1000 * milliseconds, size = frames * 4;
        out << "RIFF";
        put(36 + size, 4);
        out << "WAVEfmt ";
        put(16, 4); put(1, 2); put(2, 2); put(kRate, 4); put(kRate * 4, 4); put(4, 2); put(16, 2);
        out << "data";
        put(size, 4);
        auto const value = static_cast<std::uint16_t>(std::lround(level(song) * 32768));
        for (std::uint32_t f = 0; f < frames * 2; ++f) put(value, 2);
        return path;
    }

} // namespace

int main(int argc, char** argv) {
    CHECK(argc == 2);
    std::string const dir = argv[1];
    std::vector<std::string> shorts, longs;
    for (int i = 0; i < 5; ++i) {
        shorts.push_back(writeWav(dir, i, 300));
        longs.push_back(writeWav(dir, i, 8000));
    }

    { // nothing chosen: every call is harmless
        Rig r(shorts);
        r.transport.resume(r.now);
        r.transport.pause();
        r.transport.change(r.count(), 9, r.now);
        r.transport.change(0, 0, r.now);
        r.listen(50);
        CHECK(r.loads == 0 && r.state() == State::Idle && !r.transport.playing());
    }
    { // runs through the list and stops at the end
        Rig r({shorts[0], shorts[1]});
        r.play(0);
        CHECK(r.transport.playing() && r.id() == 1);
        r.listen(450);
        CHECK(r.id() == 2 && r.transport.index() == 1);
        r.listen(450);
        CHECK(!r.transport.playing() && r.state() == State::Idle && r.loads == 2);
        r.transport.resume(r.now); // starts the last song again
        r.listen(50);
        CHECK(r.transport.playing() && r.id() == 2);
    }
    { // skips wrap both ways; repeat all and one
        Rig r({longs[0], longs[1], longs[2]});
        r.play(2);
        r.transport.next(r.count(), true, r.now);
        r.service();
        CHECK(r.id() == 1);
        r.transport.previous(r.count(), r.now);
        r.service();
        CHECK(r.id() == 3);
        Rig one({shorts[0], shorts[1]});
        one.transport.setRepeat(Queue::Repeat::One);
        one.play(0);
        one.listen(800);
        CHECK(one.id() == 1 && one.loads >= 2);
        one.transport.next(one.count(), true, one.now);
        one.service();
        CHECK(one.id() == 2);
        Rig all({shorts[0], shorts[1]});
        all.transport.setRepeat(Queue::Repeat::All);
        all.play(1);
        all.listen(450);
        CHECK(all.id() == 1 && all.transport.playing());
    }
    { // previous restarts a song past 3 seconds, and starts it if paused
        Rig r({longs[0], longs[1]});
        r.play(1);
        r.listen(100);
        r.player.seek(5000);
        r.transport.pause();
        r.transport.previous(r.count(), r.now);
        r.listen(100);
        CHECK(r.id() == 2 && r.transport.playing() && r.player.snapshot().positionMs < 500 && r.loads == 1);
    }
    { // shuffle plays every song once, then stops; previous returns the way it came
        Rig r(shorts);
        r.transport.setShuffle(true);
        r.play(0);
        std::vector<int> order{0};
        for (int i = 0; i < 400 && r.transport.playing(); ++i) {
            r.listen(10);
            if (r.transport.playing() && r.transport.index() != order.back()) order.push_back(r.transport.index());
        }
        CHECK(!r.transport.playing() && order.size() == 5 && std::set<int>(order.begin(), order.end()).size() == 5);
        Rig back(longs);
        back.transport.setShuffle(true);
        back.play(0);
        back.transport.next(back.count(), true, back.now);
        back.service();
        CHECK(back.transport.index() != 0);
        back.transport.previous(back.count(), back.now);
        back.service();
        CHECK(back.transport.index() == 0);
        for (int i = 0; i < 40; ++i) { // skipping never lands on the song playing
            int const before = back.transport.index();
            back.transport.next(back.count(), true, back.now);
            back.service();
            CHECK(back.transport.index() != before);
        }
    }
    { // a change fades the old song out over half the crossfade, then the new one in
        Rig r({longs[0], longs[1]}, 400);
        r.play(0);
        auto heard = r.listen(400);
        CHECK(near(heard.back(), level(0)) && near(heard.front(), 0.0f));
        r.transport.next(r.count(), true, r.now);
        heard = r.listen(100);
        CHECK(r.id() == 1 && r.transport.index() == 1 && r.transport.playing());
        CHECK(heard.back() > 0.01f && heard.back() < level(0) * 0.75f);
        heard = r.listen(200);
        CHECK(r.id() == 2 && r.loads == 2 && heard.back() < level(1) * 0.8f);
        CHECK(r.transport.fadeProgress(r.now) > 0.0f && r.transport.fadeProgress(r.now) < 1.0f);
        heard = r.listen(250);
        CHECK(near(heard.back(), level(1)) && r.transport.fadeProgress(r.now) < 0.0f);
    }
    { // pause during the fade out keeps the old song and its place; resume brings it back
        Rig r({longs[0], longs[1]}, 400);
        r.play(0);
        r.listen(400);
        r.transport.next(r.count(), true, r.now);
        r.listen(100);
        r.transport.pause();
        CHECK(r.transport.index() == 0 && !r.transport.playing());
        r.listen(400);
        CHECK(r.id() == 1 && r.loads == 1);
        r.transport.resume(r.now);
        auto const heard = r.listen(300);
        CHECK(r.id() == 1 && near(heard.back(), level(0)));
    }
    { // quick skips share one fade out and load only the last choice
        Rig r({longs[0], longs[1], longs[2], longs[3]}, 400);
        r.play(0);
        r.listen(400);
        r.transport.next(r.count(), true, r.now);
        r.listen(100);
        r.transport.next(r.count(), true, r.now);
        r.listen(160);
        CHECK(r.id() == 3 && r.loads == 2);
    }
    { // the song fades into the next one before it ends
        Rig r({writeWav(dir, 0, 1000), longs[1]}, 400);
        r.play(0);
        r.listen(900);
        CHECK(r.id() == 1 && r.transport.index() == 1);
        r.listen(300);
        CHECK(r.id() == 2);
        Rig last({writeWav(dir, 0, 1000)}, 400); // nothing follows: plays out, then stops
        last.play(0);
        last.listen(950);
        CHECK(last.transport.playing() && last.id() == 1);
        last.listen(200);
        CHECK(!last.transport.playing());
    }
    { // a skip while paused starts the new song at once; a cued song waits
        Rig r({longs[0], longs[1]}, 400);
        r.transport.cue(1);
        CHECK(r.player.load(r.songs[1], 2));
        r.player.seek(2000);
        r.listen(100);
        CHECK(r.state() == State::Paused && r.player.snapshot().positionMs == 2000 && !r.transport.playing() && r.loads == 0);
        r.transport.resume(r.now);
        r.listen(100);
        CHECK(r.state() == State::Playing && r.player.snapshot().positionMs >= 2000);
        r.transport.pause();
        r.listen(300);
        r.transport.next(r.count(), true, r.now);
        r.service();
        CHECK(r.id() == 1 && r.state() == State::Playing);
    }
    { // a file that cannot be played stops playback
        Rig r({longs[0], dir + "/missing.wav"});
        r.play(0);
        r.transport.next(r.count(), true, r.now);
        r.listen(50);
        CHECK(!r.transport.playing() && r.state() == State::Idle);
    }
    { // volume
        Rig r({longs[4]});
        r.play(0);
        r.player.setVolume(0.5f);
        CHECK(near(r.listen(100).back(), level(4) * 0.5f));
        r.player.setVolume(2.0f);
        CHECK(near(r.listen(100).back(), 1.0f)); // clipped
        r.player.setVolume(0.0f);
        CHECK(r.listen(100).back() == 0.0f);
        r.player.setVolume(1.0f);
        CHECK(near(r.listen(100).back(), level(4)));
    }
    std::puts("transport ok");
    return 0;
}
