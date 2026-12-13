cmake_minimum_required(VERSION 3.22.1)
project(soleil_core LANGUAGES C CXX)

set(THIRD_PARTY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../third_party")
set(MUSASHI_DIR "${THIRD_PARTY_DIR}/musashi")
set(Z80_DIR "${THIRD_PARTY_DIR}/z80")
set(YMFM_DIR "${THIRD_PARTY_DIR}/ymfm")

if(NOT EXISTS "${MUSASHI_DIR}/m68kops.c")
    message(FATAL_ERROR "No se encontro third_party/musashi/m68kops.c.")
endif()
if(NOT EXISTS "${Z80_DIR}/z80.c")
    message(FATAL_ERROR "No se encontro third_party/z80/z80.c.")
endif()
if(NOT EXISTS "${YMFM_DIR}/src/ymfm_opn.cpp")
    message(FATAL_ERROR "No se encontro third_party/ymfm/src/ymfm_opn.cpp.")
endif()

# 1) Nucleo Motorola 68000 (Musashi - MIT)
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
target_compile_options(musashi PRIVATE -O3 -DNDEBUG -flto=thin -fvisibility=hidden -ffunction-sections -fdata-sections -Wno-everything)

# 2) Nucleo Zilog Z80 (superzazu/z80 - MIT)
add_library(z80_core STATIC
    "${Z80_DIR}/z80.c"
)
target_include_directories(z80_core PUBLIC "${Z80_DIR}")
target_compile_options(z80_core PRIVATE -O3 -DNDEBUG -flto=thin -fvisibility=hidden -ffunction-sections -fdata-sections -Wno-everything)

# 3) Sintetizador FM Yamaha YM2612 (aaronsgiles/ymfm - BSD-3-Clause)
set(YMFM_SOURCES
    "${YMFM_DIR}/src/ymfm_opn.cpp"
    "${YMFM_DIR}/src/ymfm_adpcm.cpp"
    "${YMFM_DIR}/src/ymfm_ssg.cpp"
)
if(EXISTS "${YMFM_DIR}/src/ymfm_misc.cpp")
    list(APPEND YMFM_SOURCES "${YMFM_DIR}/src/ymfm_misc.cpp")
endif()

add_library(ymfm_core STATIC ${YMFM_SOURCES})
target_compile_features(ymfm_core PUBLIC cxx_std_17)
target_include_directories(ymfm_core PUBLIC "${YMFM_DIR}/src")
target_compile_options(ymfm_core PRIVATE -O3 -DNDEBUG -flto=thin -fvisibility=hidden -ffunction-sections -fdata-sections -Wno-everything)

# 4) Motor principal Soleil Recomp
add_library(soleil_core STATIC
    src/aspect_ratio.cpp
    src/rom.cpp
    src/memory_bus.cpp
    src/vdp.cpp
    src/psg.cpp
    src/audio.cpp
    src/cpu_68k.cpp
    src/achievements.cpp
    src/engine.cpp
)

target_compile_features(soleil_core PUBLIC cxx_std_20)
target_compile_options(soleil_core PRIVATE -O3 -DNDEBUG -flto=thin -fvisibility=hidden -ffunction-sections -fdata-sections)

target_include_directories(soleil_core PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_link_libraries(soleil_core PRIVATE musashi z80_core ymfm_core m)
