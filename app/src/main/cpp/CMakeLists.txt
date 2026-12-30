cmake_minimum_required(VERSION 3.22.1)

project(AudioStudio LANGUAGES CXX)

find_package(oboe REQUIRED CONFIG)

add_library(studio SHARED studio.cpp)

target_compile_features(studio PRIVATE cxx_std_17)

target_compile_options(studio PRIVATE
    -O3
    -ffp-contract=fast
    -fno-math-errno
    -ffunction-sections
    -fdata-sections
    -fvisibility=hidden
)

target_link_options(studio PRIVATE
    -Wl,--gc-sections
    -Wl,-z,max-page-size=16384
)

target_link_libraries(studio PRIVATE oboe::oboe android log)
