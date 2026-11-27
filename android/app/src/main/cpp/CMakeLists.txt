cmake_minimum_required(VERSION 3.18)
project(ps5preklad C CXX)

# Zdrojáky Chiaki stiahne zostavovací skript do android/chiaki
set(CHIAKI_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../chiaki")

set(CHIAKI_ENABLE_TESTS OFF CACHE BOOL "" FORCE)
set(CHIAKI_ENABLE_CLI OFF CACHE BOOL "" FORCE)
set(CHIAKI_ENABLE_GUI OFF CACHE BOOL "" FORCE)
set(CHIAKI_ENABLE_ANDROID OFF CACHE BOOL "" FORCE)
set(CHIAKI_ENABLE_BOREALIS OFF CACHE BOOL "" FORCE)
set(CHIAKI_ENABLE_SETSU OFF CACHE STRING "" FORCE)
set(CHIAKI_ENABLE_STEAMDECK_NATIVE OFF CACHE STRING "" FORCE)
set(CHIAKI_ENABLE_FFMPEG_DECODER OFF CACHE STRING "" FORCE)
set(CHIAKI_ENABLE_PI_DECODER OFF CACHE STRING "" FORCE)
set(CHIAKI_LIB_ENABLE_OPUS OFF CACHE BOOL "" FORCE)
set(CHIAKI_LIB_ENABLE_MBEDTLS ON CACHE BOOL "" FORCE)
set(CHIAKI_LIB_MBEDTLS_EXTERNAL_PROJECT ON CACHE BOOL "" FORCE)
set(CHIAKI_GUI_ENABLE_SDL_GAMECONTROLLER OFF CACHE BOOL "" FORCE)
# Mbed TLS: bez testov a programov, varovania nie sú chyby
set(MBEDTLS_FATAL_WARNINGS OFF CACHE BOOL "" FORCE)
set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)

add_subdirectory(${CHIAKI_DIR} chiaki-build)

add_library(ps5bridge SHARED bridge.c video-decoder.c video-decoder.h)
# Musí sa zhodovať s knižnicou, inak má ChiakiSession inú veľkosť a aplikácia spadne.
target_compile_definitions(ps5bridge PRIVATE CHIAKI_LIB_ENABLE_MBEDTLS)
target_link_libraries(ps5bridge chiaki-lib log mediandk android)
