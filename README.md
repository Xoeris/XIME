# XIME

Xoeris Interactive Modular Ecosystem: reusable native capabilities, libraries and bindings for applications and engines.
XIME does not depend on HENGINE.

## Layout

| Folder | Holds |
|---|---|
| `native/` | Shared C++20: the one implementation (`core`, `media`, `graphics`), shaders and tests |
| `bindings/` | How other languages reach it: `c` (public C headers), `jni`, `dotnet` |
| `android/` | Gradle modules: UI and Android-only code, plus the `*.Native` modules that package `native/` |
| `windows/` | .NET and WPF code for Windows |

Linux and macOS folders are added when there is platform-only code for them.

## Playback logic

`xime.media.Queue` (module `XIME.Media`) runs on the C++ queue in `native/media`, also reachable from C
(`XIME/xime_media.h`) and .NET (`XIME.Interop.PInvoke.Media.PlaybackQueue`). It behaves like the Java version it replaced,
including that `remove` only affects the playing order, so changing shuffle brings removed tracks back.
`XIME.Media` therefore builds native code (CMake 4.1.1) for every ABI.

## Lyrics parsing

`xime.media.music.lyrics.Lyrics` (plain, LRC, word-timed LRC), `TtmlLyricsParser` and `TtmlLyricsConverter` run on the
C++ parsers in `native/media`, also reachable from C (`XIME/xime_media.h`, UTF-16). There is no .NET wrapper for them
yet. The TTML parser reads XML with its own small parser that follows Android's behaviour; entities declared in a
document type definition are not supported.

## Track matching

`PlaylistTrackReconciler.findBestMatch` (finding the same song again by title and artist) runs in C++
(`native/media`, also `xime_find_best_track` in C). The database and playlist work stays in Java. Callers outside Java
must pass each title and artist lowercased as well.

## Swipe decisions

When dragging the player open or closed, `PlayerSwipePolicy` decides in C++ (`native/media`, also `xime_swipe_*` in C).

## Lyrics search ranking

How search results are cleaned, scored and checked, and NetEase karaoke conversion, are C++ (`LyricsSearch.hpp`);
Android reaches it through `LyricsMatching`. The network providers stay in Java.

## Embedded lyrics

Lyrics stored in an audio file's ID3 tag are read in C++ (`Id3.hpp`, `xime_id3_lyrics` in C). Unlike the Java it replaced, it also reads UTF-16 lyrics that follow a
description.

## Playback engine

`XIME::Media::Player` (`native/media`, target `xime_engine`) is XIME's own player: decoding, play, pause, seek, gapless
joining, crossfade, play/pause fades, loudness normalization and the resonance filter. C reaches it through
`xime_player_*` (`XIME/xime_media.h`), and .NET through `XIME.Interop.PInvoke.Media.Player`; on desktop `StartOutput()`
plays on the default sound device.

Desktop apps use it through `XIME.Media.MediaManager` (`windows/XIME/XIME.Media`, plain .NET despite the folder): the
playback rules are `XIME::Media::Transport`. VLC is no longer used. The .NET build compiles `xime_media_c` with CMake
and copies it beside the app (`bindings/dotnet/XIME.Native.Media/XimeMediaNative.targets`); it needs a C++ compiler and
the FFmpeg development files. Windows builds are covered in [BUILDING.md](BUILDING.md#windows).

- Android: `xime.media.music.Music` runs on it. Decoding uses the system's codecs, so the formats are the device's.
  Output stays a Java `AudioTrack`, which keeps the system equalizer effects and visualizer on its audio session.
  Each track plays at its own sample rate; where the rate changes between two tracks there is a short gap.
- Desktop: FFmpeg (5.1 or newer, found with pkg-config) decodes local files: WAV, FLAC, ALAC, MP3, AAC, Vorbis, Opus
  (also in WebM) and whatever else it was built with. [miniaudio](native/third_party/miniaudio) plays the result
  (`AudioOutput`). Without FFmpeg, or with `-DXIME_FFMPEG=OFF`, miniaudio decodes too: only WAV, FLAC and MP3, with its
  basic (linear) resampler. An app that ships FFmpeg should ship an LGPL build, linked dynamically.
- Seeking on Android is exact for WAV, FLAC, Ogg and Opus; MP3 and AAC were up to 24 ms off on the emulator's codecs.
- The app calls `load`, `setNext`, `play`, `pause`, `seek` and reads `snapshot()`; queue, shuffle and repeat stay
  with `Queue`. Video playback does not use the engine.

## Panel blur

The Glass and Crystal panels (`BlurLayout`, and everything calling `LegacyBlur`) are blurred in C++ (`native/blur`),
directly on the bitmap's pixels; the rim, bevel, tint and tone stay in Java. Capturing what is behind a panel is still
Java drawing on the UI thread. Radii are capped at 25 as before.

## Current state

| Tree | Contents | Status (2026-11-29) |
|---|---|---|
| `android/` | 16 Gradle modules: AI, Animation, Core, Graphics, Haptic, Imaging, Location, Media, Net, Performance, Persistence, Terminal, Tools, UI | Builds |
| `native/core/` | C++20 core with the first C ABI ([ABI.md](ABI.md)) | Verified: Linux x64, Android arm64 |
| `native/graphics/` | NGPER, NGFG, Glass blur (OpenGL ES 2) | Prototype: tests pass on Linux (Intel) and Android (Adreno 830) |
| `bindings/dotnet/`, `android/XIME.Core.Native/` | P/Invoke and JNI bindings for the core C ABI | Verified: .NET on Linux x64; JNI on Linux x64 and Android arm64 |
| `android/XIME.Graphics.Native/`, `bindings/dotnet/XIME.Native.Graphics/` | JNI and P/Invoke wrappers for the graphics C ABI | Prototype: Java on Linux and Android arm64; .NET on Linux |
| `windows/XIME/` | .NET 8 projects: AI, Core, Media, Performance, UI (WPF) | Builds when cross-compiled on Linux; not run |

## Native graphics

NGPER (`XIME::Graphics::NGPER`), NGFG (`XIME::Graphics::NGFG`) and `XIME::Graphics::Blur::Glass` were ported from the
Xoeris XIME Geode mod; the Geode hooks were not ported. NGPER and NGFG do not depend on each other.

Use the backend-neutral API (`#include <XIME/Graphics/Graphics.hpp>`, in `native/graphics/include`):
`RHI::Device`, `NGPER::createUpscaler`, `NGFG::createFrameGenerator` and `Blur::createGlassEffect`.
Hardware types are in `XIME::Graphics::RHI` (with `RHI::GLES` and `RHI::Vulkan`), images in `XIME::Graphics::Resources`
and both blurs in `XIME::Graphics::Blur`. Earlier names such as `XIME::Graphics::Device` or `XIME::Shader::Blur` still
compile. NGPER and NGFG are for apps and games alike and know nothing about either.
Backends:

| Backend | Glass | NGPER | NGFG | Notes |
|---|---|---|---|---|
| OpenGL ES | yes | yes | yes | The host creates the context, current for all calls including destructors |
| Vulkan | yes | yes | yes | XIME creates its own device, or runs on the host's and shares its images (C++ only) |
 To share textures with a host renderer, use `XIME/Graphics/Backends/GLES.hpp`.
C callers use `XIME/xime_graphics.h` (library `xime_graphics_c`, see [ABI.md](ABI.md)).
The lower-level GL classes are under `native/graphics/backends/gles`.

Limits:
- Vulkan effect calls submit one command buffer and do not wait; `createImage`, `readImage`, destroying anything and
  resizing an effect's output do wait. Khronos validation (core and synchronization) reports nothing on Linux with
  Intel and RTX 4060; it has not been run on Android.
- Sharing images with a Vulkan host (`XIME/Graphics/Backends/Vulkan.hpp`: host device, same queue, `GENERAL` layout)
  is not available through the C ABI, Java or .NET.
- Each effect shader has one source in `native/graphics/shaders`, adapted per backend at build time. The pass order
  is written once per backend; `test_vulkan` compares the results.
- NGPER shaders use `highp`; their speed and power cost on mobile has not been measured. Largest OpenGL ES / Vulkan
  difference seen on one GPU: 14 of 255 on Adreno 830, 13 on RTX 4060.
- Glass and some NGFG shaders still ask for `mediump`; on Adreno 830 glass differs from Vulkan by up to 7 of 255.
- The neutral API exposes presets and pacing/blur settings; per-pass tuning needs the GL classes.
- XIME does not synchronize with the host or detect context loss.
- Java: `xime.interop.jni.graphics.XimeDevice` (module `:XIME.Graphics.Native`). .NET: `XIME.Interop.PInvoke.Graphics.XimeDevice`.
  The wrappers close effects with their device and reject use after close. They have no finalizers, so close them on
  the GL thread. Image bytes are copied.
- The Windows build is untried.
- Tests check that each pass runs and gives plausible pixels. Image quality and performance are not benchmarked.
  In the moving-square test NGFG's t=0.5 frame sits at x=30.2 between inputs at 23.5 and 31.5, not midway.

## Quick start

See [BUILDING.md](BUILDING.md). Android apps include modules by project name (`:XIME.Core`, ...) and .NET apps
reference the `.csproj` files, so renaming or moving either breaks consumers.
