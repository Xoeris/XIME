#include <XIME/xime_media.h>

#include <XIME/Media/Queue.hpp>

#include <algorithm>
#include <mutex>
#include <new>

using XIME::Media::Queue;

struct xime_queue {
    explicit xime_queue(int64_t seed) : impl(seed) {}
    Queue impl;
    std::mutex mutex;
};

namespace {

    // Locks the queue and keeps C++ exceptions from crossing the boundary.
    template <class F>
    xime_status locked(xime_queue* queue, F&& body) noexcept {
        if (!queue) return XIME_ERROR_INVALID_ARGUMENT;
        try {
            std::lock_guard const lock(queue->mutex);
            return body(queue->impl);
        } catch (std::bad_alloc const&) {
            return XIME_ERROR_OUT_OF_MEMORY;
        } catch (...) {
            return XIME_ERROR_BACKEND;
        }
    }

    template <class T, class F>
    xime_status query(xime_queue* queue, T* out, F&& body) noexcept {
        if (!out) return XIME_ERROR_INVALID_ARGUMENT;
        *out = 0;
        return locked(queue, [&](Queue& q) {
            *out = body(q);
            return XIME_OK;
        });
    }

} // namespace

extern "C" {

uint32_t XIME_CALL xime_media_abi_version(void) noexcept { return XIME_MEDIA_ABI_VERSION; }

xime_status XIME_CALL xime_queue_create(uint32_t abi_version, int64_t seed, xime_queue** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if ((abi_version >> 16) != XIME_MEDIA_ABI_VERSION_MAJOR || (abi_version & 0xffffu) > XIME_MEDIA_ABI_VERSION_MINOR)
        return XIME_ERROR_ABI_MISMATCH;
    *out = new (std::nothrow) xime_queue(seed);
    return *out ? XIME_OK : XIME_ERROR_OUT_OF_MEMORY;
}

void XIME_CALL xime_queue_destroy(xime_queue* queue) noexcept { delete queue; }

xime_status XIME_CALL xime_queue_set_items(xime_queue* queue, const uint64_t* items, size_t count) noexcept {
    if ((!items && count != 0) || count > INT32_MAX) return XIME_ERROR_INVALID_ARGUMENT;
    return locked(queue, [&](Queue& q) {
        q.setItems(std::vector<Queue::Item>(items, items + count));
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_queue_set_shuffle(xime_queue* queue, int32_t enabled, int32_t reorder) noexcept {
    return locked(queue, [&](Queue& q) {
        if (reorder) q.setShuffle(enabled != 0);
        else q.setShuffleSilently(enabled != 0);
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_queue_set_repeat(xime_queue* queue, int32_t mode) noexcept {
    if (mode < XIME_REPEAT_NONE || mode > XIME_REPEAT_ALL) return XIME_ERROR_INVALID_ARGUMENT;
    return locked(queue, [&](Queue& q) {
        q.setRepeat(static_cast<Queue::Repeat>(mode));
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_queue_jump_to(xime_queue* queue, int32_t index) noexcept {
    return locked(queue, [&](Queue& q) {
        q.jumpTo(index);
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_queue_current_index(xime_queue* queue, int32_t* out) noexcept {
    return query(queue, out, [](Queue& q) { return q.currentIndex(); });
}
xime_status XIME_CALL xime_queue_current(xime_queue* queue, uint64_t* out) noexcept {
    return query(queue, out, [](Queue& q) { return q.current(); });
}
xime_status XIME_CALL xime_queue_next(xime_queue* queue, uint64_t* out) noexcept {
    return query(queue, out, [](Queue& q) { return q.next(); });
}
xime_status XIME_CALL xime_queue_previous(xime_queue* queue, uint64_t* out) noexcept {
    return query(queue, out, [](Queue& q) { return q.previous(); });
}
xime_status XIME_CALL xime_queue_peek_next(xime_queue* queue, uint64_t* out) noexcept {
    return query(queue, out, [](Queue& q) { return q.peekNext(); });
}
xime_status XIME_CALL xime_queue_peek_previous(xime_queue* queue, uint64_t* out) noexcept {
    return query(queue, out, [](Queue& q) { return q.peekPrevious(); });
}

xime_status XIME_CALL xime_queue_remove(xime_queue* queue, int32_t position) noexcept {
    return locked(queue, [&](Queue& q) { return q.remove(position) ? XIME_OK : XIME_ERROR_INVALID_ARGUMENT; });
}

xime_status XIME_CALL xime_queue_move(xime_queue* queue, int32_t from, int32_t to) noexcept {
    return locked(queue, [&](Queue& q) { return q.move(from, to) ? XIME_OK : XIME_ERROR_INVALID_ARGUMENT; });
}

xime_status XIME_CALL xime_queue_items(xime_queue* queue, uint64_t* items, size_t capacity, size_t* count) noexcept {
    if (!count || (!items && capacity != 0)) return XIME_ERROR_INVALID_ARGUMENT;
    *count = 0;
    return locked(queue, [&](Queue& q) {
        *count = q.items().size();
        if (items && capacity >= *count) std::copy(q.items().begin(), q.items().end(), items);
        return XIME_OK;
    });
}

}  // extern "C"
