cmake_minimum_required(VERSION 3.16)

project(JZ_Native_JVM_Manipulator_Builder LANGUAGES NONE)

if(BUILDING_SUBPROJECT)
    enable_language(CXX)

    # === Compiler enforcement: Clang/LLVM only ===
    if(CMAKE_CXX_COMPILER_ID STREQUAL "MSVC")
        message(FATAL_ERROR "MSVC compiler not allowed. Only Clang/LLVM is accepted.")
    endif()
    if(CMAKE_CXX_COMPILER_ID STREQUAL "GNU")
        message(FATAL_ERROR "GCC compiler not allowed. Only Clang/LLVM is accepted.")
    endif()
    if(NOT CMAKE_CXX_COMPILER_ID STREQUAL "Clang" AND NOT CMAKE_CXX_COMPILER_ID STREQUAL "AppleClang")
        message(FATAL_ERROR "Unsupported compiler: ${CMAKE_CXX_COMPILER_ID}. Only Clang/LLVM is accepted.")
    endif()

    set(CMAKE_CXX_STANDARD 20)
    set(CMAKE_CXX_STANDARD_REQUIRED ON)
    set(CMAKE_CXX_EXTENSIONS OFF)

    # === JNI headers (platform-specific manual path) ===
    # Windows uses JDK 25, WSL uses OpenJDK 25.
    # Paths are passed from ExternalProject_Add via CMake variables.
    # If not set, fall back to default paths for direct builds.
    if(NOT JDK_INCLUDE_DIR)
        if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
            set(JDK_INCLUDE_DIR "/usr/lib/jvm/java-25-openjdk-amd64/include")
        elseif(CMAKE_SYSTEM_NAME STREQUAL "Darwin")
            set(JDK_INCLUDE_DIR "/Library/Java/JavaVirtualMachines/jdk-25.jdk/Contents/Home/include")
        else()
            set(JDK_INCLUDE_DIR "C:/Program Files/Java/jdk-25/include")
        endif()
    endif()

    if(NOT JDK_PLATFORM_DIR)
        if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
            set(JDK_PLATFORM_DIR "/usr/lib/jvm/java-25-openjdk-amd64/include/linux")
        elseif(CMAKE_SYSTEM_NAME STREQUAL "Darwin")
            set(JDK_PLATFORM_DIR "/Library/Java/JavaVirtualMachines/jdk-25.jdk/Contents/Home/include/darwin")
        else()
            set(JDK_PLATFORM_DIR "C:/Program Files/Java/jdk-25/include/win32")
        endif()
    endif()

    add_library(JZ_Native_JVM_Manipulator SHARED
        ${CMAKE_CURRENT_SOURCE_DIR}/src/main/cpp/JZ_Native_JVM_Manipulator.cpp
    )

    target_include_directories(JZ_Native_JVM_Manipulator PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
        ${JDK_INCLUDE_DIR}
        ${JDK_PLATFORM_DIR}
    )

    # === TBB dependency (mandatory) ===
    # TBB is a core, required dependency of this module.
    # At build time: use Intel oneAPI headers and import libraries.
    # At runtime: TbbLoader extracts TBB natives to Minecraft's natives folder.
    # The import libraries (.lib/.so/.dylib) are only for linking; the actual DLLs/SOs/Dylibs
    # are loaded at runtime by TbbLoader from the natives/tbb/ folder.

    if(NOT TBB_INCLUDE_DIR)
        if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
            set(TBB_INCLUDE_DIR "/opt/intel/oneapi/tbb/2023.2/include")
        elseif(CMAKE_SYSTEM_NAME STREQUAL "Darwin")
            set(TBB_INCLUDE_DIR "/opt/intel/oneapi/tbb/2023.2/include")
        else()
            set(TBB_INCLUDE_DIR "C:/Program Files (x86)/Intel/oneAPI/tbb/2022.3/include")
        endif()
    endif()

    if(NOT TBB_LIB_DIR)
        if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
            set(TBB_LIB_DIR "/opt/intel/oneapi/tbb/2023.2/lib")
        elseif(CMAKE_SYSTEM_NAME STREQUAL "Darwin")
            set(TBB_LIB_DIR "/opt/intel/oneapi/tbb/2023.2/lib")
        else()
            set(TBB_LIB_DIR "C:/Program Files (x86)/Intel/oneAPI/tbb/2022.3/lib")
        endif()
    endif()

    target_include_directories(JZ_Native_JVM_Manipulator PRIVATE ${TBB_INCLUDE_DIR})
    target_link_directories(JZ_Native_JVM_Manipulator PRIVATE ${TBB_LIB_DIR})
    target_link_libraries(JZ_Native_JVM_Manipulator PRIVATE tbb tbbmalloc)

    set_target_properties(JZ_Native_JVM_Manipulator PROPERTIES
        OUTPUT_NAME "jz_jvm_manipulator-${TARGET_OS}-${TARGET_ARCH}"
        RUNTIME_OUTPUT_DIRECTORY "${DIST_DIR}"
        LIBRARY_OUTPUT_DIRECTORY "${DIST_DIR}"
        ARCHIVE_OUTPUT_DIRECTORY "${DIST_DIR}"
        PREFIX ""
    )

    return()
endif()

include(ExternalProject)

set(DIST_OUTPUT_DIR "${CMAKE_CURRENT_SOURCE_DIR}/dist")
file(MAKE_DIRECTORY "${DIST_OUTPUT_DIR}")

find_program(CLANG_CL_COMPILER NAMES clang-cl)
find_program(CLANG_CXX_COMPILER NAMES clang++)
find_program(LLD_LINKER NAMES lld-link)

if(WIN32)
    if(NOT CLANG_CL_COMPILER)
        file(GLOB FALLBACK_CLANG_CL_PATHS
            "C:/Program Files/LLVM/bin/clang-cl.exe"
            "C:/Program Files/LLVM/*/bin/clang-cl.exe"
            "C:/Program Files (x86)/LLVM/bin/clang-cl.exe"
            "C:/Program Files (x86)/LLVM/*/bin/clang-cl.exe"
        )
        if(FALLBACK_CLANG_CL_PATHS)
            list(GET FALLBACK_CLANG_CL_PATHS 0 CLANG_CL_COMPILER)
        endif()
    endif()

    if(CLANG_CL_COMPILER)
        get_filename_component(LLVM_BIN_DIR "${CLANG_CL_COMPILER}" DIRECTORY)
        if(NOT CLANG_CXX_COMPILER)
            find_program(CLANG_CXX_COMPILER NAMES clang++ PATHS "${LLVM_BIN_DIR}" NO_DEFAULT_PATH)
        endif()
        if(NOT LLD_LINKER)
            find_program(LLD_LINKER NAMES lld-link PATHS "${LLVM_BIN_DIR}" NO_DEFAULT_PATH)
        endif()
    endif()
endif()

if(NOT CLANG_CL_COMPILER)
    message(FATAL_ERROR "clang-cl not found! Check your PATH or LLVM installation.")
endif()

if(NOT CLANG_CXX_COMPILER)
    message(FATAL_ERROR "clang++ not found! Check your PATH or LLVM installation.")
endif()

message(STATUS "Using Clang-CL : ${CLANG_CL_COMPILER}")
message(STATUS "Using Clang++  : ${CLANG_CXX_COMPILER}")
if(LLD_LINKER)
    message(STATUS "Using LLD-Link : ${LLD_LINKER}")
endif()

# === Platform-specific paths for ExternalProject cross-compilation ===
set(LINUX_JDK_INCLUDE "/usr/lib/jvm/java-25-openjdk-amd64/include")
set(LINUX_JDK_PLATFORM "/usr/lib/jvm/java-25-openjdk-amd64/include/linux")
set(LINUX_TBB_INCLUDE "/opt/intel/oneapi/tbb/2023.2/include")
set(LINUX_TBB_LIB "/opt/intel/oneapi/tbb/2023.2/lib")

set(WIN_JDK_INCLUDE "C:/Program Files/Java/jdk-25/include")
set(WIN_JDK_PLATFORM "C:/Program Files/Java/jdk-25/include/win32")
set(WIN_TBB_INCLUDE "C:/Program Files (x86)/Intel/oneAPI/tbb/2022.3/include")
set(WIN_TBB_LIB "C:/Program Files (x86)/Intel/oneAPI/tbb/2022.3/lib")

# macOS paths — used when building on a Mac
set(MACOS_JDK_INCLUDE "/Library/Java/JavaVirtualMachines/jdk-25.jdk/Contents/Home/include")
set(MACOS_JDK_PLATFORM "/Library/Java/JavaVirtualMachines/jdk-25.jdk/Contents/Home/include/darwin")
set(MACOS_TBB_INCLUDE "/opt/intel/oneapi/tbb/2023.2/include")
set(MACOS_TBB_LIB "/opt/intel/oneapi/tbb/2023.2/lib")

# === Linux targets: Build inside WSL ===
# Cross-compilation from Windows to Linux requires Linux runtime libraries (glibc, libstdc++).
# Instead, we build directly inside WSL where all dependencies are available.
# To build Linux targets, run these commands in WSL:
#   cd /mnt/c/Users/aziml/my_projects/JingZero/modules/JZNativeJVMManipulator
#   cmake -S . -B build/linux-x64 -G Ninja -DBUILDING_SUBPROJECT=ON -DTARGET_OS=linux -DTARGET_ARCH=x64 -DDIST_DIR=dist -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_COMPILER=clang++
#   cmake --build build/linux-x64

# Placeholder targets that print instructions instead of failing
add_custom_target(build_linux_x64
    COMMAND echo "To build Linux x64 target, run in WSL:"
    COMMAND echo "  cd /mnt/c/Users/aziml/my_projects/JingZero/modules/JZNativeJVMManipulator"
    COMMAND echo "  cmake -S . -B build/linux-x64 -G Ninja -DBUILDING_SUBPROJECT=ON -DTARGET_OS=linux -DTARGET_ARCH=x64 -DDIST_DIR=dist -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_COMPILER=clang++"
    COMMAND echo "  cmake --build build/linux-x64"
    COMMENT "Linux x64 target requires WSL environment"
)

add_custom_target(build_linux_arm64
    COMMAND echo "To build Linux arm64 target, run in WSL:"
    COMMAND echo "  cd /mnt/c/Users/aziml/my_projects/JingZero/modules/JZNativeJVMManipulator"
    COMMAND echo "  cmake -S . -B build/linux-arm64 -G Ninja -DBUILDING_SUBPROJECT=ON -DTARGET_OS=linux -DTARGET_ARCH=arm64 -DDIST_DIR=dist -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_COMPILER=clang++"
    COMMAND echo "  cmake --build build/linux-arm64"
    COMMENT "Linux arm64 target requires WSL environment"
)

# === macOS targets: Build on a Mac ===
# Cross-compilation from Windows to macOS is impossible without macOS SDK.
# To build macOS targets, run these commands on a Mac with Xcode Command Line Tools:
#   cd /path/to/JingZero/modules/JZNativeJVMManipulator
#   cmake -S . -B build/macos-x64 -G Ninja -DBUILDING_SUBPROJECT=ON -DTARGET_OS=macos -DTARGET_ARCH=x64 -DDIST_DIR=dist -DCMAKE_BUILD_TYPE=Release
#   cmake --build build/macos-x64
#   cmake -S . -B build/macos-arm64 -G Ninja -DBUILDING_SUBPROJECT=ON -DTARGET_OS=macos -DTARGET_ARCH=arm64 -DDIST_DIR=dist -DCMAKE_BUILD_TYPE=Release
#   cmake --build build/macos-arm64

add_custom_target(build_macos_x64
    COMMAND echo "To build macOS x64 target, run on a Mac:"
    COMMAND echo "  cd /path/to/JingZero/modules/JZNativeJVMManipulator"
    COMMAND echo "  cmake -S . -B build/macos-x64 -G Ninja -DBUILDING_SUBPROJECT=ON -DTARGET_OS=macos -DTARGET_ARCH=x64 -DDIST_DIR=dist -DCMAKE_BUILD_TYPE=Release"
    COMMAND echo "  cmake --build build/macos-x64"
    COMMENT "macOS x64 target requires macOS environment"
)

add_custom_target(build_macos_arm64
    COMMAND echo "To build macOS arm64 target, run on a Mac:"
    COMMAND echo "  cd /path/to/JingZero/modules/JZNativeJVMManipulator"
    COMMAND echo "  cmake -S . -B build/macos-arm64 -G Ninja -DBUILDING_SUBPROJECT=ON -DTARGET_OS=macos -DTARGET_ARCH=arm64 -DDIST_DIR=dist -DCMAKE_BUILD_TYPE=Release"
    COMMAND echo "  cmake --build build/macos-arm64"
    COMMENT "macOS arm64 target requires macOS environment"
)

ExternalProject_Add(build_win_x64
    SOURCE_DIR        "${CMAKE_CURRENT_SOURCE_DIR}"
    BINARY_DIR        "${CMAKE_BINARY_DIR}/subbuilds/win-x64"
    CMAKE_ARGS
        -G "Ninja"
        -DBUILDING_SUBPROJECT=ON
        -DTARGET_OS=windows
        -DTARGET_ARCH=x64
        -DDIST_DIR=${DIST_OUTPUT_DIR}
        -DCMAKE_BUILD_TYPE=Release
        -DCMAKE_SYSTEM_NAME=Windows
        -DCMAKE_SYSTEM_PROCESSOR=x86_64
        -DCMAKE_CXX_COMPILER=${CLANG_CL_COMPILER}
        $<$<BOOL:${LLD_LINKER}>:-DCMAKE_LINKER=${LLD_LINKER}>
        -DCMAKE_CXX_FLAGS=--target=x86_64-pc-windows-msvc
        -DJDK_INCLUDE_DIR=${WIN_JDK_INCLUDE}
        -DJDK_PLATFORM_DIR=${WIN_JDK_PLATFORM}
        -DTBB_INCLUDE_DIR=${WIN_TBB_INCLUDE}
        -DTBB_LIB_DIR=${WIN_TBB_LIB}
    INSTALL_COMMAND   ""
)

# Windows arm64: TBB 2021.3+ supports ARM64, but prebuilt .lib files are not shipped.
# Build TBB from source for arm64 first, then update WIN_TBB_LIB path accordingly.
# See: https://github.com/oneapi-src/oneTBB/wiki/Build-for-Windows-ARM64
ExternalProject_Add(build_win_arm64
    SOURCE_DIR        "${CMAKE_CURRENT_SOURCE_DIR}"
    BINARY_DIR        "${CMAKE_BINARY_DIR}/subbuilds/win-arm64"
    CMAKE_ARGS
        -G "Ninja"
        -DBUILDING_SUBPROJECT=ON
        -DTARGET_OS=windows
        -DTARGET_ARCH=arm64
        -DDIST_DIR=${DIST_OUTPUT_DIR}
        -DCMAKE_BUILD_TYPE=Release
        -DCMAKE_SYSTEM_NAME=Windows
        -DCMAKE_SYSTEM_PROCESSOR=arm64
        -DCMAKE_CXX_COMPILER=${CLANG_CL_COMPILER}
        $<$<BOOL:${LLD_LINKER}>:-DCMAKE_LINKER=${LLD_LINKER}>
        -DCMAKE_CXX_FLAGS=--target=aarch64-pc-windows-msvc
        -DJDK_INCLUDE_DIR=${WIN_JDK_INCLUDE}
        -DJDK_PLATFORM_DIR=${WIN_JDK_PLATFORM}
        -DTBB_INCLUDE_DIR=${WIN_TBB_INCLUDE}
        -DTBB_LIB_DIR=${WIN_TBB_LIB}
    INSTALL_COMMAND   ""
)

# Build all Windows targets automatically; Linux targets must be built manually in WSL
add_custom_target(all_platforms ALL
    DEPENDS
        build_win_x64
        build_win_arm64
)