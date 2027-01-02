cmake_minimum_required(VERSION 3.22.1)
project("za002_adas_native" LANGUAGES CXX)

add_library(
    za002_adas_native
    SHARED
    adas_native_jni.cpp
)

target_compile_features(za002_adas_native PRIVATE cxx_std_17)

target_compile_options(
    za002_adas_native
    PRIVATE
    -O3
    -fvisibility=hidden
    -fno-exceptions
    -fno-rtti
    -Wall
    -Wextra
)

find_library(log-lib log)

target_link_libraries(
    za002_adas_native
    ${log-lib}
)
