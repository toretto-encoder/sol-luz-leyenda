cmake_minimum_required(VERSION 3.22.1)
project(soleil_core LANGUAGES CXX)

add_library(soleil_core STATIC
    src/aspect_ratio.cpp
    src/rom.cpp
    src/memory_bus.cpp
    src/vdp.cpp
    src/engine.cpp
)

target_compile_features(soleil_core PUBLIC cxx_std_20)

target_include_directories(soleil_core PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)
