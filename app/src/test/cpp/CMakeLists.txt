cmake_minimum_required(VERSION 3.22)
project(AudioStudioHostTests LANGUAGES CXX)

enable_testing()
find_package(Threads REQUIRED)
option(STUDIO_SANITIZE "Instrument the host tests with ASan and UBSan" OFF)

# Only the Oboe headers are used by the queue tests. A regular Android build
# extracts them from the exact Prefab dependency pinned by app/build.gradle.kts.
if(DEFINED ENV{GRADLE_USER_HOME})
    set(gradle_home "$ENV{GRADLE_USER_HOME}")
else()
    set(gradle_home "$ENV{HOME}/.gradle")
endif()
file(GLOB oboe_dirs LIST_DIRECTORIES true
    "${gradle_home}/caches/*/transforms/*/transformed/oboe-1.9.3/prefab/modules/oboe/include"
    "${gradle_home}/caches/transforms-*/*/transformed/oboe-1.9.3/prefab/modules/oboe/include")
find_path(OBOE_INCLUDE_DIR oboe/Oboe.h HINTS ${oboe_dirs}
    DOC "Include directory containing oboe/Oboe.h")
if(NOT EXISTS "${OBOE_INCLUDE_DIR}/oboe/Oboe.h")
    message(FATAL_ERROR "Build :app:assembleDebug first or pass -DOBOE_INCLUDE_DIR=/path/to/oboe/include")
endif()

file(GLOB checks CONFIGURE_DEPENDS "*Test.cpp")
foreach(source IN LISTS checks)
    get_filename_component(name "${source}" NAME_WE)
    add_executable(${name} "${source}")
    target_compile_features(${name} PRIVATE cxx_std_17)
    target_include_directories(${name} PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../main/cpp")
    target_include_directories(${name} SYSTEM PRIVATE "${OBOE_INCLUDE_DIR}")
    target_link_libraries(${name} PRIVATE Threads::Threads)
    # Checks use assert() and must also run in release configurations.
    if(MSVC)
        target_compile_options(${name} PRIVATE /UNDEBUG)
    else()
        target_compile_options(${name} PRIVATE -UNDEBUG)
    endif()
    if(STUDIO_SANITIZE)
        target_compile_options(${name} PRIVATE -fsanitize=address,undefined
            -fno-sanitize-recover=all -fno-omit-frame-pointer)
        target_link_options(${name} PRIVATE -fsanitize=address,undefined)
    endif()
    add_test(NAME ${name} COMMAND ${name})
endforeach()
