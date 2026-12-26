cmake_minimum_required(VERSION 3.22)
project(companion_llm CXX C)

# Build only the llama.cpp library, nothing else.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

include(FetchContent)
# Pinned to an exact commit so the build does not change under us.
FetchContent_Declare(
    llama
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG 358311e5fea241d3d7ab045218a7d758f88ca475
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(llama)

add_library(companion_llm SHARED llm_jni.cpp)
target_link_libraries(companion_llm llama log)
