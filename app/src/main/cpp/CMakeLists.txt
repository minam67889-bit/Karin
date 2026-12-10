cmake_minimum_required(VERSION 3.22)
project(karin_tdjson CXX)

# libtdjson.so is produced by .github/workflows/tdlib.yml and restored into native/tdlib/prebuilt.
# When it is missing the module still builds — as a stub that reports available=false — so the main
# APK never depends on a 30-minute native build having succeeded.
set(TDLIB_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../native/tdlib")
set(TDLIB_PREBUILT "${TDLIB_ROOT}/prebuilt/${CMAKE_ANDROID_ARCH_ABI}/libtdjson.so")

if(EXISTS "${TDLIB_PREBUILT}")
    message(STATUS "karin_tdjson: linking the real TDLib from ${TDLIB_PREBUILT}")
    add_library(karin_tdjson SHARED td_json_jni.cpp)
    add_library(tdjson SHARED IMPORTED)
    set_target_properties(tdjson PROPERTIES IMPORTED_LOCATION "${TDLIB_PREBUILT}")
    target_include_directories(karin_tdjson PRIVATE "${TDLIB_ROOT}/td/telegram")
    target_compile_definitions(karin_tdjson PRIVATE KARIN_TDLIB_REAL=1)
    target_compile_options(karin_tdjson PRIVATE -O2 -fexceptions -frtti)
    target_link_libraries(karin_tdjson tdjson log)
else()
    message(WARNING "karin_tdjson: libtdjson.so not found — building the stub. Run .github/workflows/tdlib.yml")
    add_library(karin_tdjson SHARED td_json_jni.cpp)
    target_compile_definitions(karin_tdjson PRIVATE KARIN_TDLIB_REAL=0)
    target_link_libraries(karin_tdjson log)
endif()
