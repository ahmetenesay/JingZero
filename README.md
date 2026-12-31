<div align="center">

<img src="logo.png" alt="JingZero Logo" width="210" />

# JingZero

### **BARE-METAL VULKAN 1.4 · HARDWARE RAY TRACING · ZERO-LWJGL · NATIVE HPC ENGINE**

*A ground-up, full-stack architectural overhaul for Minecraft 1.20.1 (Forge) engineered on **Java 25 LTS**, **Project
Panama (FFM API)**, and **18 native runtime subsystems** — spanning 16,596 Java source files, 29 Vulkan SPIR-V shaders,
156 bytecode Mixins, a pure Java 25 SIMD port of BEPUphysics v2, and multi-vendor GPU/CPU hardware acceleration.*

<br/>

[![Java 25](https://img.shields.io/badge/Java-25_LTS-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](#2-core-runtime-java-25--project-panama-ffm)
[![Project Panama](https://img.shields.io/badge/Panama_FFM-Zero--JNI-007ACC?style=for-the-badge&logo=java&logoColor=white)](#2-core-runtime-java-25--project-panama-ffm)
[![Vector API](https://img.shields.io/badge/SIMD-Java_Vector_API-FF6F00?style=for-the-badge)](#13-hybrid-cpu-hpc-memory--math-engines)
[![Forge 1.20.1](https://img.shields.io/badge/Minecraft-1.20.1_Forge_47.4.10-5B8C2A?style=for-the-badge&logo=minecraft&logoColor=white)](#16-build-test-validation--profiling-guide)
[![License: ARR](https://img.shields.io/badge/License-All_Rights_Reserved-B71C1C?style=for-the-badge)](#17-license--credits)

<br/>

**`[ GRAPHICS, RAY TRACING & RECONSTRUCTION ]`**<br/>
[![Vulkan 1.4](https://img.shields.io/badge/Vulkan-1.4_Core_%2B_HWRT_%2B_Mesh_Shaders-AC162C?style=for-the-badge&logo=vulkan&logoColor=white)](#4-bare-metal-vulkan-14-graphics-engine)
[![shaderc](https://img.shields.io/badge/SPIR--V-shaderc_%2F_glslc_%2F_glslang-7A1C1C?style=for-the-badge)](#6-hardware-ray-tracing-meshlet-g-buffer--29-shader-pipeline)
[![NVIDIA Streamline](https://img.shields.io/badge/NVIDIA_Streamline-2.14.16-76B900?style=for-the-badge&logo=nvidia&logoColor=white)](#8-ai-upscaling-denoising--low-latency-pipeline)
[![DLSS](https://img.shields.io/badge/DLSS-SR_%7C_RR_%7C_G_%7C_NIS_%7C_Reflex_%7C_DeepDVC-76B900?style=for-the-badge&logo=nvidia&logoColor=white)](#8-ai-upscaling-denoising--low-latency-pipeline)
[![Intel XeSS](https://img.shields.io/badge/Intel_XeSS-2.x_Super_Resolution-0071C5?style=for-the-badge&logo=intel&logoColor=white)](#8-ai-upscaling-denoising--low-latency-pipeline)
[![Intel OIDN](https://img.shields.io/badge/Intel_OIDN-2.5.1_(CUDA%2FSYCL%2FHIP%2FMetal%2FCPU)-0071C5?style=for-the-badge&logo=intel&logoColor=white)](#8-ai-upscaling-denoising--low-latency-pipeline)
[![KTX2 BasisU](https://img.shields.io/badge/Textures-KTX2_%2F_BasisU_5--Channel_PBR-3949AB?style=for-the-badge)](#7-5-channel-1k-ktx2--basisu-auto-pbr-material-engine)

<br/>

**`[ PHYSICS, TERRAIN, ACOUSTICS & VOLUMETRICS ]`**<br/>
[![BEPUphysics v2](https://img.shields.io/badge/Physics-BEPUphysics_v2_(Java_25_SIMD)-6A1B9A?style=for-the-badge)](#11-bepuphysics-v2-fracture-cloth-weather--hardware-trng)
[![Intel Embree 4](https://img.shields.io/badge/Acoustics_BVH-Intel_Embree_4-0071C5?style=for-the-badge&logo=intel&logoColor=white)](#12-acoustic-ray-tracing-volumetrics--hardware-video-decode)
[![miniaudio](https://img.shields.io/badge/Audio-miniaudio_(WASAPI%2FCoreAudio%2FALSA)-00838F?style=for-the-badge)](#12-acoustic-ray-tracing-volumetrics--hardware-video-decode)
[![Intel OpenVKL](https://img.shields.io/badge/Volumetrics-Intel_Open_VKL-0071C5?style=for-the-badge&logo=intel&logoColor=white)](#12-acoustic-ray-tracing-volumetrics--hardware-video-decode)
[![Distant Horizons](https://img.shields.io/badge/Horizon-10_km_Quadtree_%2B_Meshlets-2E7D32?style=for-the-badge)](#9-distant-horizons-10-km-quadtree--real-world-sampler)
[![TRNG](https://img.shields.io/badge/Entropy-Hardware_TRNG_(RDSEED%2FRDRAND)-455A64?style=for-the-badge)](#11-bepuphysics-v2-fracture-cloth-weather--hardware-trng)

<br/>

**`[ CPU HPC, MATH, UI, WINDOWING & STORAGE ]`**<br/>
[![Intel oneTBB](https://img.shields.io/badge/Threading-Intel_oneTBB_%2B_TBBMalloc-0071C5?style=for-the-badge&logo=intel&logoColor=white)](#13-hybrid-cpu-hpc-memory--math-engines)
[![Intel oneMKL](https://img.shields.io/badge/Math-Intel_oneMKL_BLAS%2FVML-0071C5?style=for-the-badge&logo=intel&logoColor=white)](#13-hybrid-cpu-hpc-memory--math-engines)
[![Google Skia](https://img.shields.io/badge/2D_UI-Google_Skia_Ganesh_(Vulkan)-4285F4?style=for-the-badge&logo=google&logoColor=white)](#10-google-skia-2d-ui-windowing--haptics)
[![GLFW 3.4](https://img.shields.io/badge/Windowing-GLFW_3.4_(Zero--LWJGL)-37474F?style=for-the-badge)](#10-google-skia-2d-ui-windowing--haptics)
[![SDL3](https://img.shields.io/badge/Haptics-SDL3_Gamepad_%26_Rumble-1565C0?style=for-the-badge)](#10-google-skia-2d-ui-windowing--haptics)
[![Zstd](https://img.shields.io/badge/Compression-Zstandard_(Zstd)-0277BD?style=for-the-badge)](#14-compression-persistence-security--jvm-bootstrap)
[![Brotli](https://img.shields.io/badge/Compression-Brotli-00695C?style=for-the-badge)](#14-compression-persistence-security--jvm-bootstrap)
[![SQLite](https://img.shields.io/badge/Database-SQLite_3.49-003B57?style=for-the-badge&logo=sqlite&logoColor=white)](#14-compression-persistence-security--jvm-bootstrap)

<br/>

**`[ PROFILING, DIAGNOSTICS & TOOLING ]`**<br/>
[![NVIDIA NVTX3](https://img.shields.io/badge/Profiler-NVIDIA_NVTX3_%2B_Nsight-76B900?style=for-the-badge&logo=nvidia&logoColor=white)](#15-profiling-crash-forensics--diagnostics-suite)
[![Intel VTune](https://img.shields.io/badge/Profiler-Intel_VTune_ITT-0071C5?style=for-the-badge&logo=intel&logoColor=white)](#15-profiling-crash-forensics--diagnostics-suite)
[![Intel Advisor](https://img.shields.io/badge/Profiler-Intel_Advisor-0071C5?style=for-the-badge&logo=intel&logoColor=white)](#15-profiling-crash-forensics--diagnostics-suite)
[![JVMTI Agent](https://img.shields.io/badge/Bootstrap-JVMTI_Native_Agent-5D4037?style=for-the-badge)](#14-compression-persistence-security--jvm-bootstrap)
[![AMSI](https://img.shields.io/badge/Security-Windows_AMSI_%2B_NaN_Guards-4E342E?style=for-the-badge)](#14-compression-persistence-security--jvm-bootstrap)

<br/>

> `[ Native Base | Bare-Metal Vulkan 1.4 | Zero-LWJGL | Multi-Vendor KHR/EXT/NV/AMD/INTEL | NO COMPROMISES ]`

</div>

---

## Table of Contents

1. [Vision, Engineering Philosophy & Codebase Scale](#1-vision-engineering-philosophy--codebase-scale)
2. [Core Runtime: Java 25 & Project Panama FFM](#2-core-runtime-java-25--project-panama-ffm)
3. [Complete Native Runtime & 6-Platform Binding Matrix](#3-complete-native-runtime--6-platform-binding-matrix)
4. [Bare-Metal Vulkan 1.4 Graphics Engine](#4-bare-metal-vulkan-14-graphics-engine)
5. [Multi-Vendor Vulkan Extension Encyclopedia (KHR / EXT / NV / AMD / INTEL)](#5-multi-vendor-vulkan-extension-encyclopedia)
6. [Hardware Ray Tracing, Meshlet G-Buffer & 29-Shader Pipeline](#6-hardware-ray-tracing-meshlet-g-buffer--29-shader-pipeline)
7. [5-Channel 1K KTX2 / BasisU Auto-PBR Material Engine](#7-5-channel-1k-ktx2--basisu-auto-pbr-material-engine)
8. [AI Upscaling, Denoising & Low-Latency Pipeline](#8-ai-upscaling-denoising--low-latency-pipeline)
9. [Distant Horizons 10 km Quadtree & Real-World Sampler](#9-distant-horizons-10-km-quadtree--real-world-sampler)
10. [Google Skia 2D UI, Windowing & Haptics](#10-google-skia-2d-ui-windowing--haptics)
11. [BEPUphysics v2, Fracture, Cloth, Weather & Hardware TRNG](#11-bepuphysics-v2-fracture-cloth-weather--hardware-trng)
12. [Acoustic Ray Tracing, Volumetrics & Hardware Video Decode](#12-acoustic-ray-tracing-volumetrics--hardware-video-decode)
13. [Hybrid CPU HPC, Memory & Math Engines](#13-hybrid-cpu-hpc-memory--math-engines)
14. [Compression, Persistence, Security & JVM Bootstrap](#14-compression-persistence-security--jvm-bootstrap)
15. [Profiling, Crash Forensics & Diagnostics Suite](#15-profiling-crash-forensics--diagnostics-suite)
16. [Build, Test, Validation & Profiling Guide](#16-build-test-validation--profiling-guide)
17. [License & Credits](#17-license--credits)

---

## 1. Vision, Engineering Philosophy & Codebase Scale

**JingZero** is not a performance tweak mod, a shaderpack wrapper, or an incremental patch layered on top of Minecraft's
2011 OpenGL pipeline. It is a full-stack native engine replacement built inside Minecraft 1.20.1 (Forge `47.4.10`).
Vanilla Minecraft routes rendering through single-threaded OpenGL 3.2/LWJGL wrappers, processes physics with simplified
bounding-box checks, uses CPU software fonts for HUD elements, mixes audio without geometric occlusion, and stops
drawing terrain at a few hundred meters. JingZero intercepts those subsystems at the root via Forge Mixins and replaces
them with bare-metal Vulkan 1.4, hardware ray tracing, mesh shaders, GPU-accelerated vector UI, SIMD rigid-body physics,
acoustic ray tracing, volumetric simulation, and topology-aware multi-core CPU orchestration.

The project's guiding rule is **hardware honesty and zero hidden overhead**. Every frame, JingZero talks straight to the
operating system's Vulkan ICD loader, manages its own multi-queue GPU command buffers and timeline semaphores, allocates
persistent off-heap memory through Intel TBBMalloc arenas so garbage collection pauses stay out of the render path, and
queries real CPU/GPU topology (`CpuArchitecture`, `PlatformOptimizationProfile`, `VulkanDeviceSelector`,
`VulkanCapabilityLadder`, `GpuFeatureLadder`) before enabling architecture-specific code paths. Where a hardware feature
is unsupported (for example, DLSS Frame Generation on Ampere RTX 30 or `VK_NV_cluster_acceleration_structure` on
pre-Blackwell GPUs), the engine degrades cleanly and logs the exact capability tier instead of faking results or
crashing.

### Verified Codebase Inventory

| Metric                                        |      Count | Breakdown                                                                                                                                                                                                                                                                                   |
|:----------------------------------------------|-----------:|:--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **Total Java Source Files**                   | **16,596** | Across **22** `net.chiretallyn.*` namespaces (core engine + Panama FFM bindings + BEPUphysics v2)                                                                                                                                                                                           |
| **Core Engine (`net.chiretallyn.jing_zero`)** |    **493** | Vulkan, shaders, terrain/DH, physics, audio, entity, threading, hardware, memory, profiler, UI, video, safety, API                                                                                                                                                                          |
| **Forge Bytecode Mixins (`forge.mixin`)**     |    **156** | Root-level interception across rendering, GL state, windowing, input, audio, chunking, physics, RNG, security, and UI                                                                                                                                                                       |
| **BEPUphysics v2 Java 25 Port (`bepu`)**      |    **320** | Full rigid-body solver, GJK/MPR/ConvexHull narrowphase, broadphase, constraints, SIMD wide math                                                                                                                                                                                             |
| **Panama FFM Native Binding Trees**           | **15,783** | `vulkan` (7,708), `glfw` (6,056), `skia` (448), `miniaudio` (212), `sdl` (173), `vkl` (146), `mkl` (133), `nvtx` (132), `xess` (116), `advisor` (96), `vtune` (96), `dlss` (69), `embree` (68), `ktx` (57), `tbb` (44), `amsi` (25), `zstd` (19), `shaderc` (17), `oidn` (16), `brotli` (7) |
| **Vulkan GLSL Shaders**                       |     **29** | Ray Tracing (`rgen`/`rchit`/`rahit`/`rmiss`/`ser`), Mesh Shaders (`task`/`mesh`/`frag`), Compute (`denoiser`, `fluid`, `hiz`, `lod_svo`, `post_effects`, `nv12_to_rgba`), UI                                                                                                                |
| **Native Binary Subsystems**                  |     **18** | Bundled under `src/main/resources/natives/` with Gradle matrix auditing (`auditNativeMatrix`)                                                                                                                                                                                               |
| **Standalone Sub-Modules**                    |      **4** | `GradleAutoWorkers`, `GradleJargenZstd`, `JingZero_Launcher`, `JZNativeJVMManipulator`                                                                                                                                                                                                      |

---

## 2. Core Runtime: Java 25 & Project Panama FFM

Rather than paying JNI transition overhead, pinning Java arrays across native boundaries, or maintaining brittle C++
glue wrappers for every third-party library, JingZero targets **Java 25 LTS** with **Project Panama's Foreign Function &
Memory (FFM) API** and the **Vector API** (`jdk.incubator.vector`). Every native library—from Vulkan 1.4 and GLFW 3.4
down to Intel oneTBB, oneMKL, Embree 4, OpenVKL, OIDN, Streamline, XeSS, Skia, miniaudio, SDL3, Zstd, Brotli, NVTX3,
VTune, and Advisor—is invoked through strongly-typed Panama downcall `MethodHandle`s operating on zero-copy off-heap
`MemorySegment`s.

Because Java 25 introduces **Compact Object Headers** (`-XX:+UseCompactObjectHeaders`), **Generational Shenandoah GC**
(`-XX:+UseShenandoahGC -XX:ShenandoahGCMode=generational`), and mature Panama downcall linking, JingZero enforces an
exact, hardware-topology-derived JVM launch profile via `JvmTopologyArgAdvisor` and `JvmArgsRequirementScreen`. On
startup, JingZero inspects the physical core count, P-Core/E-Core layout, L2/L3 cache line size, SIMD extensions
(`AVX-512` / `AVX2 + FMA3 + BMI2` / `ARM64 NEON`), and system RAM, computing calibrated `CICompilerCount`,
`ParallelGCThreads`, `ConcGCThreads`, `TLABSize`, `AllocatePrefetchLines`/`Distance`, and `ContendedPaddingWidth`.
Notably, `-XX:+AlwaysPreTouch` is intentionally **excluded** from the required arguments to prevent virtual-memory
stalls and excessive upfront RAM commitment under Windows client configurations.

### Zero-LWJGL Architecture

JingZero actively severs runtime dependence on LWJGL for windowing, input, OpenGL rendering, and OpenAL audio.
`LwjglZeroGuard` monitors and guards bypassed legacy paths while `PanamaGlfwBridge`, `VulkanWindowBridge`,
`VulkanDrawBridge`, `VulkanGlBridge`, `PanamaGLBridge`, and `miniaudio` route calls directly to native OS/vendor
runtimes. Live telemetry printed every 12,000 frames tracks exact bypass counters
(`ZeroLwjglTelemetry[panamaGlfwCalls=..., skiaFontCalls=..., skiaImageCalls=...]`).

---

## 3. Complete Native Runtime & 6-Platform Binding Matrix

JingZero ships an audited matrix of **18 native library subsystems** validated at build time by the Gradle task
`:auditNativeMatrix`. Every `@NativeCapability` loader and `@FallbackProvider` group is verified against the bundled
directories under `src/main/resources/natives/`:

> [!NOTE]
> **Proprietary Vendor SDK Binaries (`dlss`):** To comply with the **NVIDIA RTX SDKs License Agreement**
(`DEVELOPMENT — DO NOT DISTRIBUTE` Streamline/DLSS binaries), `.dll` binaries under `src/main/resources/natives/dlss/`
are excluded from Git tracking via `.gitignore`. Place your local NVIDIA Streamline SDK binaries from
(`github.com/NVIDIAGameWorks/Streamline`) into `src/main/resources/natives/dlss/windows-x64/` before building.

| Native Subsystem              | Binding Namespace                | Files | Bundled Platform Targets                                                               | Engine Responsibility                                                                              |
|:------------------------------|:---------------------------------|------:|:---------------------------------------------------------------------------------------|:---------------------------------------------------------------------------------------------------|
| **Vulkan Loader / API**       | `net.chiretallyn.vulkan`         | 7,708 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | Bare-metal Vulkan 1.4 rendering, HWRT, Mesh Shaders, Async DMA/Compute, Video Decode               |
| **GLFW 3.4**                  | `net.chiretallyn.glfw`           | 6,056 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | Zero-LWJGL window lifecycle, raw mouse/keyboard input, Win32/X11/Wayland/Metal surface hooks       |
| **Google Skia (Ganesh)**      | `net.chiretallyn.skia`           |   448 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | GPU-accelerated vector 2D UI, HarfBuzz text shaping, splash screen, overlays, F3/telemetry         |
| **miniaudio**                 | `net.chiretallyn.miniaudio`      |   212 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | Low-latency spatial audio mixing (WASAPI / CoreAudio / ALSA / PulseAudio)                          |
| **SDL3**                      | `net.chiretallyn.sdl`            |   173 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | Gamepad mapping, controller sensors, and full force-feedback/haptic rumble coexisting with GLFW    |
| **Intel oneTBB + TBBMalloc**  | `net.chiretallyn.tbb`            |    44 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | Work-stealing task arenas, parallel loops, flow graphs, concurrent maps/queues, off-heap allocator |
| **Zstandard (Zstd)**          | `net.chiretallyn.zstd`           |    19 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | High-speed asset, chunk, and JAR/distribution compression (`GradleJargenZstd`)                     |
| **Brotli**                    | `net.chiretallyn.brotli`         |     7 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | Compact resource compression and streaming decompression                                           |
| **NVIDIA NVTX3**              | `net.chiretallyn.nvtx`           |   132 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | Nsight Systems GPU/CPU domain ranges, markers, and frame correlation                               |
| **Intel VTune ITT**           | `net.chiretallyn.vtune`          |    96 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | VTune microarchitecture & thread-director profiling domains                                        |
| **Intel Advisor**             | `net.chiretallyn.advisor`        |    96 | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64` | Roofline & vectorization annotation hooks                                                          |
| **Intel Embree 4**            | `net.chiretallyn.embree`         |    68 | `windows-x64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64`                  | CPU BVH ray tracing for geometric acoustic occlusion, reflections, and reverb                      |
| **Intel OpenVKL**             | `net.chiretallyn.vkl`            |   146 | `windows-x64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64`                  | Heterogeneous volumetric sampling for clouds, mist, atmosphere, and fracture dust                  |
| **Intel OIDN 2.5.1**          | `net.chiretallyn.oidn`           |    16 | `windows-x64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64`                  | Multi-backend neural path-tracing denoiser (`CUDA`, `SYCL`, `HIP`, `Metal`, `CPU`)                 |
| **Intel oneMKL**              | `net.chiretallyn.mkl`            |   133 | `windows-x64`, `linux-x64`, `macos-x64`                                                | BLAS/VML matrix inversion, transforms, and vectorized math (with automatic fallback)               |
| **JZNativeJVMManipulator**    | `modules/JZNativeJVMManipulator` | C/C++ | `windows-x64`, `windows-arm64`, `linux-x64`, `linux-arm64`                             | JVMTI native agent, early display bootstrap (`DisplayWindow`), live telemetry                      |
| **NVIDIA Streamline 2.14.16** | `net.chiretallyn.dlss`           |    69 | `windows-x64`                                                                          | `DLSS-SR`, `DLSS-RR`, `DLSS-G`, `NIS`, `Reflex`, `PCL`, `DeepDVC`                                  |
| **Intel XeSS 2**              | `net.chiretallyn.xess`           |   116 | `windows-x64`                                                                          | Cross-vendor DP4a / XMX AI temporal upscaling                                                      |

Additional Panama binding packages include **Khronos KTX2 / BasisU** (`net.chiretallyn.ktx`, 57 files), **shaderc**
(`net.chiretallyn.shaderc`, 17 files), **Windows AMSI** (`net.chiretallyn.amsi`, 25 files), and **SQLite 3.49**
(`org.xerial:sqlite-jdbc:3.49.1.0`).

---

## 4. Bare-Metal Vulkan 1.4 Graphics Engine

JingZero's 3D renderer (`net.chiretallyn.jing_zero.vulkan`) bypasses OpenGL entirely and targets **Vulkan 1.4 Core**
loaded directly from the operating system's native ICD loader (`VulkanLoader`). Using the OS loader ensures full
driver-level compatibility with Vulkan 1.4 features, ReBAR heaps, validation layers, Nsight Graphics, and vendor
extensions across Windows, Linux, and macOS (MoltenVK portability).

### Device Selection, Capability Ladder & Multi-Queue Topology

At startup, `VulkanDeviceSelector` enumerates every physical GPU and evaluates discrete vs. UMA architecture, Vulkan API
version, subgroup size, Resizable BAR (`ReBAR`) device-local host-visible heap capacity, swapchain support, and
dedicated queue families. On typical dual-GPU laptops/desktops (e.g., discrete NVIDIA RTX + Intel iGPU), JingZero
selects the primary discrete GPU while discovering **3 independent hardware queue families**:

- **Queue 0 (Graphics / Present):** Primary rendering, HWRT dispatch, Meshlet G-Buffer rasterization, Skia Ganesh
  compositing, and swapchain presentation.
- **Queue 1 (Dedicated Async Transfer / DMA):** Zero-stall `DEVICE_LOCAL` VRAM streaming for chunk vertex/index arenas,
  KTX2/BasisU textures, and ReBAR staging uploads (`VulkanDmaEngine`).
- **Queue 2 (Dedicated Async Compute):** Asynchronous BLAS builds (`blasComputeCommandBuffers` +
  `blasComputeTimelineSemaphore`) and Distant Horizons compute dispatch (`lod_svo_gen.comp`) pipelined in parallel with
  graphics frames.

`VulkanCapabilityLadder` classifies the selected GPU into hardware tiers (up to **Tier 4: Ultra Modern — Vulkan 1.4 +
HWRT + Async DMA**), while `GpuFeatureLadder` independently resolves `HWRT`, `MeshShader`, `OMM` (Opacity Micromaps),
and `SER` (Shader Execution Reordering) as `HARDWARE_NATIVE` vs. `DRIVER_EMULATED`, respecting user policy overrides.

### Memory Management, Command Recording & Synchronization

- **Multi-Queue Sharing:** Shared multi-queue buffers consistently use `VK_SHARING_MODE_CONCURRENT` across
  `{Graphics, Transfer, Compute}` queue families to eliminate ownership-transfer hazards and pass Vulkan Synchronization
  Validation cleanly.
- **Persistent Arenas & Allocators:** `VulkanSlabAllocator` and `VulkanVmaAllocator` manage sub-allocated device-local
  memory; `VulkanVramCleaner` tracks `VulkanBufferCarrier` and `VulkanImageCarrier` lifetimes with deferred reclamation
  tied to fence/timeline completion rather than blocking `vkDeviceWaitIdle`.
- **Direct ICD Dispatch (`VulkanFastCmd`):** Hot-path command buffer calls (`cmdBindPipeline`, `cmdBindDescriptorSets`,
  `cmdPushConstants`, `cmdPipelineBarrier`, `cmdDrawIndexed`, `cmdSetScissor`, `cmdSetViewport`, `cmdTraceRaysKHR`) are
  resolved to direct device-level function pointers via `MutableCallSite` + Panama downcalls, bypassing loader
  trampoline overhead.
- **Coalesced Draw Batching (`VulkanDrawBridge`):** Blaze3D 2D/GUI, HUD, tooltip, font, and offscreen RenderTarget draws
  are translated into 36-byte packed Vulkan vertices, written into double-buffered host/ReBAR mapped arenas, and
  automatically coalesced into minimal `vkCmdDrawIndexed` calls. Per-batch **OpenGL→Vulkan scissor clipping**
  (`vkCmdSetScissor`, bottom-left to top-left Y-flip clamped to viewport bounds) ensures Forge Mod List descriptions,
  scrollable config screens, chat history, and inventory panels never bleed outside their panel frames.
- **Pipeline Caching (`VulkanPipelineCacheManager`):** Persists compiled SPIR-V driver pipelines across sessions
  (e.g., ~43 MB warm `jingzero_vk_pipeline.cache` on RTX 3060) to minimize cold-start shader compilation stutters.
- **Batch Barrier & Call Scheduling (`VulkanBatchCallScheduler`):** Pools `VkImageMemoryBarrier` structs into zero-GC
  batches per frame, cutting driver validation and syscall overhead.
- **Swapchain & Presentation (`VulkanSwapchain`):** Supports Win32 DXGI Independent Flip
  (`VK_EXT_full_screen_exclusive` / MPO), `VK_KHR_present_id`/`VK_KHR_present_wait` pacing, and `VK_NV_low_latency2`
  sleep markers for tight input-to-photon latency.

---

## 5. Multi-Vendor Vulkan Extension Encyclopedia

JingZero dynamically probes driver support for **cross-vendor Khronos/EXT standards** plus dedicated **NVIDIA, AMD, and
Intel vendor extensions** inside `VulkanContext.java`. Every extension is strictly prerequisite-guarded (e.g.,
`VK_AMD_shader_core_properties2` only activates if `VK_AMD_shader_core_properties` is present;
`VK_EXT_pageable_device_local_memory` requires `VK_EXT_memory_priority`; `VK_EXT_device_generated_commands` requires
Vulkan 1.2 + `VK_KHR_maintenance5+`) and logged at boot:

### Cross-Vendor (`KHR` / `EXT`)

| Extension                                                        | Purpose in JingZero                                                                                 |
|:-----------------------------------------------------------------|:----------------------------------------------------------------------------------------------------|
| `VK_KHR_ray_tracing_pipeline`                                    | Full hardware ray tracing pipeline (`rgen`, `rchit`, `rahit`, `rmiss`, SBT)                         |
| `VK_KHR_acceleration_structure`                                  | Hardware BLAS/TLAS construction, async compaction, and chunk-centric updates                        |
| `VK_KHR_ray_query`                                               | Inline hardware ray queries inside compute/fragment/closest-hit stages                              |
| `VK_KHR_deferred_host_operations`                                | Background host acceleration structure assistance                                                   |
| `VK_KHR_spirv_1_4` & `VK_KHR_shader_float_controls`              | Exact FP16/FP32 rounding and SPIR-V 1.4 ray-tracing semantics                                       |
| `VK_EXT_mesh_shader`                                             | Task + Mesh shader terrain & Distant Horizons G-Buffer rasterization                                |
| `VK_EXT_opacity_micromap`                                        | Hardware OMM fast-path for cutout leaves/grass (RTX 40/50+, auto-gated)                             |
| `VK_KHR_cooperative_matrix`                                      | Vendor-neutral matrix cores (NVIDIA Tensor / Intel XMX / AMD WMMA) for `NrcCooperativeMatrixEngine` |
| `VK_KHR_dynamic_rendering_local_read`                            | Tile-local G-Buffer reads for deferred/hybrid passes without redundant DRAM round-trips             |
| `VK_EXT_descriptor_buffer`                                       | Direct GPU-mapped descriptor buffers bypassing legacy descriptor pool updates                       |
| `VK_KHR_push_descriptor`                                         | Inline dynamic descriptor pushes on hot draw paths                                                  |
| `VK_KHR_fragment_shader_barycentric`                             | Hardware barycentric coordinates inside fragment shaders                                            |
| `VK_KHR_pipeline_library` + `VK_EXT_graphics_pipeline_library`   | Modular fast pipeline linking to reduce runtime stutter                                             |
| `VK_EXT_device_generated_commands`                               | GPU-driven indirect command generation (Vulkan 1.2 + `maintenance5+`)                               |
| `VK_EXT_image_view_min_lod`                                      | Per-view mip clamping for perceptual high-resolution KTX2 texture streaming                         |
| `VK_EXT_memory_priority` + `VK_EXT_pageable_device_local_memory` | OS-coordinated VRAM residency prioritization under memory pressure                                  |
| `VK_EXT_shader_object`                                           | Lightweight bindable shader objects without monolithic pipeline state rebuilds                      |
| `VK_KHR_calibrated_timestamps`                                   | Correlated CPU/GPU wall-clock timestamp alignment for frame profilers                               |
| `VK_EXT_robustness2`                                             | `robustBufferAccess2`, `robustImageAccess2`, and `nullDescriptor` safety nets                       |
| `VK_EXT_device_fault`                                            | Post-mortem GPU page-fault virtual address & vendor binary dumps on `VK_ERROR_DEVICE_LOST`          |
| `VK_KHR_present_id` + `VK_KHR_present_wait`                      | Exact presentation tracking and frame-pacing latency control                                        |
| `VK_EXT_full_screen_exclusive`                                   | Windows DXGI Independent Flip / MPO presentation bypass                                             |
| `VK_KHR_video_queue` + `decode_queue` + `decode_h265`            | Hardware H.265/HEVC intro video decode directly into Vulkan images                                  |
| `VK_KHR_maintenance5` .. `VK_KHR_maintenance11`                  | Modern Vulkan 1.4 maintenance semantics probed up to driver max                                     |
| `VK_KHR_portability_subset` / `enumeration`                      | macOS MoltenVK compatibility                                                                        |
| `VK_EXT_debug_utils`                                             | 17 named GPU pass markers for Nsight Graphics / RenderDoc                                           |

### NVIDIA (`NV` / `NVX`)

`VK_NV_ray_tracing_invocation_reorder` (SER — RTX 40/50+), `VK_NV_low_latency` & `VK_NV_low_latency2` (Reflex markers &
sleep pacing), `VK_NV_optical_flow` (hardware OFA motion vectors), `VK_NV_device_diagnostic_checkpoints` &
`VK_NV_device_diagnostics_config` (GPU crash forensics), `VK_NV_memory_decompression` (hardware RTX IO decompression),
`VK_NV_cooperative_vector` (neural shader acceleration), `VK_NV_cluster_acceleration_structure` &
`VK_NV_partitioned_acceleration_structure` (next-gen Blackwell RT geometry), `VK_NV_ray_tracing_linear_swept_spheres`,
`VK_NV_shader_sm_builtins`, `VK_NV_shader_subgroup_partitioned`, `VK_NV_dedicated_allocation_image_aliasing`,
`VK_NVX_binary_import`, `VK_NVX_image_view_handle` (required by Streamline/NGX).

### AMD (`AMD`)

`VK_AMD_shader_core_properties` & `VK_AMD_shader_core_properties2`, `VK_AMD_buffer_marker` (GPU execution breadcrumb
crash diagnostics), `VK_AMD_device_coherent_memory`, `VK_AMD_memory_overallocation_behavior`, `VK_AMD_anti_lag` (AMD
Anti-Lag 2 low latency), `VK_AMD_shader_early_and_late_fragment_tests`.

### Intel (`INTEL`)

`VK_INTEL_performance_query` (hardware EU/GT telemetry queries), `VK_INTEL_shader_integer_functions2` (native
64-bit/extended integer ALU acceleration).

---

## 6. Hardware Ray Tracing, Meshlet G-Buffer & 29-Shader Pipeline

JingZero pairs **hardware rasterized Meshlet primary visibility** with **full Hardware Ray Tracing (HWRT)** shading,
reflections, refraction, volumetric shafts, GI, and shadows. Rather than wasting RT cores on simple opaque primary
terrain rays when a hardware mesh shader rasterizer can resolve millions of triangles per millisecond,
`08_terrain_meshlet_task/mesh` + `09_terrain_meshlet_gbuf.frag` populate a **4-MRT G-Buffer** (`Albedo+AO`,
`WorldNormal+Roughness`, `MotionVectors+Metal+PackedLightEmit`, `WorldPos+ValidMask` where `w=1.0` marks standard
terrain and `w=2.0` marks Distant Horizons). `primary_raygen_impl.glsl` reads those hits directly, traces foreground
translucent/entity rays using TLAS mask `0x02` (skipping all static opaque terrain BLASes), and dispatches secondary
bounces with `gl_RayFlagsOpaqueEXT` for fixed-function RT core traversal.

### Acceleration Structure Hierarchy (`vulkan/rt`)

- **`VulkanBLAS` & `VulkanBlasBatchManager`:** Builds chunk-centric bottom-level acceleration structures asynchronously
  on Queue 2 without stalling Queue 0.
- **`VulkanTLAS`:** Organizes world geometry across tiered instance masks (static terrain, translucent water/glass bound
  to HitGroup 4 with NULL Any-Hit to eliminate SM stalls over oceans, dynamic entities/items/fracture shards, and 4
  disjoint cardinal Distant Horizons strips to avoid a giant monolithic AABB enclosing the player).
- **`ChunkGpuUploadQueue`:** Streams remeshed chunk geometry through double-buffered ReBAR staging into a persistent
  **GPU-Resident Meshlet Arena** (`8,388,608` vertices × 64 B = 512 MB, `12,582,912` primitives × 4 B = 48 MB, with
  dedicated DH reserves: `65,536` meshlets / `4,194,304` verts / `4,194,304` primitives).
- **`VulkanHiZPyramid` + `hiz_downsample.comp`:** Generates a hierarchical depth pyramid for GPU-driven task-shader
  occlusion culling.
- **`VulkanSBT`:** Constructs the Shader Binding Table binding raygen, miss, closest-hit, and any-hit groups.

### Complete 29-Shader Inventory (`src/main/resources/shaders/vulkan/`)

| Category                       | Shader Files                                                                                                                                                        | Function                                                                                                                                                                                                                                               |
|:-------------------------------|:--------------------------------------------------------------------------------------------------------------------------------------------------------------------|:-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **Primary HWRT**               | `main/01_primary_raygen.rgen`, `ser/01_primary_raygen_ser.rgen`, `main/primary_raygen_impl.glsl`                                                                    | Hybrid G-Buffer + RT path tracer with optional Shader Execution Reordering (`SER`), multi-bounce GI, water/glass/diamond Cauchy dispersion (`IOR 2.417`), placed & held dynamic torch/lantern lighting, and 12-eye 3-head Wither lighthouse spotlights |
| **Raygen Modules**             | `main/modules/raygen_restir.glsl`, `main/modules/raygen_volumetrics.glsl`                                                                                           | ReSTIR light reservoir sampling and 3D ray-marched volumetric sun/moon crepuscular shafts                                                                                                                                                              |
| **Closest-Hit & PBR**          | `main/04_terrain_pbr.rchit`, `main/modules/pbr_surface_geom.glsl`, `main/modules/pbr_brdf_lighting.glsl`, `main/modules/pbr_weather_film.glsl`                      | Pure FP16 ALU geometry/bone decoding, ray-cone anisotropic LOD gradients, Parallax Occlusion Mapping (POM), GGX microfacet BRDF, rain/wetness film, scanned emissive lava/glowstone/Warden heartbeat                                                   |
| **Alpha Any-Hit**              | `main/06_translucent_alpha.rahit`, `main/07_shadow_alpha.rahit`                                                                                                     | Exact alpha-cutout evaluation for foliage/grass/stained glass and colored transparent shadows                                                                                                                                                          |
| **Miss & Sky**                 | `main/02_sky_atmosphere.rmiss`, `main/03_shadow.rmiss`                                                                                                              | 4K BC6H panoramic day/night/End HDR skyboxes, 2K BC6H phased moon disc with terminator shadow, End Black Hole / Pulsar shaders, Rayleigh/Mie aerial perspective, shadow miss                                                                           |
| **Shared Core**                | `main/common.glsl`                                                                                                                                                  | Unified UBO/SSBO structs, color space math, organic multi-octave `volValueNoise2D` ocean swells, Navier-Stokes fluid sampling, atmospheric scattering, dimension flags                                                                                 |
| **Spatio-Temporal Denoiser**   | `main/05_spatio_temporal_denoiser.comp`                                                                                                                             | Dual-history SVGF 2.0 temporal reprojection, diffuse/specular split demodulation, firefly & salt-and-pepper suppression, 4-pass A-Trous filtering (`stepSize 1,2,4,8`), auto-exposure, and FH5-style starburst glare                                   |
| **Meshlet G-Buffer & Forward** | `meshlet/08_terrain_meshlet_task.task`, `meshlet/08_terrain_meshlet_mesh.mesh`, `meshlet/09_terrain_meshlet_frag.frag`, `meshlet_gbuf/09_terrain_meshlet_gbuf.frag` | Hardware task-shader frustum/Hi-Z culling, mesh-shader foliage wind advection, extended 16 km projective depth ordering for DH, 4-MRT G-Buffer emission                                                                                                |
| **Meshlet Celestial Shadows**  | `meshlet_shadow/08_terrain_meshlet_shadow_task.task`, `meshlet_shadow/08_terrain_meshlet_shadow_mesh.mesh`, `meshlet_shadow/09_terrain_meshlet_shadow.frag`         | 1K–8K hardware meshlet sun & moon shadow maps with PCF sampling                                                                                                                                                                                        |
| **GPU Simulation & Compute**   | `fluid/08_fluid_navier_stokes.comp`, `hiz/hiz_downsample.comp`, `terrain/lod_svo_gen.comp`                                                                          | Real-time 2D Navier-Stokes water/lava waves & foam, Hi-Z depth pyramid generation, async Distant Horizons overview compute                                                                                                                             |
| **Post-FX, UI & Video**        | `post/post_effects.comp`, `main/basic_ui_vert.glsl`, `main/basic_ui_frag.glsl`, `video/nv12_to_rgba.comp`                                                           | Presets & custom effects (Retro, CRT, Noir, Horror, VHS, Night Vision, Sepia, Chromatic Aberration, Grain, Cel Outline, Thermal, Dream Glow, Halftone), 2D draw bridge shader, NV12→RGBA video conversion                                              |

Runtime GLSL compilation support is also available via `ShadercCompiler` (`net.chiretallyn.shaderc`), while build-time
compilation runs through `compileShaders` using Vulkan SDK `glslc`, `glslangValidator`, and `spirv-link`.

---

## 7. 5-Channel 1K KTX2 / BasisU Auto-PBR Material Engine

`VulkanPbrMaterialManager` and `Ktx2TextureLoader` completely replace low-resolution 16×16 vanilla PNG textures with
**1K 5-channel directional PBR material arrays** streamed directly into 100% `DEVICE_LOCAL` VRAM (staging RAM freed
immediately — `0 B KTX2 resident in RAM` after DMA upload):

1. **`_diffuseOriginal.ktx2`** — sRGB BC7/UASTC albedo + alpha (supports rectangular 1K-base entity sheets like
   `1024×512` and `1024×576` via per-slice UV scaling).
2. **`_normal.ktx2`** — Tangent-space normal maps aligned with exact Minecraft cube face `(T, B, N)` bases.
3. **`_ao.ktx2`** — Micro-surface ambient occlusion.
4. **`_edge.ktx2`** — Edge wear & cavity metadata for specular/highlight shaping.
5. **`_rhgsbm.ktx2`** — Packed **R**ed / **H**eight (for POM) / **G**reen / **S**moothness / **B**lue / **M**etallic
   physics channels.

**Per-Block, Per-Entity & Per-Item Coverage:** Hundreds of block materials, 46+ entity PBR definitions (including
animated emissive overlays like Warden's beating heart, Wither armor/eyes, Creeper armor, Enderman, Ender Dragon, Glow
Squid, Guardian, Creaking), and 685+ item PBR textures are linked via `TextureAtlasMixin` and `Item2DMeshExtractor` /
`GpuEntityModelCompiler`. **Emissive `.mcmeta` Scanning** automatically reads sidecar metadata (e.g.,
`wither_diffuseOriginal.ktx2.mcmeta`, `glowstone`, `blaze_rod`) to extract HDR emission intensity and light levels; for
the Wither, emissive eye regions drive **dual-eye 3-head spotlight cones** in the primary raygen shader.
`EnchantmentGlintShader` remaps glint UVs into item-local space to render a swirling Storm-Vortex effect independent of
atlas sub-rects.

---

## 8. AI Upscaling, Denoising & Low-Latency Pipeline

### NVIDIA Streamline 2.14.16 (`VulkanDlssUpscaler`)

JingZero integrates the full Vulkan Streamline feature suite on Windows x64 via Panama FFM:

- **DLSS Super Resolution & DLAA (`SL_FEATURE_DLSS`)** — Evaluates using 4 strict tags (`SCALING_INPUT_COLOR`,
  `SCALING_OUTPUT_COLOR`, `DEPTH`, `MOTION_VECTORS`) with analytical clip-to-prev-clip matrices, jitter offsets, and
  shared per-frame tokens.
- **DLSS Ray Reconstruction (`SL_FEATURE_DLSS_RR`)** — Plugin loaded and options configured (`sl.dlss_d.dll`); runtime
  routing currently forwards to DLSS-SR until full G-Buffer `kBufferTypeAlbedo` + packed `kBufferTypeNormalRoughness`
  tags are wired.
- **DLSS Frame Generation (`SL_FEATURE_DLSS_G`)** — Loaded and probed cleanly; automatically disabled on pre-RTX 40
  hardware (e.g., RTX 3060) without error.
- **NIS (`SL_FEATURE_NIS`)** — Cross-vendor spatial scaler & sharpener.
- **Reflex & PCL (`SL_FEATURE_REFLEX` / `SL_FEATURE_PCL`)** — Low-latency + Boost mode integrated with
  `VK_NV_low_latency2`.
- **DeepDVC (`SL_FEATURE_DEEPDVC`)** — AI dynamic vibrance chained cleanly on the same Streamline frame token after
  DLSS-SR (or standalone on `imgDenoised`).

Because JingZero uses raw OS `vulkan-1.dll` Panama bindings (and `sl.interposer.dll` does not export RT/Mesh entry
points), JingZero operates in **explicit `eUseManualHooking` mode** with raw driver `VkInstance`/`VkDevice` handles
registered via `slSetVulkanInfo`, and protects `vkGetDeviceProcAddr` / pre-bind swapchain calls from third-party overlay
hook collisions (such as RivaTuner Statistics Server `RTSSHooks64.dll`).

### Intel XeSS 2 (`VulkanXessUpscaler`)

Provides cross-vendor DP4a / XMX temporal super-resolution across NVIDIA, Intel Arc, and AMD GPUs using the same
motion-vector, depth, reactive-mask, and jitter buffers.

### Intel Open Image Denoise 2.5.1 (`OidnPhotoDenoiser`)

Bundles and exposes **all 5 hardware backends** (`CUDA`, `SYCL`, `HIP`, `Metal`, `CPU`) with live in-game Video Settings
selection (e.g., on an RTX 3060 + Intel Core Ultra 5 245K system, OIDN simultaneously enumerates
`CUDA — NVIDIA GeForce RTX 3060`, `SYCL — Intel(R) Graphics`, and `CPU — Intel(R) Core(TM) Ultra 5 245K`). Configured
with `RT HDR` filter, `cleanAux=true`, selectable quality tier, and VRAM cap.

---

## 9. Distant Horizons 10 km Quadtree & Real-World Sampler

JingZero includes a native **10,048-block radius** (`DistantHorizonsEngine` + `DhWorldSampler`) hierarchical quadtree
horizon engine designed for **zero disk cache bloat** (100% RAM-backed hot HPC streaming):

- **Two-Tier Real-World Sampling (`DhWorldSampler`):**
    - **Tier A (Captured Loaded Chunks):** Stores 1:1 exact 16×16 surface tiles (heights, fluids, blocks, canopies,
      biome tints) from visited chunks so player edits and structures remain faithful after unloading.
    - **Tier B (Live `ChunkGenerator` + `BiomeSource`):** Queries the actual `ServerLevel`'s `NoiseBasedChunkGenerator`,
      `FlatLevelSource`, `RandomState`, `DimensionType`, or custom modded generators across Overworld, Superflat, Void,
      Amplified, Large Biomes, Nether (roof-stripped cavern floors + lava seas), The End (real void & islands), and
      modded dimensions.
- **Hierarchical Quadtree & Linear 1–16 Detail Scaling:** Subdivides `1024 → 512 → 256 → 128 → 64` block macro-chunks
  around the camera with `subN` scaling smoothly up to `32×32` near active chunk borders. Supports both **Voxel SVO**
  (2D greedy merging with `32×32` working buffers) and **Smooth Real Terrain** (real corner height normals, cliff rock
  transitions, watertight skirts, organic tree silhouettes, and rural gabled cottage silhouettes).
- **Parallel Round-Robin Mesh Building:** Distributes quadtree leaves **round-robin** across Intel TBB worker slices
  (preventing distance-ring budget truncation gaps) and merges vertex/index buffers in parallel via prefix-sum offsets
  before building `CachedChunkMeshlets` off the Render Thread.
- **Companion Terrain Engines:** `BitboardGreedyMesher`, `FullColumnGreedyMesher`, `DIBSS_Culler` / `DIBSSGpuPipeline`
  (GPU frustum/occlusion culling), `SparseVoxelOctreeEngine`, `TerrainRenderEngine`, and `HybridWorkloadScheduler`.

---

## 10. Google Skia 2D UI, Windowing & Haptics

- **Skia Ganesh Vulkan 2D Pipeline (`net.chiretallyn.jing_zero.ui`):** Replaces Java AWT and vanilla bitmap fonts with
  GPU-accelerated vector UI (`Skia2DRenderer`, `SkiaGuiRenderer`, `SkiaImagePipeline`, `SkiaTextBlobCache`,
  `PanamaStbSkiaBridge`) composited onto double-buffered offscreen Vulkan targets (`skiaGaneshTargets`). Also powers
  `JingZeroSplashRenderer`, `F3Overlay`, `TelemetryOverlay`, `JvmArgsRequirementScreen`, and dedicated layout adapters
  for Vanilla containers (`AnvilLayoutAdapter`, `CraftingTableLayoutAdapter`, `FurnaceLayoutAdapter`,
  `SmithingTableLayoutAdapter`).
- **Scissor-Clipped Scroll Panels:** `GlStateManagerMixin` routes `_enableScissorTest`, `_disableScissorTest`, and
  `_scissorBox` directly to `VulkanDrawBridge`, emitting exact clamped Vulkan `vkCmdSetScissor` rectangles per batch so
  Forge Mod List descriptions and scrollable configuration screens clip cleanly inside their panels.
- **Zero-LWJGL Windowing & Haptics:** `PanamaGlfwBridge` and `VulkanWindowBridge` drive GLFW 3.4 directly for
  Win32/X11/Wayland/Metal surfaces, keyboard, clipboard, and raw mouse input; **SDL3** (`Sdl3HapticBackend`) runs
  alongside GLFW 3.4 to provide modern gamepad mappings and full rumble/haptics.

---

## 11. BEPUphysics v2, Fracture, Cloth, Weather & Hardware TRNG

JingZero embeds a **320-file pure Java 25 Panama/Vector API port of BEPUphysics v2** (`net.chiretallyn.bepu`) powering
real rigid-body simulation across the world:

- **3D Block Fracture & Explosion Debris (`physics/fracture/BlockFractureManager`):** Breaking or exploding blocks
  spawns exact **1:1 scaled BEPU `ConvexHull` shards** (`VoronoiShardPrototypePool`, 5 physical size tiers from ~3 cm
  crumbs to ~0.85 m cleaved chunks) derived directly from real block materials (`ShardMaterialProfile`: density,
  restitution, friction, precomputed 60 Hz damping, cached `SpringSettings`). Nearby blocks sync as BEPU `Statics`
  boxes; players and mobs sync as kinematic boxes so walking kicks rubble aside. High-momentum impacts trigger throttled
  block-clatter audio and secondary shattering of fragile blocks (glass, ice, leaves). Ultra-fine mineral grit/dust
  specks (`MAX_MICRO_DUST_SPECKS = 768`) use lightweight ballistic simulation without solver overhead.
- **Performance Engineering:** Lock-free flat handle-to-body lookup array (`bodyByHandleArray`), 4096-slot recent-air
  stamp cache, zero-allocation `ConfigureContactManifold`, and a strict 4.0 ms/frame hard step budget prevent simulation
  stalls under massive explosions.
- **Cloth, Banners & Leashes:** `BepuClothGrid` + `ClothPhysicsManager` + `ClothRenderer3D` simulate physical capes and
  banners; `BepuLeashChain` + `LeashPhysicsManager` + `LeashRenderer3D` simulate hanging catenary leads with real
  physics.
- **Dynamic Weather & Wind:** `WindFieldSystem` drives both cloth/foliage shaders and airborne debris; `WeatherSystem`
  and `ProceduralLightningManager` orchestrate storms and procedural lightning bolts.
- **Hardware TRNG / HRNG (`HardwareTrng`):** Directly taps hardware entropy instructions (`RDSEED` / `RDRAND` on x86-64,
  OS CSPRNG fallback on ARM64/other) via Panama FFM so fracture morphology can switch between structured **Voronoi** and
  **true non-deterministic hardware entropy**.

---

## 12. Acoustic Ray Tracing, Volumetrics & Hardware Video Decode

- **CPU Acoustic Ray Tracing (`audio` + `Intel Embree 4` + `miniaudio`):** `JZSoundAcousticsRegistry` and
  `WeatherAudioEngine` pair **Embree 4** BVH ray casting against world geometry with **miniaudio**'s low-latency output
  engine (WASAPI / CoreAudio / ALSA), computing physical sound occlusion, reflections, muffling, and environmental
  reverb rather than vanilla's simple distance attenuation. Supports `.ogg`, `.wav`, `.flac`, and `.mp3` assets via
  `SoundBufferLibraryMixin`.
- **Volumetric Atmosphere (`OpenVklAtmosphereEngine`):** Leverages **Intel OpenVKL** for physical volumetric sampling of
  clouds, valley mist, atmospheric depth, and fracture smoke/dust plumes.
- **Hardware H.265 Intro Video (`video`):** `VulkanVideoH265Decoder`, `Mp4H265AacDemuxer`, `VulkanIntroVideoPlayer`, and
  `WindowsMediaFoundationAudioPlayer` decode H.265/HEVC intro cinematics directly on `VK_KHR_video_decode_queue`,
  converting `NV12 → RGBA` via `video/nv12_to_rgba.comp`.

---

## 13. Hybrid CPU HPC, Memory & Math Engines

- **Topology-Aware Threading (`threading`):** `CpuArchitecture` and `CpuIsaCapabilities` detect physical cores, SMT/HT,
  hybrid P-Core vs. E-Core clusters, and ISA width generically at runtime (zero hardcoded CPU IDs). `CpuThreadScheduler`
  and `HybridCoreFocusPolicy` keep `RENDER_GRAPHICS` at elevated OS priority while running `COMPUTE_PARALLEL` workers at
  `BELOW_NORMAL` priority across all available cores—keeping both CPU and GPU heavily utilized while preserving smooth
  GPU-feed headroom. Built on **Intel oneTBB** wrappers (`TbbTaskArena`, `TbbTaskGroup`, `TbbFlowGraph`, `TbbParallel`,
  `TbbETS`, `TbbConcurrentMap`, `TbbConcurrentQueue`, `TbbConcurrentVector`, `TbbConcurrentLruCache`,
  `TbbGlobalControl`, `TbbObserver`, `TbbSync`, `TbbClock`, `TbbThreadingBridge`).
- **Off-Heap Allocators (`memory`):** `TbbAllocator`, `TbbArena`, `TbbMemoryPool`, `TbbSegmentAllocator`,
  `TbbVulkanCallbacks`, `JvmNativeTbbHook`, and `JZMemoryEngine` back Vulkan command structs, meshlet staging, and
  scratch buffers with TBBMalloc arenas so hot rendering loops allocate zero Java heap garbage.
- **Math & SIMD Acceleration (`math`):** `MklMath` (Intel oneMKL with `MklVectorFallback`), `GpuDataVectorAccelerator`
  (Java 25 Vector API index rebasing & column-major matrix math), `AdaptiveVectorLaneSelector`, `FP64PrecisionEngine`,
  and `QuadFp32`.

---

## 14. Compression, Persistence, Security & JVM Bootstrap

- **Compression & Database:** Runtime streaming uses **Zstandard (`zstd`)**, **Brotli (`brotli`)**, and **SQLite 3.49**
  (`org.xerial:sqlite-jdbc:3.49.1.0`). At build time, the custom Gradle plugin **`modules/GradleJargenZstd`** supports
  direct Zstd JAR packaging (`zstdFast`, `zstdBalanced`, `zstdUltra`, `zstdSuper`, `zstdDist`).
- **Topology-Aware Build Plugin (`modules/GradleAutoWorkers`):** Automatically detects host OS, architecture, hybrid
  P/E-Core counts, and routes Gradle `JavaCompile` and compression to P-Cores while placing `ProcessResources`, `Test`,
  and `Reobf` on E-Cores with reserved OS headroom.
- **Native JVM Bootstrap (`modules/JZNativeJVMManipulator` & `modules/JingZero_Launcher`):** A JVMTI native agent
  (`-agentpath:jz_jvm_manipulator-*.dll`) providing early display startup (`DisplayWindow`) and low-level runtime
  telemetry.
- **Security & Numerical Safety (`safety`, `exceptions`, `repair`, `amsi`):** Includes Windows AMSI bindings
  (`net.chiretallyn.amsi`), packet/resource-pack security mixins (`ClientPacketSecurityMixin`,
  `DownloadedPackSourceSecurityMixin`), and pervasive NaN/Inf poisoning guards (`DoubleTagNanForbidMixin`,
  `FloatTagNanForbidMixin`, `EntityNanForbidMixin`, `NbtIoNanForbidMixin`).

---

## 15. Profiling, Crash Forensics & Diagnostics Suite

JingZero ships first-class integration with **both NVIDIA and Intel hardware profiling toolchains**, controlled in-game
via `/jz profiler` (`JzProfilerCommand`):

- **Live Frame & Pass Telemetry:** `JzFrameProfiler` (2-second rolling stats + automatic spike dumps for `meshBuild`,
  `blasBuild`, `meshQueue`, `cloth`, `leash`, `fence`, `acq`, `submit`, `present`, `frac`, `sl`), `VulkanGpuProfiler`
  (17 named `VK_EXT_debug_utils` GPU pass timers), and `TraceTimelineRecorder`.
- **Native Profiler Backends:** `NvtxProfilerBackend` (**NVIDIA NVTX3** → Nsight Systems / Nsight Graphics / Nsight
  Compute), `VtuneProfilerBackend` (**Intel VTune ITT**), and `AdvisorProfilerBackend` (**Intel Advisor**).
- **Fail-Fast Vulkan Crash Forensics:** `VulkanCrashReporter`, `VulkanException`, and `VulkanDeviceLostException` emit
  full structured crash reports with active frame/slot, GPU metadata, thread stack, and `VK_EXT_device_fault` fault
  addresses. Controlled via `-Djz.vkFailFast=true`.
- **Validation Layer Toolkit (`tools/`):** Preconfigured
  `tools/vulkan_validation/{core,syncval,best,printf,gpuav}/vk_layer_settings.txt` profiles paired with
  `tools/parse_vk_validation.ps1` to verify **0 Core / 0 SyncVal errors & warnings**.

---

## 16. Build, Test, Validation & Profiling Guide

### Prerequisites

- **Java:** JDK 22 (Gradle daemon) & **JDK 25 LTS** (engine runtime, auto-checked by `:installOneJDK25`)
- **Vulkan SDK:** `1.4+` (`glslc`, `glslangValidator`, `spirv-link`)
- **GPU:** Vulkan 1.4-capable discrete/integrated GPU (HWRT + Mesh Shaders recommended)

### Common Commands (PowerShell / Windows)

```powershell
# Compile Java sources and all 29 Vulkan SPIR-V shaders
.\gradlew.bat compileJava compileShaders --no-daemon

# Run the 12-check Alpha Robustness, native lifecycle & OIDN/SDL3/Skia suite
.\gradlew.bat runAlphaRobustnessTestSuite -x compileShaders --no-daemon

# Launch Minecraft 1.20.1 on Bare-Metal Vulkan 1.4
.\gradlew.bat runClient -x compileShaders --no-daemon

# Launch directly for NVIDIA Nsight Graphics (no nsys wrapper)
.\gradlew.bat runClientGraphics --no-daemon

# Launch inside an interactive NVIDIA Nsight Systems session
.\gradlew.bat runClientNsys --no-daemon

# Parse Vulkan Core / Synchronization Validation logs
.\tools\parse_vk_validation.ps1
```

> **Useful JVM Diagnostic Flags:** `-Djz.profile=true` (enable live profiler telemetry), `-Djz.vkFailFast=true`
> (fail-fast Vulkan error reporting), `-Djz.disableStreamline=true` (bypass Streamline interposer), `-Djz.slVerbose=true`
> (verbose Streamline logs in `run/logs/streamline/sl.log`).

---

## 17. License & Credits

**License:** JingZero Source-Available License & All rights not expressly granted are reserved.
(`JZ-SAL v1.1 & ARNEGAR`) — see repository licensing terms.  
**Author:** Ahmet Enes (`Chiretallyn`) · [@chiretallyn on YouTube](https://www.youtube.com/@chiretallyn/videos)  
**Credits:** Gemini & Chiretallyn — built on top of open/vendor standards from Khronos Group (Vulkan / KTX2 / SPIR-V),
NVIDIA (Streamline / DLSS / Reflex / NVTX), Intel (oneTBB / oneMKL / Embree 4 / OpenVKL / OIDN / XeSS / VTune /
Advisor), Google (Skia), BEPUphysics v2, GLFW, SDL3, miniaudio, Zstandard, Brotli, and SQLite.
