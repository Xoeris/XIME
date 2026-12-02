// Plays files one after another through the engine: xime_play a.mp3 b.flac ...
// Commands on standard input: p pause/resume, s <seconds> seek, q quit.
#include <XIME/Media/AudioOutput.hpp>
#include <XIME/Media/Player.hpp>

#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <iostream>
#include <string>
#include <thread>

using XIME::Media::Player;

int main(int argc, char** argv) {
    if (argc < 2) {
        std::fprintf(stderr, "usage: %s file...\n", argv[0]);
        return 2;
    }
    Player player;
    if (!player.load(argv[1], 1)) {
        std::fprintf(stderr, "cannot decode %s\n", argv[1]);
        return 1;
    }
    player.startDecoding();
    auto const output = XIME::Media::AudioOutput::open(player);
    if (!output) {
        std::fprintf(stderr, "no audio output\n");
        return 1;
    }
    std::printf("output: %s\n", output->backend());
    player.play();

    std::atomic<bool> quit{false};
    std::thread([&] {
        for (std::string line; std::getline(std::cin, line);) {
            if (line == "p") {
                if (player.snapshot().state == Player::State::Playing) player.pause();
                else player.play();
            } else if (line.rfind("s ", 0) == 0) {
                player.seek(static_cast<std::int64_t>(std::atof(line.c_str() + 2) * 1000));
            } else if (line == "q") {
                quit = true;
            }
        }
    }).detach();

    int queued = 1, tried = 1; // the newest argument the player took, and the newest offered to it
    while (!quit) {
        auto const now = player.snapshot();
        while (now.id == static_cast<std::uint64_t>(queued) && tried + 1 < argc) {
            ++tried;
            if (player.setNext(argv[tried], tried)) queued = tried;
            else std::fprintf(stderr, "\nskipping %s\n", argv[tried]);
        }
        std::printf("\r%s  %lld.%lld / %lld s  underruns %llu   ", argv[now.id], static_cast<long long>(now.positionMs / 1000),
                    static_cast<long long>(now.positionMs % 1000 / 100), static_cast<long long>(now.durationMs / 1000),
                    static_cast<unsigned long long>(now.underruns));
        std::fflush(stdout);
        if (now.state == Player::State::Ended) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    std::printf("\n");
    // The input thread may still be blocked on the terminal; leave without destroying what it refers to.
    std::fflush(stdout);
    std::_Exit(0);
}
