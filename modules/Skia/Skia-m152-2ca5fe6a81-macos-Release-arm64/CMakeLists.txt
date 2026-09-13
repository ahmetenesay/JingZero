cmake_minimum_required(VERSION 3.15)
project(SkiaJavaBridge C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if (EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/skia_headers")
    set(SKIA_SRC_DIR "${CMAKE_CURRENT_SOURCE_DIR}/skia_headers")
else()
    set(SKIA_SRC_DIR "${CMAKE_CURRENT_SOURCE_DIR}")
endif()

add_compile_options(-fPIC)

file(GLOB_RECURSE WRAPPER_SOURCES "src/*.cpp")

include_directories(
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
    "${SKIA_SRC_DIR}"
    "${SKIA_SRC_DIR}/include"
)

add_library(skia_java_bridge SHARED ${WRAPPER_SOURCES})

file(GLOB SKIA_LIBS "${CMAKE_CURRENT_SOURCE_DIR}/out/Release-macos-*/*.a")

find_library(COREFOUNDATION CoreFoundation REQUIRED)
find_library(COREGRAPHICS CoreGraphics REQUIRED)
find_library(CORETEXT CoreText REQUIRED)
find_library(METAL Metal REQUIRED)
find_library(SECURITY Security REQUIRED)
find_library(CORESERVICES CoreServices REQUIRED)
find_library(IMAGEIO ImageIO REQUIRED)
find_library(IOKIT IOKit REQUIRED)
find_library(IOSURFACE IOSurface REQUIRED)
find_library(APPKIT AppKit REQUIRED)
find_library(QUARTZCORE QuartzCore REQUIRED)

target_link_options(skia_java_bridge PRIVATE -Wl,-undefined,dynamic_lookup)

target_link_libraries(skia_java_bridge PRIVATE 
    ${SKIA_LIBS} 
    ${COREFOUNDATION} 
    ${COREGRAPHICS} 
    ${CORETEXT} 
    ${METAL} 
    ${SECURITY} 
    ${CORESERVICES} 
    ${IMAGEIO} 
    ${IOKIT} 
    ${IOSURFACE} 
    ${APPKIT} 
    ${QUARTZCORE}
    pthread 
    dl
)

set_target_properties(skia_java_bridge PROPERTIES 
    LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/lib"
    OUTPUT_NAME "skia_java_bridge"
)