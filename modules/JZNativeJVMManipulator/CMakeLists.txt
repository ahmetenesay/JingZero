cmake_minimum_required(VERSION 3.16)

project(JZ_Native_JVM_Manipulator_Builder LANGUAGES NONE)

if(BUILDING_SUBPROJECT)
    enable_language(CXX)

    set(CMAKE_CXX_STANDARD 20)
    set(CMAKE_CXX_STANDARD_REQUIRED ON)
    set(CMAKE_CXX_EXTENSIONS OFF)

    find_package(JNI REQUIRED)

    add_library(JZ_Native_JVM_Manipulator SHARED
        ${CMAKE_CURRENT_SOURCE_DIR}/src/JZ_Native_JVM_Manipulator.cpp
    )

    target_include_directories(JZ_Native_JVM_Manipulator PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
    )

    if(TARGET JNI::JNI)
        target_link_libraries(JZ_Native_JVM_Manipulator PRIVATE JNI::JNI)
    else()
        target_include_directories(JZ_Native_JVM_Manipulator PRIVATE ${JNI_INCLUDE_DIRS})
        target_link_libraries(JZ_Native_JVM_Manipulator PRIVATE ${JNI_LIBRARIES})
    endif()

    set_target_properties(JZ_Native_JVM_Manipulator PROPERTIES
        OUTPUT_NAME "JZ_Native_JVM_Manipulator-${TARGET_OS}-${TARGET_ARCH}"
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
    message(FATAL_ERROR "clang-cl bulunamadi! PATH degiskenini veya LLVM kurulumunu kontrol edin.")
endif()

if(NOT CLANG_CXX_COMPILER)
    message(FATAL_ERROR "clang++ bulunamadi! PATH degiskenini veya LLVM kurulumunu kontrol edin.")
endif()

message(STATUS "Kullanilan Clang-CL : ${CLANG_CL_COMPILER}")
message(STATUS "Kullanilan Clang++  : ${CLANG_CXX_COMPILER}")
if(LLD_LINKER)
    message(STATUS "Kullanilan LLD-Link : ${LLD_LINKER}")
endif()

ExternalProject_Add(build_linux_x64
    SOURCE_DIR        "${CMAKE_CURRENT_SOURCE_DIR}"
    BINARY_DIR        "${CMAKE_BINARY_DIR}/subbuilds/linux-x64"
    CMAKE_ARGS
        -DBUILDING_SUBPROJECT=ON
        -DTARGET_OS=linux
        -DTARGET_ARCH=x64
        -DDIST_DIR=${DIST_OUTPUT_DIR}
        -DCMAKE_BUILD_TYPE=Release
        -DCMAKE_CXX_COMPILER=${CLANG_CXX_COMPILER}
        -DCMAKE_CXX_FLAGS=--target=x86_64-linux-gnu
    INSTALL_COMMAND   ""
)

ExternalProject_Add(build_linux_arm64
    SOURCE_DIR        "${CMAKE_CURRENT_SOURCE_DIR}"
    BINARY_DIR        "${CMAKE_BINARY_DIR}/subbuilds/linux-arm64"
    CMAKE_ARGS
        -DBUILDING_SUBPROJECT=ON
        -DTARGET_OS=linux
        -DTARGET_ARCH=arm64
        -DDIST_DIR=${DIST_OUTPUT_DIR}
        -DCMAKE_BUILD_TYPE=Release
        -DCMAKE_SYSTEM_NAME=Linux
        -DCMAKE_SYSTEM_PROCESSOR=aarch64
        -DCMAKE_CXX_COMPILER=${CLANG_CXX_COMPILER}
        -DCMAKE_CXX_FLAGS=--target=aarch64-linux-gnu
    INSTALL_COMMAND   ""
)

ExternalProject_Add(build_win_x64
    SOURCE_DIR        "${CMAKE_CURRENT_SOURCE_DIR}"
    BINARY_DIR        "${CMAKE_BINARY_DIR}/subbuilds/win-x64"
    CMAKE_ARGS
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
    INSTALL_COMMAND   ""
)

ExternalProject_Add(build_win_arm64
    SOURCE_DIR        "${CMAKE_CURRENT_SOURCE_DIR}"
    BINARY_DIR        "${CMAKE_BINARY_DIR}/subbuilds/win-arm64"
    CMAKE_ARGS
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
    INSTALL_COMMAND   ""
)

add_custom_target(all_platforms ALL
    DEPENDS
        build_linux_x64
        build_linux_arm64
        build_win_x64
        build_win_arm64
)