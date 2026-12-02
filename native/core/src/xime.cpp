#include <XIME/xime.h>

#include <new>

struct xime_context {
    uint32_t abiVersion;
};

extern "C" {

uint32_t XIME_CALL xime_abi_version(void) noexcept { return XIME_ABI_VERSION; }

const char* XIME_CALL xime_version_string(void) noexcept { return XIME_VERSION_STRING; }

const char* XIME_CALL xime_status_string(xime_status status) noexcept {
    switch (status) {
        case XIME_OK: return "ok";
        case XIME_ERROR_INVALID_ARGUMENT: return "invalid argument";
        case XIME_ERROR_OUT_OF_MEMORY: return "out of memory";
        case XIME_ERROR_ABI_MISMATCH: return "ABI version mismatch";
        case XIME_ERROR_UNSUPPORTED: return "unsupported";
        case XIME_ERROR_BACKEND: return "backend failure";
        case XIME_ERROR_NOT_READY: return "not ready";
        default: return "unknown status";
    }
}

xime_status XIME_CALL xime_context_create(uint32_t abi_version, xime_context** out_context) noexcept {
    if (!out_context) return XIME_ERROR_INVALID_ARGUMENT;
    *out_context = nullptr;
    // Same major, and the caller must not expect a newer minor than this library has.
    if ((abi_version >> 16) != XIME_ABI_VERSION_MAJOR || (abi_version & 0xffffu) > XIME_ABI_VERSION_MINOR)
        return XIME_ERROR_ABI_MISMATCH;
    *out_context = new (std::nothrow) xime_context{abi_version};
    return *out_context ? XIME_OK : XIME_ERROR_OUT_OF_MEMORY;
}

void XIME_CALL xime_context_destroy(xime_context* context) noexcept { delete context; }

}  // extern "C"
