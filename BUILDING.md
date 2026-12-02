# Building XIME

Run on Linux. Native Windows builds have not been tried.

## Android

Needs JDK 21, an Android SDK with platform 37 and CMake 4.1.1 (verified with NDK 28.2.13676358).
Gradle 9.4.1 comes from the wrapper.

```sh
cd android
ANDROID_HOME=/path/to/android-sdk ./gradlew assembleDebug
```

`local.properties` is untracked and machine-specific. If one exists, its `sdk.dir` must be valid or absent;
otherwise set it to your SDK path.

Unit tests have not been run or verified.

## .NET

Needs the .NET SDK (verified with 10.0.114; projects target .NET 8).

```sh
cd windows/XIME
for p in */*.csproj; do dotnet build "$p" -p:EnableWindowsTargeting=true; done
```

`EnableWindowsTargeting` is needed only outside Windows. XIME.Media and XIME.Performance build with warnings.

## Native (C++20)

Needs CMake 3.22+, a C++20 compiler with `<format>` (verified: GCC 16.2.1, NDK 28.2.13676358) and, for graphics,
OpenGL ES 2 and EGL development files. Without them on Linux the graphics modules are skipped.
Graphics builds also need Python 3. The Vulkan backend needs the Vulkan loader and `glslc` (on Android the NDK has
both); headers come from the system, `VULKAN_SDK`, the NDK or `native/third_party`. `-DXIME_VULKAN=OFF` leaves it out.
`XIME_VK_DEVICE=<part of a GPU name>` picks the Vulkan device at run time.
After changing the Vulkan backend, run the tests with the Khronos validation layer (package
`vulkan-validation-layers`) and check that no `VUID` or `SYNC-HAZARD` message appears; the tests do not fail on them:
`VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true test_vulkan`
(and `test_vulkan_interop`). `build/native/graphics/bench` prints the time per effect call on each backend.

After changing an effect, also run `XIME_VK_DEVICE=Intel XIME_VK_STRICT=1 test_vulkan` on an Intel GPU: the default
limits tolerate GPU differences and would miss small logic differences.

```sh
cmake -S native -B build/native -G Ninja
cmake --build build/native
ctest --test-dir build/native --output-on-failure
```

Android: add `-DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a
-DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static`, then push the `test_*` programs (including `test_vulkan`),
`libxime_core.so` and `libxime_graphics_c.so` to `/data/local/tmp` and run them with `LD_LIBRARY_PATH` set to that folder.

`-DXIME_GRAPHICS=OFF` builds the core only.

## Windows

`dotnet publish -r win-x64` (or `win-arm64`) of an app builds `xime_media_c.dll` and copies it with FFmpeg's DLLs and
licence. `tools/fetch_windows_deps.py` downloads what is needed into `build/deps`, checked by SHA-256.

- On Linux x64 it cross-builds with llvm-mingw. Tried: the x64 native tests pass under Wine; ARM64 builds, not run.
- On Windows it needs Visual Studio's C++ tools, CMake and Python on PATH. Not tried yet.

The x64 tests by hand, with Wine:

```sh
python3 tools/fetch_windows_deps.py win-x64
F=$PWD/build/deps/ffmpeg-win-x64
cmake -S native -B build/win-x64-tests -DCMAKE_TOOLCHAIN_FILE=$PWD/tools/windows-toolchain.cmake \
  -DXIME_GRAPHICS=OFF -DXIME_FFMPEG_DIR=$F -DXIME_FFMPEG_PROGRAM=$F/bin/ffmpeg.exe -DCMAKE_CROSSCOMPILING_EMULATOR=wine
cmake --build build/win-x64-tests
WINEPATH="$F/bin;$PWD/build/win-x64-tests/core;$PWD/build/win-x64-tests/media;$PWD/build/win-x64-tests/blur" \
  ctest --test-dir build/win-x64-tests
```

macOS builds only on a Mac (FFmpeg from pkg-config, not bundled with the app). Not tried yet.

## Playback logic

Desktop playback of everything beyond WAV, FLAC and MP3 needs the FFmpeg development files (`ffmpeg` on Arch;
`libavformat-dev libavcodec-dev libswresample-dev` on Debian). CTest's `Decoder` also needs the `ffmpeg` program, with
its MP3, Vorbis and Opus encoders.

CTest's `QueueMatchesJava` (with `-DXIME_JNI=ON`) runs 600,000 random steps on the C++ backed `xime.media.Queue` and on
a copy of the original Java class, and compares them. .NET:

```sh
LD_LIBRARY_PATH=build/native/media dotnet run --project bindings/dotnet/XIME.Native.Media.Tests
```

`LyricsMatchJava` compares the C++ backed lyrics classes with copies of the Java originals on random input. On a
desktop JVM it covers LRC (without the spaces and digits where Android differs) and the converter. TTML parsing and the
full alphabet need Android: compile `Lyrics.java`, `TtmlLyrics*.java` and `native/tests/java/lyrics/xime/**` against
`android.jar`, dex them, push them with the arm64 `libxime_media*.so` from the `XIME.Media` AAR to `/data/local/tmp`,
and run `app_process` with `xime.media.music.lyrics.LyricsDifferentialRun android [first seed]`.

`MatcherMatchesJava` does the same for track matching. Its full alphabet needs Android: compile `TrackMatcher.java`
and `native/tests/java/matcher/**`, run `xime.media.music.service.MatcherDifferentialRun android` as above.

`SwipeMatchesJava` does the same for the player swipe decisions, `RankMatchesJava` for lyrics search ranking, and `Id3MatchesJava` for embedded lyrics.

## Playback engine

CTest's `Player` checks the engine sample by sample, then with its decoding thread and a silent output device. To hear
it: `build/native/media/xime_play first.mp3 second.flac` (type `p`, `s 30` or `q`, then Enter).

On Android the codecs need a process with a binder thread pool: a plain command-line program hangs closing one. Build
`test_player.cpp` as a shared library (`-Dmain=...`) and call it from a small class run with `app_process`.

## Panel blur

CTest's `BlurCABI` checks the blur against its definition. To compare it on Android with the Java it replaced, compile
`NativeBlur.java` and `native/tests/java/blur/**` against `android.jar`, dex them, push them with the arm64
`libxime_blur*.so` from the `XIME.Graphics` AAR to `/data/local/tmp`, and run
`app_process -Djava.library.path=<folder>` with `xime.graphics.blur.BlurDifferentialRun [seed]`.

## Bindings

JNI on Linux (needs a JDK): configure `native/` with `-DXIME_JNI=ON`; CTest then also runs `native/tests/java`.

Android: `./gradlew :XIME.Core.Native:assembleRelease :XIME.Graphics.Native:assembleRelease` in `android/`. The core AAR
holds `libxime_core.so` and `libxime_jni.so`; the graphics AAR adds the graphics libraries and depends on it.

.NET: the app must be able to load `xime_core`. On Linux, after building `native/` into `build/native`:

```sh
LD_LIBRARY_PATH=build/native dotnet run --project bindings/dotnet/XIME.Native.Tests
```

```sh
LD_LIBRARY_PATH=build/native:build/native/graphics dotnet run --project bindings/dotnet/XIME.Native.Graphics.Tests
```

The .NET packages do not yet ship the native libraries.
