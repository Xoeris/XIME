cmake_minimum_required(VERSION 3.22)
project(XIME VERSION 0.2.0 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE RelWithDebInfo)
endif()

option(XIME_GRAPHICS "Build NGPER, NGFG and Glass blur (needs OpenGL ES)" ON)
option(XIME_TESTS "Build tests" ON)
option(XIME_JNI "Build the JNI adapter" OFF)
option(XIME_MEDIA "Build the playback logic" ON)
option(XIME_BLUR "Build the CPU panel blur" ON)
include(CTest)

set(XIME_BINDINGS ${PROJECT_SOURCE_DIR}/../bindings)
set(XIME_C_API ${XIME_BINDINGS}/c/include) # the public C headers

# Shared libraries export the C ABI only (the standard library would otherwise leak template symbols).
function(xime_export_c_abi_only target)
  if(UNIX AND NOT APPLE)
    target_link_options(${target} PRIVATE -Wl,--version-script=${PROJECT_SOURCE_DIR}/xime.map)
    set_property(TARGET ${target} APPEND PROPERTY LINK_DEPENDS ${PROJECT_SOURCE_DIR}/xime.map)
  endif()
endfunction()

add_library(xime_core SHARED core/src/xime.cpp)
add_library(XIME::Core ALIAS xime_core)
xime_export_c_abi_only(xime_core)
target_include_directories(xime_core PUBLIC ${XIME_C_API})
target_compile_definitions(xime_core PRIVATE XIME_CORE_BUILD XIME_VERSION_STRING="${PROJECT_VERSION}")

if(XIME_TESTS)
  add_executable(test_core tests/test_core.c)
  target_link_libraries(test_core PRIVATE xime_core)
  add_test(NAME CoreABI COMMAND test_core)
endif()

if(XIME_MEDIA)
  add_subdirectory(media)
endif()

if(XIME_BLUR)
  add_subdirectory(blur)
endif()

add_subdirectory(files)

if(XIME_GRAPHICS)
  add_subdirectory(graphics)
endif()

if(XIME_JNI)
  add_subdirectory(${XIME_BINDINGS}/jni ${CMAKE_CURRENT_BINARY_DIR}/bindings/jni)
  if(XIME_TESTS AND NOT ANDROID)
    find_package(Java REQUIRED COMPONENTS Development)
    set(java_root ${PROJECT_SOURCE_DIR}/../android)
    file(GLOB java_sources ${java_root}/XIME.Core.Native/src/main/java/xime/interop/jni/*.java
         ${java_root}/XIME.Graphics.Native/src/main/java/xime/interop/jni/graphics/*.java
         ${PROJECT_SOURCE_DIR}/tests/java/*.java)
    add_test(NAME JniCompile COMMAND ${Java_JAVAC_EXECUTABLE} --release 11 -d ${CMAKE_CURRENT_BINARY_DIR}/java ${java_sources})
    set_tests_properties(JniCompile PROPERTIES FIXTURES_SETUP java)
    add_test(NAME Jni COMMAND ${Java_JAVA_EXECUTABLE} -Djava.library.path=$<TARGET_FILE_DIR:xime_jni>
             -cp ${CMAKE_CURRENT_BINARY_DIR}/java XimeJniTest)
    set_tests_properties(Jni PROPERTIES FIXTURES_REQUIRED java)
    if(TARGET xime_media_jni)
      # The C++ backed xime.media.Queue against the original Java one (desktop stand-ins for Signal and Metadata).
      set(queue_tests ${PROJECT_SOURCE_DIR}/tests/java/queue/xime/media)
      set(media_java ${java_root}/XIME.Media/src/main/java/xime/media)
      add_test(NAME QueueCompile COMMAND ${Java_JAVAC_EXECUTABLE} --release 17 -d ${CMAKE_CURRENT_BINARY_DIR}/java-queue
               ${media_java}/Queue.java ${media_java}/Playlist.java ${queue_tests}/OriginalQueue.java
               ${queue_tests}/Signal.java ${queue_tests}/Metadata.java ${queue_tests}/DifferentialRun.java)
      set_tests_properties(QueueCompile PROPERTIES FIXTURES_SETUP queue)
      add_test(NAME QueueMatchesJava COMMAND ${Java_JAVA_EXECUTABLE} --add-opens java.base/java.util=ALL-UNNAMED
               -Djava.library.path=$<TARGET_FILE_DIR:xime_media_jni> -cp ${CMAKE_CURRENT_BINARY_DIR}/java-queue
               xime.media.DifferentialRun)
      set_tests_properties(QueueMatchesJava PROPERTIES FIXTURES_REQUIRED queue)
    endif()
    if(TARGET xime_media_jni)
      # The lyrics classes against the Java originals. TTML parsing is compared on Android only (see BUILDING.md).
      set(lyrics_tests ${PROJECT_SOURCE_DIR}/tests/java/lyrics)
      file(GLOB lyrics_sources ${media_java}/music/lyrics/Lyrics.java ${media_java}/music/lyrics/TtmlLyrics*.java
           ${lyrics_tests}/xime/media/music/lyrics/*.java ${lyrics_tests}/stubs/android/util/*.java
           ${lyrics_tests}/stubs/org/xmlpull/v1/*.java)
      add_test(NAME LyricsCompile COMMAND ${Java_JAVAC_EXECUTABLE} --release 17 -encoding utf-8
               -d ${CMAKE_CURRENT_BINARY_DIR}/java-lyrics ${lyrics_sources})
      set_tests_properties(LyricsCompile PROPERTIES FIXTURES_SETUP lyrics)
      add_test(NAME LyricsMatchJava COMMAND ${Java_JAVA_EXECUTABLE} -Djava.library.path=$<TARGET_FILE_DIR:xime_media_jni>
               -cp ${CMAKE_CURRENT_BINARY_DIR}/java-lyrics xime.media.music.lyrics.LyricsDifferentialRun)
      set_tests_properties(LyricsMatchJava PROPERTIES FIXTURES_REQUIRED lyrics)
    endif()
    if(TARGET xime_media_jni)
      # Track matching against the original Java (a stand-in for the Room entity; full alphabet on Android only).
      set(matcher_tests ${PROJECT_SOURCE_DIR}/tests/java/matcher)
      add_test(NAME MatcherCompile COMMAND ${Java_JAVAC_EXECUTABLE} --release 17 -encoding utf-8
               -d ${CMAKE_CURRENT_BINARY_DIR}/java-matcher ${media_java}/music/service/TrackMatcher.java
               ${matcher_tests}/xime/media/entity/TrackEntity.java
               ${matcher_tests}/xime/media/music/service/OriginalTrackMatcher.java
               ${matcher_tests}/xime/media/music/service/MatcherDifferentialRun.java)
      set_tests_properties(MatcherCompile PROPERTIES FIXTURES_SETUP matcher)
      add_test(NAME MatcherMatchesJava COMMAND ${Java_JAVA_EXECUTABLE}
               -Djava.library.path=$<TARGET_FILE_DIR:xime_media_jni> -cp ${CMAKE_CURRENT_BINARY_DIR}/java-matcher
               xime.media.music.service.MatcherDifferentialRun)
      set_tests_properties(MatcherMatchesJava PROPERTIES FIXTURES_REQUIRED matcher)
    endif()
    if(TARGET xime_media_jni)
      set(swipe_tests ${PROJECT_SOURCE_DIR}/tests/java/swipe/xime/media/ui)
      add_test(NAME SwipeCompile COMMAND ${Java_JAVAC_EXECUTABLE} --release 17 -d ${CMAKE_CURRENT_BINARY_DIR}/java-swipe
               ${media_java}/ui/PlayerSwipePolicy.java ${swipe_tests}/OriginalSwipePolicy.java
               ${swipe_tests}/SwipeDifferentialRun.java)
      set_tests_properties(SwipeCompile PROPERTIES FIXTURES_SETUP swipe)
      add_test(NAME SwipeMatchesJava COMMAND ${Java_JAVA_EXECUTABLE} -Djava.library.path=$<TARGET_FILE_DIR:xime_media_jni>
               -cp ${CMAKE_CURRENT_BINARY_DIR}/java-swipe xime.media.ui.SwipeDifferentialRun)
      set_tests_properties(SwipeMatchesJava PROPERTIES FIXTURES_REQUIRED swipe)
    endif()
    if(TARGET xime_media_jni)
      set(rank_tests ${PROJECT_SOURCE_DIR}/tests/java/rank/xime/media/music/lyrics)
      add_test(NAME RankCompile COMMAND ${Java_JAVAC_EXECUTABLE} --release 17 -encoding utf-8
               -d ${CMAKE_CURRENT_BINARY_DIR}/java-rank ${media_java}/music/lyrics/LyricsMatching.java
               ${rank_tests}/OriginalLyricsMatching.java ${rank_tests}/RankDifferentialRun.java)
      set_tests_properties(RankCompile PROPERTIES FIXTURES_SETUP rank)
      add_test(NAME RankMatchesJava COMMAND ${Java_JAVA_EXECUTABLE} -Djava.library.path=$<TARGET_FILE_DIR:xime_media_jni>
               -cp ${CMAKE_CURRENT_BINARY_DIR}/java-rank xime.media.music.lyrics.RankDifferentialRun)
      set_tests_properties(RankMatchesJava PROPERTIES FIXTURES_REQUIRED rank)
    endif()
    if(TARGET xime_media_jni)
      set(id3_tests ${PROJECT_SOURCE_DIR}/tests/java/id3/xime/media/music/lyrics)
      add_test(NAME Id3Compile COMMAND ${Java_JAVAC_EXECUTABLE} --release 17 -encoding utf-8
               -d ${CMAKE_CURRENT_BINARY_DIR}/java-id3 ${media_java}/music/lyrics/EmbeddedLyrics.java
               ${id3_tests}/OriginalEmbeddedLyrics.java ${id3_tests}/Id3DifferentialRun.java)
      set_tests_properties(Id3Compile PROPERTIES FIXTURES_SETUP id3)
      add_test(NAME Id3MatchesJava COMMAND ${Java_JAVA_EXECUTABLE} -Djava.library.path=$<TARGET_FILE_DIR:xime_media_jni>
               -cp ${CMAKE_CURRENT_BINARY_DIR}/java-id3 xime.media.music.lyrics.Id3DifferentialRun
               ${CMAKE_CURRENT_BINARY_DIR}/java-id3)
      set_tests_properties(Id3MatchesJava PROPERTIES FIXTURES_REQUIRED id3)
    endif()
    if(TARGET xime_graphics_jni)
      add_test(NAME JniGraphics COMMAND ${Java_JAVA_EXECUTABLE}
               "-Djava.library.path=$<TARGET_FILE_DIR:xime_graphics_jni>:$<TARGET_FILE_DIR:xime_test_egl>"
               -cp ${CMAKE_CURRENT_BINARY_DIR}/java XimeGraphicsJniTest)
      set_tests_properties(JniGraphics PROPERTIES FIXTURES_REQUIRED java SKIP_RETURN_CODE 77)
    endif()
  endif()
endif()
