cmake_minimum_required(VERSION 3.22.1)
project(karin_llm CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp is fetched by scripts/fetch-native.sh into native/llama (pinned commit).
# When it is absent we still build a stub so the APK links and the UI can report a clear
# error instead of crashing at class-load time (see KNOWN_ISSUES KI-01).
# engine-llm/src/main/cpp → four levels up is the repository root.
set(LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../native/llama")
get_filename_component(LLAMA_DIR "${LLAMA_DIR}" ABSOLUTE)

if(EXISTS "${LLAMA_DIR}/CMakeLists.txt")
    message(STATUS "karin_llm: building against llama.cpp at ${LLAMA_DIR}")
    set(GGML_NATIVE        OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP        ON  CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS  OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    add_subdirectory("${LLAMA_DIR}" build-llama)
    set(KARIN_LLAMA_REAL ON)
else()
    message(WARNING "karin_llm: llama.cpp not found at ${LLAMA_DIR} — building stub. Run scripts/fetch-native.sh")
    set(KARIN_LLAMA_REAL OFF)
endif()

add_library(karin_llm SHARED jni_bridge.cpp embed_bridge.cpp)
target_compile_definitions(karin_llm PRIVATE KARIN_LLAMA_REAL=$<BOOL:${KARIN_LLAMA_REAL}>)
target_compile_options(karin_llm PRIVATE -O2 -fexceptions -frtti)
target_link_libraries(karin_llm PRIVATE android log)
if(KARIN_LLAMA_REAL)
    # ggml's backend registry is populated by static initialisers, so the static archives must be
    # linked whole or the CPU backend silently disappears at runtime.
    target_link_libraries(karin_llm PRIVATE
        -Wl,--whole-archive llama ggml ggml-base ggml-cpu -Wl,--no-whole-archive)
endif()
target_link_libraries(karin_llm PRIVATE log)
