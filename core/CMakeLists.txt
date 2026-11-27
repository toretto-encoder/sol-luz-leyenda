cmake_minimum_required(VERSION 3.22.1)
project(soleil_core LANGUAGES C CXX)

set(MUSASHI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../third_party/musashi")

if(NOT EXISTS "${MUSASHI_DIR}/m68kops.c")
    message(FATAL_ERROR "No se encontro third_party/musashi/m68kops.c. Ejecuta primero el paso de preparacion de Musashi.")
endif()

set(MUSASHI_SOURCES
    "${MUSASHI_DIR}/m68kcpu.c"
    "${MUSASHI_DIR}/m68kops.c"
)

if(EXISTS "${MUSASHI_DIR}/softfloat/softfloat.c")
    list(APPEND MUSASHI_SOURCES "${MUSASHI_DIR}/softfloat/softfloat.c")
endif()

if(EXISTS "${MUSASHI_DIR}/softfloat/softfloat_fpsp.c")
    list(APPEND MUSASHI_SOURCES "${MUSASHI_DIR}/softfloat/softfloat_fpsp.c")
endif()

add_library(musashi STATIC ${MUSASHI_SOURCES})
target_include_directories(musashi PUBLIC "${MUSASHI_DIR}")
if(EXISTS "${MUSASHI_DIR}/softfloat")
    target_include_directories(musashi PRIVATE "${MUSASHI_DIR}/softfloat")
endif()
target_compile_options(musashi PRIVATE -O3 -Wno-everything)

add_library(soleil_core STATIC
    src/aspect_ratio.cpp
    src/rom.cpp
    src/memory_bus.cpp
    src/vdp.cpp
    src/cpu_68k.cpp
    src/engine.cpp
)

target_compile_features(soleil_core PUBLIC cxx_std_20)
target_compile_options(soleil_core PRIVATE -O3)

target_include_directories(soleil_core PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_link_libraries(soleil_core PRIVATE musashi m)
