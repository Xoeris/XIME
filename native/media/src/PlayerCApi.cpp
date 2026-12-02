#include <XIME/xime_media.h>

#include <XIME/Media/Player.hpp>
#include <XIME/Media/Transport.hpp>
#ifndef __ANDROID__
#include <XIME/Media/AudioOutput.hpp>
#include <mutex>
#endif

#include <new>
#include <string>

using XIME::Media::Player;

struct xime_player {
    explicit xime_player(uint32_t rate) : impl(rate) {}
    Player impl;
#ifndef __ANDROID__
    std::mutex outputMutex;
    std::unique_ptr<XIME::Media::AudioOutput> output; // after impl: closed before the player goes
#endif
};

struct xime_transport {
    xime_transport(Player& player, uint64_t seed) : impl(player, seed) {}
    XIME::Media::Transport impl;
};

namespace {

    template <class F>
    xime_status on(xime_transport* transport, F&& body) noexcept {
        if (!transport) return XIME_ERROR_INVALID_ARGUMENT;
        try {
            body(transport->impl);
            return XIME_OK;
        } catch (std::bad_alloc const&) {
            return XIME_ERROR_OUT_OF_MEMORY;
        } catch (...) {
            return XIME_ERROR_BACKEND;
        }
    }

    // Keeps C++ exceptions from crossing the boundary. The player serializes calls itself.
    template <class F>
    xime_status with(xime_player* player, F&& body) noexcept {
        if (!player) return XIME_ERROR_INVALID_ARGUMENT;
        try {
            return body(player->impl);
        } catch (std::bad_alloc const&) {
            return XIME_ERROR_OUT_OF_MEMORY;
        } catch (...) {
            return XIME_ERROR_BACKEND;
        }
    }

    template <class F>
    xime_status call(xime_player* player, F&& body) noexcept {
        return with(player, [&](Player& p) {
            body(p);
            return XIME_OK;
        });
    }

    xime_status open(xime_player* player, const char* path, size_t length, uint64_t id, bool next) noexcept {
        if (!path || length == 0) return XIME_ERROR_INVALID_ARGUMENT;
        return with(player, [&](Player& p) {
            std::string const text(path, length);
            bool const done = next ? p.setNext(text, id) : p.load(text, id);
            return done ? XIME_OK : XIME_ERROR_UNSUPPORTED;
        });
    }

} // namespace

extern "C" {

xime_status XIME_CALL xime_player_create(uint32_t abi_version, uint32_t sample_rate, xime_player** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if ((abi_version >> 16) != XIME_MEDIA_ABI_VERSION_MAJOR || (abi_version & 0xffffu) > XIME_MEDIA_ABI_VERSION_MINOR)
        return XIME_ERROR_ABI_MISMATCH;
    if (sample_rate != 0 && (sample_rate < 8000 || sample_rate > 384000)) return XIME_ERROR_INVALID_ARGUMENT;
    try {
        auto* player = new xime_player(sample_rate);
        try {
            player->impl.startDecoding();
        } catch (...) {
            delete player;
            return XIME_ERROR_BACKEND;
        }
        *out = player;
        return XIME_OK;
    } catch (std::bad_alloc const&) {
        return XIME_ERROR_OUT_OF_MEMORY;
    } catch (...) {
        return XIME_ERROR_BACKEND;
    }
}

void XIME_CALL xime_player_destroy(xime_player* player) noexcept { delete player; }

xime_status XIME_CALL xime_player_load(xime_player* player, const char* path, size_t length, uint64_t id) noexcept {
    return open(player, path, length, id, false);
}

xime_status XIME_CALL xime_player_set_next(xime_player* player, const char* path, size_t length, uint64_t id) noexcept {
    return open(player, path, length, id, true);
}

xime_status XIME_CALL xime_player_clear_next(xime_player* player) noexcept {
    return call(player, [](Player& p) { p.clearNext(); });
}

xime_status XIME_CALL xime_player_play(xime_player* player) noexcept {
    return call(player, [](Player& p) { p.play(); });
}

xime_status XIME_CALL xime_player_pause(xime_player* player) noexcept {
    return call(player, [](Player& p) { p.pause(); });
}

xime_status XIME_CALL xime_player_stop(xime_player* player) noexcept {
    return call(player, [](Player& p) { p.stop(); });
}

xime_status XIME_CALL xime_player_seek(xime_player* player, int64_t position_ms) noexcept {
    return call(player, [&](Player& p) { p.seek(position_ms); });
}

xime_status XIME_CALL xime_player_set_fade(xime_player* player, int64_t milliseconds) noexcept {
    return call(player, [&](Player& p) { p.setFade(milliseconds); });
}

xime_status XIME_CALL xime_player_set_crossfade(xime_player* player, int64_t milliseconds) noexcept {
    return call(player, [&](Player& p) { p.setCrossfade(milliseconds); });
}

xime_status XIME_CALL xime_player_crossfade_to_next(xime_player* player, int32_t* started) noexcept {
    if (!started) return XIME_ERROR_INVALID_ARGUMENT;
    *started = 0;
    return call(player, [&](Player& p) { *started = p.crossfadeToNext(); });
}

xime_status XIME_CALL xime_player_set_normalization(xime_player* player, int32_t enabled, float target) noexcept {
    if (target != target) return XIME_ERROR_INVALID_ARGUMENT; // NaN
    return call(player, [&](Player& p) { p.setNormalization(enabled != 0, target); });
}

xime_status XIME_CALL xime_player_set_resonance(xime_player* player, int32_t enabled, int32_t level) noexcept {
    return call(player, [&](Player& p) { p.setResonance(enabled != 0, level); });
}

xime_status XIME_CALL xime_player_snapshot(xime_player* player, xime_player_state* out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = {};
    return call(player, [&](Player& p) {
        auto const s = p.snapshot();
        *out = {static_cast<int32_t>(s.state), 0, s.id, s.positionMs, s.durationMs, s.underruns};
    });
}

size_t XIME_CALL xime_player_render(xime_player* player, float* out, size_t frames, uint32_t* sample_rate) noexcept {
    if (!player || !out) return 0;
    return player->impl.render(out, frames, sample_rate);
}

xime_status XIME_CALL xime_player_start_output(xime_player* player, int32_t silent, const char* app_name) noexcept {
#ifdef __ANDROID__
    (void)silent;
    (void)app_name;
    return player ? XIME_ERROR_UNSUPPORTED : XIME_ERROR_INVALID_ARGUMENT;
#else
    return with(player, [&](Player& p) {
        // The device runs at one rate; a player that follows each track's rate cannot drive it.
        if (p.sampleRate() == 0) return XIME_ERROR_INVALID_ARGUMENT;
        std::lock_guard const lock(player->outputMutex);
        if (!player->output) player->output = XIME::Media::AudioOutput::open(p, silent != 0, app_name);
        return player->output ? XIME_OK : XIME_ERROR_BACKEND;
    });
#endif
}

xime_status XIME_CALL xime_player_stop_output(xime_player* player) noexcept {
#ifdef __ANDROID__
    return player ? XIME_ERROR_UNSUPPORTED : XIME_ERROR_INVALID_ARGUMENT;
#else
    return with(player, [&](Player&) {
        std::lock_guard const lock(player->outputMutex);
        player->output.reset();
        return XIME_OK;
    });
#endif
}

xime_status XIME_CALL xime_player_set_volume(xime_player* player, float volume) noexcept {
    if (volume != volume) return XIME_ERROR_INVALID_ARGUMENT; // NaN
    return call(player, [&](Player& p) { p.setVolume(volume); });
}

xime_status XIME_CALL xime_transport_create(xime_player* player, uint64_t seed, xime_transport** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if (!player) return XIME_ERROR_INVALID_ARGUMENT;
    *out = new (std::nothrow) xime_transport(player->impl, seed);
    return *out ? XIME_OK : XIME_ERROR_OUT_OF_MEMORY;
}

void XIME_CALL xime_transport_destroy(xime_transport* transport) noexcept { delete transport; }

xime_status XIME_CALL xime_transport_set_crossfade(xime_transport* transport, int64_t milliseconds) noexcept {
    return on(transport, [&](auto& t) { t.setCrossfade(milliseconds); });
}

xime_status XIME_CALL xime_transport_set_modes(xime_transport* transport, int32_t shuffle, int32_t repeat) noexcept {
    if (repeat < XIME_REPEAT_NONE || repeat > XIME_REPEAT_ALL) return XIME_ERROR_INVALID_ARGUMENT;
    return on(transport, [&](auto& t) {
        t.setShuffle(shuffle != 0);
        t.setRepeat(static_cast<XIME::Media::Queue::Repeat>(repeat));
    });
}

xime_status XIME_CALL xime_transport_reset(xime_transport* transport, int32_t index) noexcept {
    return on(transport, [&](auto& t) { t.reset(index); });
}

xime_status XIME_CALL xime_transport_cue(xime_transport* transport, int32_t index) noexcept {
    return on(transport, [&](auto& t) { t.cue(index); });
}

xime_status XIME_CALL xime_transport_change(xime_transport* transport, int32_t count, int32_t index, int64_t now_ms) noexcept {
    return on(transport, [&](auto& t) { t.change(count, index, now_ms); });
}

xime_status XIME_CALL xime_transport_next(xime_transport* transport, int32_t count, int32_t manual, int64_t now_ms) noexcept {
    return on(transport, [&](auto& t) { t.next(count, manual != 0, now_ms); });
}

xime_status XIME_CALL xime_transport_previous(xime_transport* transport, int32_t count, int64_t now_ms) noexcept {
    return on(transport, [&](auto& t) { t.previous(count, now_ms); });
}

xime_status XIME_CALL xime_transport_pause(xime_transport* transport) noexcept {
    return on(transport, [](auto& t) { t.pause(); });
}

xime_status XIME_CALL xime_transport_resume(xime_transport* transport, int64_t now_ms) noexcept {
    return on(transport, [&](auto& t) { t.resume(now_ms); });
}

xime_status XIME_CALL xime_transport_stop(xime_transport* transport) noexcept {
    return on(transport, [](auto& t) { t.stop(); });
}

xime_status XIME_CALL xime_transport_tick(xime_transport* transport, int32_t count, int64_t now_ms, int32_t* load) noexcept {
    if (!load) return XIME_ERROR_INVALID_ARGUMENT;
    *load = -1;
    return on(transport, [&](auto& t) { *load = t.tick(count, now_ms); });
}

xime_status XIME_CALL xime_transport_loaded(xime_transport* transport, int32_t ok, int64_t now_ms) noexcept {
    return on(transport, [&](auto& t) { t.loaded(ok != 0, now_ms); });
}

xime_status XIME_CALL xime_transport_snapshot(xime_transport* transport, int64_t now_ms, xime_transport_state* out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = {};
    return on(transport, [&](auto& t) {
        *out = {t.index(), t.playing() ? 1 : 0, t.serial(), t.fadeProgress(now_ms), t.halfFadeMs()};
    });
}

}  // extern "C"
