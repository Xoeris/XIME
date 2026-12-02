#include <XIME/Media/AudioOutput.hpp>
#include <XIME/Media/Player.hpp>

#include "miniaudio_config.h"

namespace XIME::Media {

    struct AudioOutput::Impl {
        ma_context context;
        ma_device device;
        bool hasContext = false;
        bool hasDevice = false;

        ~Impl() {
            if (hasDevice) ma_device_uninit(&device);
            if (hasContext) ma_context_uninit(&context);
        }
    };

    namespace {
        void play(ma_device* device, void* out, void const*, ma_uint32 frames) {
            static_cast<Player*>(device->pUserData)->render(static_cast<float*>(out), frames);
        }
    }

    AudioOutput::AudioOutput(std::unique_ptr<Impl> impl) : m_impl(std::move(impl)) {}
    AudioOutput::~AudioOutput() = default;

    std::unique_ptr<AudioOutput> AudioOutput::open(Player& player, bool silent, char const* name) {
        auto impl = std::make_unique<Impl>();
        ma_backend const null = ma_backend_null;
        // The discarding backend is miniaudio's last resort; without `silent` it must not pass for a real output.
        ma_context_config contextConfig = ma_context_config_init();
        if (name && *name) contextConfig.pulse.pApplicationName = name;
        if (ma_context_init(silent ? &null : nullptr, silent ? 1 : 0, &contextConfig, &impl->context) != MA_SUCCESS)
            return nullptr;
        impl->hasContext = true;
        if (!silent && impl->context.backend == ma_backend_null) return nullptr;

        ma_device_config config = ma_device_config_init(ma_device_type_playback);
        config.playback.format = ma_format_f32;
        config.playback.channels = Player::kChannels;
        config.sampleRate = player.sampleRate();
        config.dataCallback = play;
        config.pUserData = &player;
        // shortcut: the device keeps running while paused; stop it then, before battery use matters.
        if (ma_device_init(&impl->context, &config, &impl->device) != MA_SUCCESS) return nullptr;
        impl->hasDevice = true;
        if (ma_device_start(&impl->device) != MA_SUCCESS) return nullptr;
        return std::unique_ptr<AudioOutput>(new AudioOutput(std::move(impl)));
    }

    char const* AudioOutput::backend() const noexcept { return ma_get_backend_name(m_impl->context.backend); }

} // namespace XIME::Media
