# XIME C ABI

| Library | Header | Version (unstable until 1.0) |
|---|---|---|
| `xime_core` | `bindings/c/include/XIME/xime.h` | **0.2** |
| `xime_graphics_c` | `bindings/c/include/XIME/xime_graphics.h` | **0.1** |

- **Scope:** only what these two headers declare is stable ABI (Linux and Android builds export nothing else).
  The C++ APIs have no stable ABI.
- **History:** core 0.2 added the statuses `UNSUPPORTED`, `BACKEND` and `NOT_READY`. Callers built for 0.1 still work.
- **Version:** `XIME_ABI_VERSION` = `(major << 16) | minor` (currently `0.2`), queried at runtime via `xime_abi_version()` (tested by CTest `CoreABI`). Shared between private XIME (SemVer) and XIME Open (CalVer) so callers can check binary compatibility regardless of release version scheme. `xime_context_create` accepts the same major and a minor no newer than the library's; otherwise `XIME_ERROR_ABI_MISMATCH`. While major is 0, a minor bump may still break the ABI.
- **Calling convention:** `__cdecl` on Windows, platform default elsewhere.
- **Errors:** `xime_status` (`int32_t`). No C++ exception crosses the boundary.
- **Ownership:** a successful `xime_context_create` gives the caller one context, released with
  `xime_context_destroy` (NULL allowed). Returned strings are static; do not free them.
- **Bindings:** Java `xime.interop.jni` (module `XIME.Core.Native`) and .NET `XIME.Interop.PInvoke`. Both hard-code ABI 0.1;
  update `Xime.ABI_VERSION` and `Xime.AbiVersion` with `XIME_ABI_VERSION`. The graphics wrappers (`xime.interop.jni.graphics`,
  `XIME.Interop.PInvoke.Graphics`) hard-code graphics ABI 0.1; the .NET structs mirror `xime_graphics.h` field for field.
- **Threading:** the version and status functions are safe from any thread. Create contexts on any thread; do not
  destroy one while another thread uses it.

## Media

- Library `xime_media_c`, header `XIME/xime_media.h`, version **0.9** (0.2 added lyrics, 0.3 track matching, 0.4 swipe decisions, 0.5 lyrics search ranking, 0.6 embedded
lyrics, 0.7 the playback engine, 0.8 its sound output, 0.9 volume and the playback transport). It does not need `xime_core`.
- The playback engine (0.7, `xime_player_*`) reports a file it cannot decode as `XIME_ERROR_UNSUPPORTED`. It decodes on
  its own thread; the caller pulls audio with `xime_player_render`, or on desktop calls `xime_player_start_output`
  (unsupported on Android; needs a fixed sample rate).
- The transport (0.9, `xime_transport_*`) holds the desktop playback rules over a player: next, previous, shuffle,
  repeat and the fade-out-then-fade-in song change. The caller keeps the track list; destroy it before its player.
- Lyrics text is UTF-16. Pointers returned for a parsed object live until it is destroyed.
- Queue items are caller-chosen 64-bit ids; 0 is "no item". Calls on one queue are serialized; destroy it only when no
  other thread uses it. NULL may be destroyed.

## Blur

- Library `xime_blur_c`, header `XIME/xime_blur.h`: one function, a stack blur of premultiplied RGBA 8888 in place.
  It keeps no state and does not need `xime_core`.

## Graphics

- **Backends:** OpenGL ES and Vulkan support every effect. On Vulkan, destroying a device before its effects is a
  use-after-free. Vulkan effect calls return before the GPU finishes; `xime_image_read` waits.
- **Versioning:** pass `XIME_GRAPHICS_ABI_VERSION` to `xime_device_create`; same rule as the core.
- **Structs:** those with `struct_size` must have it set to their size; the `_init` functions fill it and the defaults.
- **Ownership:** destroy effects, then images, then the device. Effect outputs belong to the effect and are valid
  until its next output or destruction. NULL may be destroyed.
- **Threading:** one thread per device and everything made from it.
- **OpenGL ES:** the host's context must be current for every call. An image handle is the GL texture name; a host
  RGBA8 texture may be passed in. XIME does not check that a handle really names a texture, synchronize with the
  host or detect context loss.
