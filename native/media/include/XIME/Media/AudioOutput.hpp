#pragma once

#include <memory>

namespace XIME::Media {

    class Player;

    /// The system's default sound output, playing a Player. The player must outlive it.
    class AudioOutput {
    public:
        /// Null if no output device can be started. `silent` uses a device that discards the audio, for tests. `name`
        /// is what a system mixer shows for the app, where it shows one.
        static std::unique_ptr<AudioOutput> open(Player& player, bool silent = false, char const* name = nullptr);
        ~AudioOutput();

        char const* backend() const noexcept;

    private:
        struct Impl;
        explicit AudioOutput(std::unique_ptr<Impl> impl);
        std::unique_ptr<Impl> m_impl;
    };

} // namespace XIME::Media
