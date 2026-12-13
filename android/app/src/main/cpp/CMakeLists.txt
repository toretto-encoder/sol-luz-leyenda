cmake_minimum_required(VERSION 3.22.1)
project(soleil_android LANGUAGES C CXX)

add_subdirectory(
    ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../core
    ${CMAKE_CURRENT_BINARY_DIR}/soleil_core
)

add_library(soleil_android SHARED
    jni_bridge.cpp
)

target_compile_features(soleil_android PRIVATE cxx_std_20)
target_compile_options(soleil_android PRIVATE -O3 -DNDEBUG -flto=thin -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(soleil_android PRIVATE -flto=thin -Wl,--gc-sections -Wl,--exclude-libs,ALL)

target_link_libraries(soleil_android
    PRIVATE
        soleil_core
        jnigraphics
        log
)
