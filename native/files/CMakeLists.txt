find_package(OpenSSL QUIET)
find_package(ZLIB QUIET)

if(OpenSSL_FOUND AND ZLIB_FOUND)
  add_library(xime_files_c SHARED
    src/Checksum.cpp
    src/SplitMerge.cpp
    src/ListExport.cpp
    src/Crypto.cpp
    src/CApi.cpp
  )
  target_include_directories(xime_files_c
    PUBLIC
      $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/include>
      $<BUILD_INTERFACE:${XIME_BINDINGS}/c/include>
  )
  target_compile_definitions(xime_files_c PRIVATE XIME_FILES_BUILD)
  target_link_libraries(xime_files_c PRIVATE OpenSSL::Crypto ZLIB::ZLIB)
  if(UNIX AND NOT APPLE)
    target_link_options(xime_files_c PRIVATE "-Wl,--version-script=${CMAKE_SOURCE_DIR}/xime.map")
  endif()
  if(WIN32)
    set_target_properties(xime_files_c PROPERTIES PREFIX "")
  endif()

  if(XIME_TESTS)
    add_executable(test_files ../tests/test_files.c)
    target_link_libraries(test_files PRIVATE xime_files_c)
    add_test(NAME FilesCABI COMMAND test_files)
  endif()
endif()
