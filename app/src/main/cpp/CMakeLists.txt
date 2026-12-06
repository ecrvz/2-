cmake_minimum_required(VERSION 3.22.1)
project(storeai LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF)

# llama.cpp must be checked out at app/src/main/cpp/llama.cpp (git submodule, PINNED to a known commit:
# libmtmd is under heavy development and its C API changes between releases).
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
add_subdirectory(llama.cpp ${CMAKE_BINARY_DIR}/llama)
# Vision encoder (Qwen2.5-VL / Gemma 3 projectors). If this target is not exposed by your pinned
# commit, configure with -DLLAMA_BUILD_TOOLS=ON instead and drop this line.
add_subdirectory(llama.cpp/tools/mtmd ${CMAKE_BINARY_DIR}/mtmd)

add_library(storeai SHARED llama_jni.cpp)
target_include_directories(storeai PRIVATE
    llama.cpp/include llama.cpp/ggml/include llama.cpp/tools/mtmd llama.cpp/common)
target_link_libraries(storeai PRIVATE mtmd llama ggml android log)
