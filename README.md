# XIME

XIME (Xoeris Interactive Modular Ecosystem) is the shared native library behind Musify, MOVA, Voltrix and the other
Xoeris apps. It holds the parts of an application that are worth writing once: audio playback and its rules, lyrics and
track matching, image blur, real-time upscaling and frame generation, and file tools. It also holds the Android UI
modules and the .NET/WPF code those apps use.

The logic is C++20 in `native/`. A C ABI sits on top of it so that Java (JNI), .NET (P/Invoke) and Rust can call the same
implementation. The Java and C# versions that existed before are being replaced by thin wrappers around that
implementation rather than kept as second copies. XIME does not depend on HENGINE or on any application.

> Status: pre-1.0. The C ABI is explicitly unstable until 1.0 (see [ABI.md](ABI.md)). Where something has not been run
> on a platform, this file says so.

## What it can do

| Core | What an application gets | Languages that can call it |
|---|---|---|
| Audio engine and transport | Gapless and crossfaded playback with fades, loudness normalization, a resonance filter, next/previous/shuffle/repeat rules, an underrun counter | C++, C, Java (JNI), .NET (P/Invoke) |
| Queue and track matching | A queue whose shuffle never loses removed tracks, and re-finding a song by title and artist | C++, C, Java, .NET |
| Lyrics | Plain, LRC, word-timed LRC and TTML parsing, ID3 embedded lyrics, search ranking and NetEase karaoke conversion | C++, C, Java |
| Panel blur | A stack blur for Android Glass and Crystal panels | C++, C, Java, .NET, Rust |
| Glass | A GPU frosted-glass backdrop: Dual Kawase blur, tint, saturation, grain, rim light, rounded corners | C++ and C on OpenGL ES and Vulkan; Java and .NET wrappers |
| NGPER | Upscaling a lower-resolution frame with temporal accumulation, edge-aware sharpening and synthesized micro-detail | same as Glass |
| NGFG | Generating an in-between frame from optical flow, with occlusion handling and a latency-aware pacing governor | same as Glass |
| File tools | Checksums, splitting and joining, encryption, list export | C++, C |
| Android modules | UI, animation, haptics, imaging, media, networking, terminal, performance, persistence, AI and location building blocks for Android apps | Java, with native parts behind them |
| .NET modules | Animation (spring morphs for panels and overlays), media and UI code for desktop apps | C# |

### File tools

`native/files` (`XIME::Utilities::Files`) is the C++ version of the Java file tools, written to produce the same bytes:

- **Checksums.** MD5, SHA-1, SHA-256 and CRC32 are computed together in one streaming pass over the file in 64 KiB reads,
  so a large file is read once.
- **Split and merge.** A file is split into `<name>.001`, `<name>.002`, and so on, up to 999 parts. Joining fails and removes
  the half-written output if a part is missing, so a gap cannot produce a silently corrupt file.
- **Encryption.** The format is called XENC1: a 16-byte salt and a 4-byte nonce prefix, then 1 MiB chunks sealed with
  AES-256-GCM. The key comes from PBKDF2-HMAC-SHA256 with 210,000 iterations, and the last chunk is authenticated with
  extra data that marks it as last, so truncating the file is detected. It is meant to interoperate with the Java
  `FileTools.encrypt` and `decrypt`.
- **List export.** A UTF-8 tab-separated listing (type, size, modified time, path) that matches the Java export.

Whether the C++ output has been compared byte for byte with the Java tools on large files is recorded in the project's
plan, not proven by this README.

### Android modules

AI, Animation, Core, Graphics, Haptic, Imaging, Location, Media, Net, Performance, Persistence, Terminal, Tools and UI, plus
the JNI wrappers `XIME.Core.Native` and `XIME.Graphics.Native`. Core also carries a frame interpolator and a RIFE bridge
that runs through ncnn on Vulkan. Terminal embeds a pseudo-terminal. Tools holds the erofs and ext4 tooling and the
file, archive and APK tools. Modules depend on each other in one direction, with Core at the bottom and UI above it.

## Contents

- [What it can do](#what-it-can-do)
- [Layout](#layout)
- [Audio engine](#audio-engine)
- [Playback rules, queue and track matching](#playback-rules-queue-and-track-matching)
- [Lyrics](#lyrics)
- [Panel blur](#panel-blur)
- [Native graphics: Glass, NGPER, NGFG](#native-graphics-glass-ngper-ngfg)
- [C ABI](#c-abi)
- [Current state](#current-state)
- [Building](#building)
- [License](#license)

## Layout

| Tree | Contents |
|---|---|
| `native/` | one C++20 implementation: `core`, `media`, `blur`, `graphics`, `files`, `tests`, `third_party` |
| `bindings/` | `c` (public headers), `jni`, `dotnet`, `rust` |
| `android/` | Gradle modules: AI, Animation, Core, Graphics, Haptic, Imaging, Location, Media, Net, Performance, Persistence, Studio, Terminal, Tools, UI. `XIME.Studio` is timeline export to MP4 with text, picture and video layers, clip speed with interpolated slow motion, preview mixing and voice recording on MediaCodec, plus project storage; it needs HLIB checked out next to XIME |
| `windows/`, `linux/` | .NET projects for desktop apps; `XIME.Media` here is plain .NET despite the folder name |
| `tools/` | `check-independence.sh`, `check-layering.sh`, `public-sync` |

Android apps include modules by project name (`:XIME.Core`, ...) and .NET apps reference the `.csproj` files, so renaming
or moving either breaks consumers. Namespaces follow one tree: `XIME::Graphics` (with `RHI`, `Resources`, `Blur`, `NGPER`,
`NGFG`), `XIME::Media`, `XIME::Utilities`. Older names such as `XIME::Shader::Blur` still compile through documented
aliases listed in the migration records.

## Audio engine

`XIME::Media::Player` is XIME's own player: decoding, play, pause, seek, gapless joining, crossfade, fades on play and
pause, loudness normalization and a band-pass "resonance" filter. It replaced VLC in the desktop apps.

The design splits three callers. The application thread controls the player. A decode thread (`pump()`, or
`startDecoding()` to run it on the player's own thread) decodes up to 64 blocks ahead, about 0.7 seconds at 48 kHz. A device callback calls `render()`, which only copies from that buffer: it never blocks and never allocates, so
it is safe to call from a real-time audio thread. `render()` also counts underruns, so an app can see when the decoder
fell behind.

- Gapless playback is a join of the current and next track at the buffer level. Crossfade overlaps the end of one track
  with the start of the next, and it only happens when both have the same sample rate. Where the rate changes between
  tracks the engine stops the block short and the output follows the new rate, which on Android leaves a short gap.
- Loudness normalization and the resonance filter run on interleaved stereo float, so nothing is truncated to 16 bits on
  the way. A volume change is ramped linearly across the block being rendered so it does not click, and volume accepts
  values up to 8 (amplification); the result is clamped to full scale, so amplifying a loud track clips.
- Android decodes with the system codecs (the formats are the device's) and keeps output on a Java `AudioTrack`, so the
  system equalizer and visualizer still attach to the audio session. Seeking is exact for WAV, FLAC, Ogg and Opus; MP3
  and AAC were up to 24 ms off on the emulator's codecs.
- Desktop decodes with FFmpeg 5.1 or newer (found through pkg-config) and plays through miniaudio. Without FFmpeg, or with
  `-DXIME_FFMPEG=OFF`, miniaudio decodes WAV, FLAC and MP3 with its basic linear resampler. An application that ships
  FFmpeg should ship an LGPL build, linked dynamically.

Playback is reachable from C (`xime_player_*`, `xime_transport_*` in `XIME/xime_media.h`) and from .NET
(`XIME.Interop.PInvoke.Media.Player`). Video playback does not use the engine.

## Playback rules, queue and track matching

The rules that apps used to re-implement live in C++ once.

- `Queue` keeps the playing order and the original order separately. `remove` only affects the playing order, so
  changing shuffle brings removed tracks back, exactly as the Java version it replaced behaved.
- `Transport` holds the desktop rules over a player: next, previous, shuffle, repeat, and the fade-out-then-fade-in song
  change. The caller keeps the track list.
- `PlaylistTrackReconciler.findBestMatch` finds the same song again after a library change, by title and artist
  (`XIME::Media::TrackMatch`, `xime_find_best_track` in C). Callers outside Java must pass title and artist lowercased.
- `PlayerSwipePolicy` decides, in C++, whether dragging the player open or closed should commit (`xime_swipe_*`).

## Lyrics

- Parsing covers plain text, LRC, word-timed LRC and TTML. The TTML parser reads XML with a small parser of its own that
  follows Android's behaviour; entities declared in a document type definition are not supported.
- Embedded lyrics in an ID3 tag are read in C++ (`Id3.hpp`, `xime_id3_lyrics`). Unlike the Java reader it replaced, it
  also reads UTF-16 lyrics that follow a description field.
- Lyrics search ranking (cleaning, scoring and validating candidate results, and converting NetEase karaoke lyrics) is C++
  in `LyricsSearch.hpp`. The network providers stay in the apps.
- Lyrics text crosses the C boundary as UTF-16.

## Panel blur

The Glass and Crystal panels on Android (`BlurLayout`, and everything that goes through `LegacyBlur`) blur on the CPU in
C++ (`native/blur`, `xime_blur_rgba8888`). The algorithm is a stack blur (triangular weights, edges clamped) on the colour
channels of an RGBA 8888 bitmap with premultiplied alpha, in place. Translucent pixels are first unpremultiplied into a
three-channel working copy so that transparent edges do not darken the result, each pixel keeps its own alpha, and with
a scale above 1 a shrunk copy is blurred and stretched back, which makes large radii cheap. The radius is capped at 25.
It keeps no state beyond a per-thread scratch buffer and needs no other XIME library. The rim, bevel, tint and tone are still drawn in Java, and capturing what is behind the
panel is still Java drawing on the UI thread.

## Native graphics: Glass, NGPER, NGFG

NGPER, NGFG and the GPU Glass effect were ported from the Xoeris XIME Geode mod; the Geode hooks were not ported. They are
for applications and games alike and know nothing about either. Use them through the backend-neutral API
(`#include <XIME/Graphics/Graphics.hpp>`): `RHI::Device`, `NGPER::createUpscaler`, `NGFG::createFrameGenerator` and
`Blur::createGlassEffect`. C callers use `XIME/xime_graphics.h`.

**Glass** is a frosted-glass backdrop. It blurs with a Dual Kawase chain: 1 to 6 downsample passes, then the same number
of upsample passes, starting at a resolution scale of 0.1 to 1.0 of the source. Working at falling resolutions is what
keeps a wide blur cheap compared with a full-resolution Gaussian. A composite pass then adds tint, saturation and brightness, a little procedural grain to hide
8-bit banding, an optional rim highlight, and clips to a rounded rectangle using a signed distance function.

**NGPER** reconstructs a frame at higher resolution from a lower-resolution render and its recent history. Its pipeline
is built from ten fragment shaders (downsample, motion, edge, geometry, texture, detail, accumulate, reconstruct,
upscale and enhance). In the settings that drive them: temporal accumulation uses earlier frames (call
`resetHistory()` on a scene cut); a Karis luma weight suppresses flicker on specular highlights; reconstruction is
guided by a structure tensor, which is how it favours the dominant direction of a texture; sharpening uses an
edge-adaptive Lanczos lobe with a ringing clamp to avoid halos; and a separate step synthesizes micro-detail on flat
areas, gated by a gradient threshold so existing detail is left alone.

**NGFG** generates a frame between two real frames at a phase `t` in (0, 1). Motion comes from an optical-flow pass with a
bounded displacement and a flow field at a fraction of the input resolution. The forward and backward flows are compared
and pixels where they disagree are treated as occluded; low-confidence pixels fall back to a conservative blend instead
of a warp, and a ghosting term damps warps with a large colour difference. Game-supplied motion vectors and depth are
optional, and a weight chooses between them and the flow. A separate `FramePacing` governor schedules the generated
frames from a smoothed estimate of frame time, a latency budget and a minimum real frame rate below which generation is
switched off, so that generation does not add input lag at low frame rates.

Backends and limits:

| Backend | Glass | NGPER | NGFG | Notes |
|---|---|---|---|---|
| OpenGL ES | yes | yes | yes | The host creates the context and keeps it current for all calls, including destructors |
| Vulkan | yes | yes | yes | XIME creates its own device, or runs on the host's and shares its images (C++ only) |

- Each effect shader has one source in `native/graphics/shaders`, adapted per backend at build time. The pass order is
  written once per backend, and `test_vulkan` compares the two backends' output.
- Vulkan effect calls submit one command buffer and do not wait; `createImage`, `readImage`, destroying anything and
  resizing an effect's output do wait. Khronos validation (core and synchronization) reports nothing on Linux with Intel
  and an RTX 4060; it has not been run on Android.
- NGPER shaders use `highp`, because the detail shader's noise overflowed 16-bit floats (the lower part of the image went
  black on an RTX 4060 under OpenGL ES). Their speed and power cost on mobile has not been measured. The largest
  difference between OpenGL ES and Vulkan seen on one GPU was 14 of 255 on Adreno 830 and 13 on RTX 4060.
- Glass and some NGFG shaders still ask for `mediump`; on Adreno 830 Glass differs from Vulkan by up to 7 of 255.
- XIME does not synchronize with the host's rendering or detect context loss. Sharing images with a Vulkan host is not
  available through the C ABI, Java or .NET.
- Tests check that each pass runs and gives plausible pixels. Image quality and performance are not benchmarked. In the
  moving-square test NGFG's frame at t = 0.5 sits at x = 30.2 between inputs at 23.5 and 31.5, not at the midpoint.
- The Windows build of the graphics code is untried.

## Architecture and flows

The diagrams follow `native/media`, `native/graphics`, `native/blur`, `native/files` and `bindings/c`. The managed and Android trees are thin layers over the same C++.

### Layers

```mermaid
flowchart TD
    subgraph Apps["Applications"]
        A1["Android apps, Java"]
        A2["Desktop apps, .NET"]
        A3["Rust and C callers"]
    end
    A1 --> JNI["bindings/jni"]
    A2 --> PI["bindings/dotnet, P/Invoke"]
    A3 --> RS["bindings/rust"]
    JNI --> ABI["C ABI: bindings/c/include/XIME, opaque handles, xime_status"]
    PI --> ABI
    RS --> ABI
    ABI --> Media["native/media: Player, Transport, Queue, TrackMatch, Lyrics, Id3, Ttml, Swipe"]
    ABI --> Gfx["native/graphics: RHI Device, Glass, NGPER, NGFG"]
    ABI --> Blur["native/blur: stack blur"]
    ABI --> Files["native/files: checksums, split, XENC1, list export"]
    ABI --> Core["native/core"]
    Media --> Dec["Decoder: FFmpeg on desktop, system codecs on Android, miniaudio fallback"]
    Media --> Out["AudioOutput: miniaudio on desktop, Java AudioTrack on Android"]
    Gfx --> GLES["OpenGL ES backend"]
    Gfx --> VK["Vulkan backend"]
```

### Player threads

```mermaid
sequenceDiagram
    participant App as Application thread
    participant D as Decode thread, pump
    participant R as Ring of decoded blocks
    participant Dev as Device callback, render
    App->>D: load, setNext, play, seek, setCrossfade
    loop while the ring is not full and less than the read-ahead is queued
        D->>D: decode the next block, mix the crossfade tail into it
        D->>R: write block, release store
    end
    Dev->>R: render copies blocks into the output
    Note over Dev: never blocks, never allocates, counts underruns
    Dev->>Dev: apply the volume ramp and the fade gain
    Dev-->>App: position, state and underrun count through snapshot
    alt block marked end
        Dev->>Dev: set ended, move on to the next track
    end
```

Blocks carry an epoch, so a seek or a new load makes the device skip the stale blocks instead of playing them.

### Transport: next, previous and automatic advance

```mermaid
flowchart TD
    N["next(manual)"] --> R{"Repeat One and not manual?"}
    R -->|yes| Same["Stay on the same track"]
    R -->|no| S{"Shuffle on?"}
    S -->|no| L{"Is there a next index?"}
    L -->|yes| Go["change(index)"]
    L -->|no| W{"Repeat All, or manual?"}
    W -->|yes| First["Go to index 0"]
    W -->|no| Stop["stop"]
    S -->|yes| U["Pick randomly among tracks not in the history"]
    U --> E{"Any left?"}
    E -->|yes| Go
    E -->|no| E2{"Repeat None and not manual?"}
    E2 -->|yes| Stop
    E2 -->|no| Clear["Clear the history, pick again but not the current one"]
    Clear --> Go
    Go --> F{"Playing and half the crossfade above 0?"}
    F -->|yes| Fo["Pause, fade out, then start the new track due after the drain"]
    F -->|no| Now["Start the new track now"]
    P["previous"] --> P1{"Position past the restart threshold?"}
    P1 -->|yes| Rs["Seek to 0 and play"]
    P1 -->|no| P2{"Shuffle with history?"}
    P2 -->|yes| H["Pop the last track from the history"]
    P2 -->|no| Pr["Index minus 1, wrapping to the last"]
    H --> Go
    Pr --> Go
```

`tick` runs from the application's timer. It calls `next` when the player reports Ended, and starts the change early when the time left is at most half the crossfade.

### Queue

```mermaid
flowchart LR
    O["Original order"] --> Q["Queue"]
    P["Playing order"] --> Q
    Q --> Sh["Shuffle on: playing order is a shuffle of the original"]
    Q --> Rm["remove: changes the playing order only"]
    Sh --> Back["Shuffle off again: removed tracks come back from the original order"]
    Q --> M["TrackMatch.findBestMatch by lowercased title and artist, after a library change"]
```

### Lyrics

```mermaid
flowchart TD
    A["Lyrics text"] --> B{"Format?"}
    B -->|"plain"| P1["Plain lines"]
    B -->|"LRC"| P2["Timed lines"]
    B -->|"word-timed LRC"| P3["Timed words"]
    B -->|"TTML"| P4["Own small XML parser, then timed words"]
    ID3["ID3 tag in an audio file"] --> E["Id3: read embedded lyrics, also UTF-16 after a description"]
    E --> B
    C["Search results from the app's network providers"] --> S["LyricsSearch: clean, matchScore, durationReasonable, isWordTimed"]
    S --> Best["Best validated candidate"]
    NE["NetEase karaoke lyrics"] --> Cv["Convert to word-timed LRC"]
```

The network providers stay in the apps. XIME only ranks and validates what they return.

### Glass blur

```mermaid
flowchart TD
    Src["Source image behind the panel"] --> D1["Downsample pass 1"]
    D1 --> D2["Downsample passes up to 6, starting at 0.1 to 1.0 of the size"]
    D2 --> U1["Upsample passes, the same count"]
    U1 --> C["Composite: tint, saturation, brightness, grain, optional rim, rounded rectangle by signed distance"]
    C --> Out["Output image"]
```

### NGPER upscaling and NGFG frame generation

```mermaid
flowchart TD
    subgraph UP["NGPER, per rendered frame"]
        I["Low-resolution frame and history"] --> S1["downsample, motion, edge, geometry, texture, detail"]
        S1 --> S2["accumulate, with a Karis luma weight against flicker"]
        S2 --> S3["reconstruct, guided by a structure tensor"]
        S3 --> S4["upscale, then enhance: edge-adaptive Lanczos with a ringing clamp, micro-detail on flat areas"]
        Cut["Scene cut"] --> Rh["resetHistory"]
    end
    subgraph FG["NGFG, between two real frames at phase t"]
        F1["Frame A and frame B"] --> O1["Optical flow at a fraction of the resolution, motion shader"]
        O1 --> O2["Forward and backward flow compared"]
        O2 --> O3{"Pixels disagree, or low confidence?"}
        O3 -->|yes| Bl["Conservative blend instead of a warp"]
        O3 -->|no| Wp["Warp and interpolate, ghosting term damps large colour differences"]
    end
```

### Frame pacing decision

```mermaid
flowchart TD
    A["Real frame presented"] --> B["Smooth frame time and jitter, exponential average"]
    B --> C["Real fps and added latency, half a frame time"]
    C --> D{"Multiplier is 1, or latency over budget, or fps under the minimum, or already near the refresh rate?"}
    D -->|yes| N["Do not generate, display the real frames"]
    D -->|no| E["Extra frames wanted: multiplier minus 1, capped by how many fit in the refresh rate"]
    E --> G["Schedule the generated frames evenly inside the real frame interval"]
```

### File tools

```mermaid
flowchart TD
    F["File"] --> CS["Checksums: MD5, SHA-1, SHA-256 and CRC32 in one pass of 64 KiB reads"]
    F --> SP["Split into name.001 ... name.999"]
    SP --> J["Join: any missing part fails and removes the partial output"]
    F --> En["XENC1: salt, nonce prefix, 1 MiB chunks, AES-256-GCM, key from PBKDF2-HMAC-SHA256 with 210,000 rounds"]
    En --> Last["Last chunk carries extra data that marks it as last, so truncation is detected"]
```

### How an app uses it

```mermaid
flowchart LR
    U1["Music player"] --> M1["Create player and transport, set the crossfade"] --> M2["Load tracks into the queue"] --> M3["Call tick on a timer, the device callback calls render"] --> M4["Parse lyrics for the current track"]
    U2["Panel or game"] --> G1["Create a device on OpenGL ES or Vulkan"] --> G2["Create Glass, an upscaler or a frame generator"] --> G3["Run it each frame"]
```

## C ABI

Only what `bindings/c/include/XIME/*.h` declares is stable ABI, and until 1.0 a minor bump may still break it. Rules:
opaque handles, explicit create and destroy calls, a status code (`xime_status`) for every failure, no C++ exception
across the boundary, and a version check at create time through `XIME_ABI_VERSION` (`(major << 16) | minor`). Current
versions: core 0.2, graphics 0.1, media 0.9. Threading and ownership rules per library are in [ABI.md](ABI.md).

## Current state

| Tree | Status |
|---|---|
| `native/core`, C ABI | Verified on Linux x64 and Android arm64 |
| `native/media` (player, queue, lyrics, matching) | Linux CTest; Android builds; playback on Windows and macOS not tested |
| `native/graphics` | Linux (Intel Iris Xe, RTX 4060) and Android (Adreno 830) tests pass; Windows untried |
| JNI and P/Invoke bindings | Java on Linux x64 and Android arm64; .NET on Linux x64 |
| `android/` | 16 modules build; unit tests not all run |
| `windows/` | builds when cross-compiled on Linux; not run on Windows |

## Building

See [BUILDING.md](BUILDING.md). In short: CMake 4.1.1 or newer with Ninja for `native/`, the NDK for Android ABIs, and the
.NET SDK for the managed projects. The .NET build compiles `xime_media_c` with CMake and copies it beside the app, so it
needs a C++ compiler and the FFmpeg development files. `tools/check-independence.sh` and `tools/check-layering.sh` run
before every commit.

## License

XIME is released under the BSD 3-Clause License, see [LICENSE.md](LICENSE.md). Third-party code under
`native/third_party` (such as miniaudio) keeps its own license.

Copyright (c) 2026, Xoeris
