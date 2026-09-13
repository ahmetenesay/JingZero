cmake_minimum_required(VERSION 3.20)

project(ComputeSIMD
    VERSION 1.0.0
    DESCRIPTION "100% Pure CPU SIMD Mathematical, Spatial & Cryptographic Acceleration Engine"
    LANGUAGES C CXX
)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED OFF)
set(CMAKE_CXX_EXTENSIONS OFF)

if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

# Determine OS and Architecture string
string(TOLOWER "${CMAKE_SYSTEM_NAME}" CS_OS)
if(APPLE OR CMAKE_SYSTEM_NAME MATCHES "Darwin|MacOS")
    set(CS_OS "macos")
    list(APPEND CMAKE_PREFIX_PATH "/opt/homebrew" "/usr/local")
endif()

if(CMAKE_GENERATOR_PLATFORM)
    set(SYS_ARCH "${CMAKE_GENERATOR_PLATFORM}")
else()
    set(SYS_ARCH "${CMAKE_SYSTEM_PROCESSOR}")
endif()
if(CMAKE_CXX_COMPILER MATCHES "aarch64|arm64")
    set(SYS_ARCH "arm64")
endif()
string(TOLOWER "${SYS_ARCH}" CS_ARCH)

if(CS_ARCH MATCHES "amd64|x86_64|x64")
    set(CS_ARCH "x64")
elseif(CS_ARCH MATCHES "arm64|aarch64")
    set(CS_ARCH "arm64")
endif()

set(NATIVES_OUT_DIR "${CMAKE_SOURCE_DIR}/../../src/main/resources/natives/computesimd/${CS_OS}-${CS_ARCH}")

# Autodetect OpenVINO and oneTBB on Windows if installed
set(DEFAULT_OPENVINO_DIR "C:/Intel/openvino_toolkit_windows_2025.4.0.20398.8fdad55727d_x86_64")
set(DEFAULT_TBB_DIR "C:/Program Files (x86)/Intel/oneAPI/tbb/latest")

if(WIN32 AND CS_ARCH STREQUAL "x64")
    if(EXISTS "${DEFAULT_OPENVINO_DIR}/runtime/cmake")
        list(APPEND CMAKE_PREFIX_PATH "${DEFAULT_OPENVINO_DIR}/runtime/cmake")
    endif()
    if(EXISTS "${DEFAULT_TBB_DIR}/lib/cmake/tbb")
        list(APPEND CMAKE_PREFIX_PATH "${DEFAULT_TBB_DIR}/lib/cmake/tbb")
    endif()
endif()

set(SOURCES src/ComputeSIMD.cpp)
set(HEADERS include/ComputeSIMD.h)

add_library(computesimd SHARED ${SOURCES} ${HEADERS})

# Apple Accelerate Framework
if(APPLE)
    find_library(ACCELERATE_FRAMEWORK Accelerate)
    if(ACCELERATE_FRAMEWORK)
        target_link_libraries(computesimd PRIVATE ${ACCELERATE_FRAMEWORK})
        target_compile_definitions(computesimd PRIVATE USE_APPLE_ACCELERATE)
        message(STATUS "Apple Accelerate Framework linked.")
    endif()
endif()

# TBB and OpenVINO
find_package(TBB QUIET)
if((WIN32 OR APPLE) AND CS_ARCH MATCHES "arm64")
    if(NOT TBB_FOUND)
        set(TBB_FOUND FALSE)
    endif()
endif()
if(TBB_FOUND)
    target_link_libraries(computesimd PRIVATE TBB::tbb)
    target_compile_definitions(computesimd PRIVATE USE_TBB)
    message(STATUS "Intel TBB Found. Flow Graph Pipeline enabled.")
else()
    message(WARNING "Intel TBB not found. Falling back to standard OS Threads/Scalar execution.")
endif()

find_package(OpenVINO QUIET)
if((WIN32 OR APPLE) AND CS_ARCH MATCHES "arm64")
    set(OpenVINO_FOUND FALSE)
endif()
if(OpenVINO_FOUND)
    target_link_libraries(computesimd PRIVATE openvino::runtime)
    target_compile_definitions(computesimd PRIVATE USE_OPENVINO)
    message(STATUS "OpenVINO Found. AI Scheduler enabled.")
else()
    message(WARNING "OpenVINO not found. AI Scheduler will fallback to static CPU heuristics.")
endif()

set_target_properties(computesimd PROPERTIES
    PREFIX "lib"
    OUTPUT_NAME "computesimd"
    LIBRARY_OUTPUT_DIRECTORY "${NATIVES_OUT_DIR}"
    RUNTIME_OUTPUT_DIRECTORY "${NATIVES_OUT_DIR}"
)

target_include_directories(computesimd PUBLIC $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/include>)
target_compile_definitions(computesimd PRIVATE COMPUTESIMD_EXPORTS)

# Compiler Optimizations
if(MSVC)
    target_compile_options(computesimd PRIVATE /O2 /Oi /Ot /fp:fast /EHsc /MP /permissive-)
    if(CS_ARCH STREQUAL "x64")
        target_compile_options(computesimd PRIVATE /arch:AVX2)
    endif()
else()
    target_compile_options(computesimd PRIVATE -O3 -ffast-math -fvisibility=hidden -Wall -Wextra)
    if(CS_ARCH STREQUAL "x64")
        target_compile_options(computesimd PRIVATE -mavx2 -mfma)
    elseif(CS_ARCH STREQUAL "arm64")
        if(APPLE)
            target_compile_options(computesimd PRIVATE -mcpu=apple-m1)
        else()
            target_compile_options(computesimd PRIVATE -march=armv8-a+simd)
        endif()
    endif()
endif()

# =========================================================================
# AUTO-DEPLOYMENT: Copy Dependency DLLs into Resources
# =========================================================================
if(WIN32 AND CS_ARCH STREQUAL "x64")
    add_custom_command(TARGET computesimd POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E copy_directory
            "${DEFAULT_OPENVINO_DIR}/runtime/bin/intel64/Release"
            "${NATIVES_OUT_DIR}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
            "${DEFAULT_TBB_DIR}/bin/tbb12.dll"
            "${NATIVES_OUT_DIR}/tbb12.dll"
        COMMENT "Auto-deploying OpenVINO and oneTBB DLL dependencies to ${NATIVES_OUT_DIR}..."
    )
endif()

# =========================================================================
# CROSS-COMPILATION & AUTOMATION TARGETS
# =========================================================================

# Target to build Linux x86_64 via WSL
add_custom_target(build_linux_x64
    COMMAND C:/Windows/System32/wsl.exe bash -c "g++ -std=c++20 -O3 -mavx2 -mfma -DUSE_OPENVINO -DUSE_TBB -DCOMPUTESIMD_EXPORTS -fPIC -shared -I/mnt/c/Users/aziml/my_projects/JingZero/modules/ComputeSIMD/include -I/mnt/c/Intel/openvino_toolkit_windows_2025.4.0.20398.8fdad55727d_x86_64/runtime/include -I\"/mnt/c/Program Files (x86)/Intel/oneAPI/tbb/latest/include\" /mnt/c/Users/aziml/my_projects/JingZero/modules/ComputeSIMD/src/ComputeSIMD.cpp -L/mnt/c/Users/aziml/my_projects/JingZero/src/main/resources/natives/computesimd/linux-x64 -lopenvino -ltbb -o /mnt/c/Users/aziml/my_projects/JingZero/src/main/resources/natives/computesimd/linux-x64/libcomputesimd.so"
    COMMENT "Building Linux x86_64 via WSL..."
)

# Target to build Linux ARM64 via WSL
add_custom_target(build_linux_arm64
    COMMAND C:/Windows/System32/wsl.exe bash -c "aarch64-linux-gnu-g++ -std=c++20 -O3 -march=armv8-a+simd -DCOMPUTESIMD_EXPORTS -fPIC -shared -I/mnt/c/Users/aziml/my_projects/JingZero/modules/ComputeSIMD/include /mnt/c/Users/aziml/my_projects/JingZero/modules/ComputeSIMD/src/ComputeSIMD.cpp -o /mnt/c/Users/aziml/my_projects/JingZero/src/main/resources/natives/computesimd/linux-arm64/libcomputesimd.so"
    COMMENT "Building Linux ARM64 via WSL..."
)

# Jextract Custom Target (Regenerates Java Panama Bindings)
add_custom_target(generate_java_bindings
    COMMAND "C:/Program Files/Java/jextract-25/bin/jextract.bat"
        --output "${CMAKE_SOURCE_DIR}/../../src/main/java"
        -t net.chiretallyn.computesimd
        --header-class-name ComputeSIMD_API
        "${CMAKE_SOURCE_DIR}/include/ComputeSIMD.h"
    COMMENT "Regenerating Java Panama FFM Bindings via jextract-25..."
)

message(STATUS "Configured for ${CS_OS}-${CS_ARCH}. Output -> ${NATIVES_OUT_DIR}")
