# The CPU blur behind Glass and Crystal panels. Needs neither graphics nor xime_core.
add_library(xime_blur_c SHARED src/StackBlur.cpp src/CApi.cpp)
add_library(XIME::BlurC ALIAS xime_blur_c)
target_include_directories(xime_blur_c PUBLIC include ${XIME_C_API})
target_compile_definitions(xime_blur_c PRIVATE XIME_BLUR_BUILD)
# It runs every frame, so debug builds optimize it too.
target_compile_options(xime_blur_c PRIVATE $<$<NOT:$<CXX_COMPILER_ID:MSVC>>:-O3>)
xime_export_c_abi_only(xime_blur_c)

if(XIME_TESTS)
  add_executable(test_blur ${PROJECT_SOURCE_DIR}/tests/test_blur.c)
  target_link_libraries(test_blur PRIVATE xime_blur_c)
  add_test(NAME BlurCABI COMMAND test_blur)
endif()
