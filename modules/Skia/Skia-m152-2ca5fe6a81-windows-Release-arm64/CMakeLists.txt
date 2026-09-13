cmake_minimum_required(VERSION 3.15)
project(SkiaJavaBridge C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if (WIN32)
    set(SKIA_SRC_DIR "C:/Users/aziml/source/repos/Skia/Skia-m152-2ca5fe6a81-windows-Release-arm64")
    add_compile_definitions(NOMINMAX WIN32_LEAN_AND_MEAN)
    set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
else()
    set(SKIA_SRC_DIR "/mnt/c/Users/aziml/source/repos/Skia/Skia-m152-2ca5fe6a81-windows-Release-arm64")
    add_compile_options(-fPIC)
endif()

file(GLOB_RECURSE WRAPPER_SOURCES "src/*.cpp")

include_directories(
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
    "${SKIA_SRC_DIR}"
    "${SKIA_SRC_DIR}/include"
)

add_library(skia_java_bridge SHARED ${WRAPPER_SOURCES})

if (WIN32)
    file(GLOB SKIA_LIBS "${SKIA_SRC_DIR}/out/Release-windows-*/*.lib")
    set(SYS_LIBS gdi32 user32 opengl32 d3d12 dxgi d3dcompiler windowscodecs usp10 fontsub winmm ole32 shell32 advapi32)
    target_link_libraries(skia_java_bridge PRIVATE ${SKIA_LIBS} ${SYS_LIBS})
    set_target_properties(skia_java_bridge PROPERTIES 
        RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/bin"
        LINK_FLAGS "/FORCE:MULTIPLE"
    )
elseif (APPLE)
    file(GLOB SKIA_LIBS "${SKIA_SRC_DIR}/out/Release-macos-*/*.a")
    find_library(COREFOUNDATION CoreFoundation REQUIRED)
    find_library(COREGRAPHICS CoreGraphics REQUIRED)
    find_library(CORETEXT CoreText REQUIRED)
    find_library(METAL Metal REQUIRED)
    target_link_libraries(skia_java_bridge PRIVATE -Wl,-all_load ${SKIA_LIBS} ${COREFOUNDATION} ${COREGRAPHICS} ${CORETEXT} ${METAL} pthread dl)
    set_target_properties(skia_java_bridge PROPERTIES LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/lib")
else()
    file(GLOB SKIA_LIBS "${SKIA_SRC_DIR}/out/Release-linux-*/*.a")
    target_link_libraries(skia_java_bridge PRIVATE -Wl,--allow-multiple-definition -Wl,--whole-archive ${SKIA_LIBS} -Wl,--no-whole-archive fontconfig GL EGL pthread dl m)
    set_target_properties(skia_java_bridge PROPERTIES LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/lib")
endif()
