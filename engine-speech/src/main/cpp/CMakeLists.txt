cmake_minimum_required(VERSION 3.22)
project(karin_whisper CXX)

# whisper.cpp is fetched by scripts/fetch-native.sh at a pinned commit. When it is absent the module
# still builds — as a stub that reports available = false — so a Kotlin-only build never needs it.
set(WHISPER_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../native/whisper.cpp")

if(EXISTS "${WHISPER_DIR}/CMakeLists.txt")
    message(STATUS "karin_whisper: building against whisper.cpp")
    set(WHISPER_BUILD_TESTS     OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_EXAMPLES  OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_SERVER    OFF CACHE BOOL "" FORCE)
    # Static on purpose: whisper.cpp bundles its own ggml, and a shared libggml.so from this module
    # would collide in the APK with the one llama.cpp already ships, as would a second libomp.so.
    set(BUILD_SHARED_LIBS       OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP             OFF CACHE BOOL "" FORCE)
    add_subdirectory("${WHISPER_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/whisper.cpp")

    add_library(karin_whisper SHARED whisper_jni.cpp)
    target_include_directories(karin_whisper PRIVATE "${WHISPER_DIR}/include" "${WHISPER_DIR}/ggml/include")
    target_compile_definitions(karin_whisper PRIVATE KARIN_WHISPER_REAL=1)
    target_compile_options(karin_whisper PRIVATE -O2 -fexceptions -frtti)
    target_link_libraries(karin_whisper whisper log)
else()
    message(WARNING "karin_whisper: whisper.cpp not found — building the stub. Run scripts/fetch-native.sh")
    add_library(karin_whisper SHARED whisper_jni.cpp)
    target_compile_definitions(karin_whisper PRIVATE KARIN_WHISPER_REAL=0)
    target_link_libraries(karin_whisper log)
endif()
