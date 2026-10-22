# JingZero (JZ) — Master Engine Architecture & Technical Roadmap

> **High-Performance Bare-Metal Native Modernization Engine for Minecraft 1.20.1**  
> *Engineered with OpenJDK 25 Foreign Function & Memory (FFM) API, Vulkan 1.3/1.4, GPU Skia, Intel oneAPI (oneTBB, oneMKL, Embree 4, Open VKL, OIDN), NVIDIA Streamline/DLSS 3.x, and Intel XeSS/XeFG.*

---

## 1. Executive Summary & Architectural Philosophy

JingZero (JZ) is a ground-up architectural overhaul designed to replace the legacy Java 1.1 / OpenGL 1.1–3.3 / LWJGL pipeline of Minecraft with a modern, bare-metal C/C++ native computing core. Operating on **OpenJDK 25** via **Project Panama Foreign Function & Memory (FFM) API**, JingZero completely bypasses Java Native Interface (JNI) overhead, legacy `java.awt`, `com.ibm.icu`, and OpenGL compatibility layers.

### Core Architectural Pillars
1. **Zero-Overhead Panama Interop:** 100% FFM `Linker`, `MethodHandle`, `Arena`, and `MemorySegment` native downcalls replacing JNI wrappers and garbage-generating bridging.
2. **Pure Bare-Metal Vulkan 1.3/1.4:** Stripping legacy OpenGL context via GLFW hints, establishing direct OS window surfaces (`VkWin32SurfaceCreateInfoKHR` via Win32 User32), and driving rendering with multi-stage über SPIR-V pipelines (`jing_uber.spv`).
3. **Hardware Acceleration Stack (Intel oneAPI & AI Upscaling):**
   - **Intel oneTBB:** Work-stealing task arenas, parallel algorithms, and flow graphs for asynchronous frame execution.
   - **Intel oneMKL:** AVX-512 / AMX accelerated BLAS (`cblas_sgemm`, `cblas_sgemv`) for 4x4 matrix and vector mathematics.
   - **Intel Embree 4:** High-performance Ray Tracing BVH construction and geometry intersection.
   - **Intel Open VKL:** Voxel volume sampling, density traversal, and sub-voxel light transport.
   - **Intel OIDN:** AI-driven real-time ray tracing denoising.
   - **NVIDIA DLSS 3.x / Intel XeSS:** Neural super-resolution, frame generation, ray reconstruction, and reflex low-latency integration.
4. **Vector Typography & 0% Tofu:** 100% GPU Skia & HarfBuzz vector rendering pipeline with direct RAM-based DirectWrite/GDI registration (`AddFontMemResourceEx`).
5. **Modern CPU Memory Topology:** Tailored for Intel Arrow Lake (e.g. Core Ultra 5 245K with 14 physical cores, L1/L2 prefetching, Generational Shenandoah GC, and compact object headers).
6. **Zstd-22 In-Memory Mod Loader Hijack:** Full RAM unpack of mods, dictionary-based Zstandard level 22 recompression, and Forge ModLauncher bytecode interception.

---

## 2. Global Architecture Topology

```mermaid
graph TD
    subgraph Host["Host Runtime & Hardware Tuning"]
        JDK25["OpenJDK 25 (Project Panama FFM)"]
        GC["Generational Shenandoah GC (Arrow Lake Core Ultra 5 245K Tuning)"]
        MEM["TbbArena (Confined Native MemorySegments & Auto Off-Heap Lifecycle)"]
    end

    subgraph NativeCore["High-Performance Native Compute Core"]
        TBB["Intel oneTBB (Parallel Flow Graphs & Task Scheduler)"]
        MKL["Intel oneMKL (AVX-512 BLAS cblas_sgemm / cblas_sgemv)"]
        EMBREE["Intel Embree 4 (BVH Build & Triangle/Voxel Intersection)"]
        VKL["Intel Open VKL (Voxel Volume Sampling & Traversal)"]
        OIDN["Intel OIDN (AI Denoising Filter Pipelines)"]
    end

    subgraph GraphicsPipeline["Bare-Metal Graphics & Presentation Engine"]
        WIN32["Bare-Metal OS Window (Win32 User32 / HWND Direct Coupling)"]
        VK["Pure Vulkan 1.3/1.4 (Zero-OpenGL, über SPV Pipelines, VMA)"]
        SKIA["GPU Skia 2D Engine (Vector HUD, DirectWrite In-Memory Fonts)"]
        AI_UPSCALERS["DLSS 3.x / Streamline & Intel XeSS / XeFG"]
    end

    subgraph GameLayer["Minecraft 1.20.1 & Forge Runtime Hijack"]
        FONTS["Unified Typography (jz_main.json Overwrite on minecraft:default)"]
        UI["Cyberpunk F3 Vector Telemetry & Adapted Inventory Layouts"]
        HIJACK["Zstd-22 In-Memory Mod Loader & SecureJarHandler Patch"]
        PHYSICS["Jolt High-Precision Physics Engine"]
    end

    Host --> NativeCore
    NativeCore --> GraphicsPipeline
    GraphicsPipeline --> GameLayer
```

---

## 3. Detailed Engineering Roadmap by Phases

### Phase 1: Engine Foundation, Panama FFM Loaders & Subsystem Structure
*Objective: Build robust cross-platform Panama loaders with SHA-256 integrity verification and organize modular namespaces.*

- [x] **Project Panama Linker Architecture:** Migration from legacy JNI to Java 25 `Linker.nativeLinker()` and `SymbolLookup.loaderLookup()`.
- [x] **Arrow Lake Hardware Optimization Profile:**
  - JVM parameters tuned for 14 physical cores (Core Ultra 5 245K).
  - L1/L2 cache prefetching (`AllocatePrefetchLines=4`, `AllocatePrefetchStepSize=64`, `AllocatePrefetchDistance=256`).
  - Generational Shenandoah GC (`-XX:+UseShenandoahGC`, `-XX:ShenandoahGCMode=generational`).
  - Metaspace (2G–4G) and CodeCache (1024M) allocation for Panama downcall handles and C2 JIT optimization.
- [x] **Native Loader Suite:**
  - [x] `TbbLoader` (6 platforms: Windows x64, Windows Arm64/WOA, Linux x64/Arm64, macOS x64/Arm64).
  - [x] `VulkanLoader` (Direct Vulkan instance & device dispatch).
  - [x] `SkiaLoader` (2D vector graphics & DirectWrite surface integration).
  - [x] `MklLoader` (Strictly 3 x64 platforms: Windows x64, Linux x64, macOS x64; explicit ARM rejection).
  - [x] `EmbreeLoader` (5 platforms: Windows x64, Linux x64/Arm64, macOS x64/Arm64; explicit WOA rejection).
  - [x] `VklLoader` (5 platforms: Open VKL volumetric kernel loader; explicit WOA rejection).
  - [x] `OidnLoader` (5 platforms: Open Image Denoise AI loader; explicit WOA rejection).
  - [x] `DlssLoader` & `XessLoader` (NVIDIA Streamline & Intel XeSS loaders).
- [x] **Ordered Engine Initialization (`JingZero.java`):**
  `TBB -> Vulkan -> Skia -> oneMKL -> Embree 4 -> Open VKL -> OIDN -> DLSS -> XeSS`.
- [x] **Module Folder Regrouping:**
  Organized jextract bindings across `embree`, `vkl`, `oidn`, and `mkl` into standard `callbacks/` and `types/` subpackages matching `dlss`, `xess`, and `skia`.
- [x] **`build.gradle` Decoupling:**
  Removed all `compileOnly` LWJGL and JOML dependencies, resolving Brigadier interfaces cleanly.

---

### Phase 2: Vector Typography & Zero-Tofu Font Engine
*Objective: Completely eradicate legacy AWT, ICU, and CPU text mangling, providing 100% GPU-rendered vector typography.*

- [x] **0% `java.awt`:** Completely removed `java.awt.Font` and `GraphicsEnvironment`.
- [x] **0% `com.ibm.icu` & 0% Java BiDi:** Sourced out `com.ibm.icu.text.Bidi`, `ArabicShaping`, and `java.text.Bidi`. All complex shaping is delegated directly to Skia / HarfBuzz on the GPU.
- [x] **Minecraft Resource Validation Alignment:**
  Renamed all 23 font assets in `assets/jing_zero/font/` to strictly lowercase `snake_case` (e.g. `league_spartan_bold.ttf`) complying with Minecraft's `[a-z0-9/._-]` regex constraint.
- [x] **Vanilla Font Overwrite:**
  - Replaced `assets/minecraft/font/default.json` with the comprehensive JingZero font provider table.
  - Replaced `assets/minecraft/font/alt.json` for enchanting table typography.
- [x] **RAM-Only DirectWrite Integration:**
  Windows GDI / DirectWrite font cache registration via in-memory Win32 `AddFontMemResourceEx` Panama downcalls without temporary disk files.
- [x] **Typography Coverage:**
  - UI / HUD: League Spartan (9 weights: Thin to Black, Variable).
  - Pixel / Containers: Jacquard 12.
  - Books & Signs: Comic Relief.
  - Accents & Titles: Concert One, Jacques Francois Shadow, Wire One.
  - Ancient Runes: Noto Sans Old Turkic (Göktürk U+10C00–U+10C48).
  - Emojis: Noto Emoji (full multi-weight zero-tofu rendering).
- [ ] **Skia Native Text Layout Bridge:**
  Direct binding to `SkTextBlob` / `SkParagraph` for advanced in-game multi-line formatting.

---

### Phase 3: Hardware-Accelerated Linear Algebra & oneMKL
*Objective: Replace scalar Java and JOML matrix operations with Intel oneMKL AVX-512 BLAS routines.*

- [x] **`net.chiretallyn.jing_zero.math.MklMath` Core:**
  - 4x4 matrix multiplication (`multiply4x4`) via `MKLNative.cblas_sgemm` (AVX-512 / AMX acceleration).
  - 4D vector transformation (`transformVector4`) via `MKLNative.cblas_sgemv`.
  - Pure CPU SIMD fallback for non-x64 platforms.
- [ ] **Camera & Projection Matrix Replacement:**
  Route Minecraft `GameRenderer`, `Camera`, and `PoseStack` model-view-projection calculations through MKL BLAS.
- [ ] **Frustum Culling & Bounding Box Acceleration:**
  Batch transform chunk and entity bounding boxes using oneMKL vector dot products (`cblas_sdot`) and matrix transforms.
- [ ] **SIMD Mesh Transforms:**
  Accelerate animated model vertex bone-weighting using oneMKL sparse/dense BLAS.

---

### Phase 4: Bare-Metal Vulkan 1.3/1.4 Graphics Pipeline
*Objective: Complete eradication of OpenGL from the render pipeline.*

- [x] **OpenGL Context Stripping:**
  Intercept GLFW window hints in `WindowMixin` prior to window creation to configure `GLFW_CLIENT_API = GLFW_NO_API`.
- [x] **Bare-Metal Surface Hooking:**
  Direct native HWND / Win32 surface creation via `VulkanWindowBridge` (`VkWin32SurfaceCreateInfoKHR`).
- [x] **Multi-Stage über SPIR-V Compilation:**
  Gradle build task `compileAndLinkUberSpirv` compiles 14 GLSL shader stages with `glslc` and links them into `jing_uber.spv` with `spirv-link`.
- [ ] **Vulkan Swapchain & Presentation:**
  Complete Vulkan presentation loop (`beginFrame`, `endFrame`, `vkQueuePresentKHR`) replacing Blaze3D buffer swaps.
- [ ] **Vulkan Memory Allocator (VMA):**
  Off-heap memory allocation for high-bandwidth chunk vertex buffers and texture arrays.
- [ ] **Pipeline Cache & Dynamic State:**
  Vulkan pipeline state object (PSO) caching to eliminate in-game micro-stutters during shader permutation switches.

---

### Phase 5: Ray Tracing, Voxel Volumes & Neural Reconstruction
*Objective: Next-generation block tracing, volumetric light transport, and AI denoising.*

- [ ] **Intel Embree 4 Geometry Kernels:**
  - Real-time BVH (Bounding Volume Hierarchy) generation for dynamic chunk geometry.
  - Ray-triangle and ray-box intersection tests for hardware-accelerated ray tracing and physics line-of-sight.
- [ ] **Intel Open VKL Volumetric Voxel Traversal:**
  - Volumetric density sampling for clouds, fog, water caustics, and subterranean atmospheric scattering.
  - Voxel grid traversal for lighting and sound propagation.
- [ ] **Intel Open Image Denoise (OIDN):**
  - Real-time AI denoising filters executing on Vulkan compute buffers for path-traced lighting passes.
- [ ] **Neural Super-Resolution & Frame Generation:**
  - **NVIDIA DLSS 3.x / Streamline:** DLSS Super Resolution (DLSS-SR), Frame Generation (DLSS-FG), Ray Reconstruction (DLSS-RR), and NVIDIA Reflex.
  - **Intel XeSS / XeFG:** Cross-vendor AI upscaling and frame interpolation via Intel XeSS runtime.

---

### Phase 6: Forge Hijack & Zstd-22 In-Memory Mod Compression
*Objective: In-memory mod loading, radical storage optimization, and ModLauncher bypass.*

- [ ] **In-Memory Mod Scanning & Recompression:**
  - Engine scans `run/mods` on startup.
  - Mod JARs decompressed in RAM and recompressed using Zstandard level 22 (`zstd-jni:1.5.7-14`) with custom dictionary training.
  - Compressed archives written back to disk, slashing mod directory footprint by 60–80%.
- [ ] **Forge ModLauncher / SecureJarHandler Hijack:**
  - Bytecode transformation hook into Forge's `SecureJarHandler` and `ModuleClassLoader`.
  - Enables Forge to read and stream Zstd-22 compressed archives directly into JVM memory segments without extracting temporary JAR files to disk.

---

### Phase 7: Physics & Telemetry Subsystems
*Objective: High-precision physics simulation and cyberpunk vector UI.*

- [x] **Cyberpunk Vector Telemetry (F3 Overlay):**
  - 100% GPU Skia vector HUD overlay with real-time FPS/frametime graphs, memory gauges, thermals, and coordinate widgets.
  - High-contrast drop-shadow typography and clean outline shaders.
- [x] **Adapted GUI Layouts:**
  - Custom vector adapters for containers: generic 27/54 chest, anvil, crafting table, furnace, smoker, blast furnace, and smithing table.
- [ ] **Jolt Physics Integration:**
  - Replacing Minecraft vanilla axis-aligned bounding box (AABB) collisions with Jolt Physics rigid bodies, spatial queries, and multi-threaded collision detection.

---

## 4. Current Milestone Matrix

| Subsystem | Component | Status | Target Phase |
| :--- | :--- | :---: | :---: |
| **Toolchain** | OpenJDK 25 Panama FFM Linker | **DONE** | Phase 1 |
| **CPU Tuning** | Arrow Lake Core Ultra 5 245K Prefetch & GC | **DONE** | Phase 1 |
| **Native Loaders** | TBB (6), Vulkan, Skia, MKL (3), Embree (5), VKL (5), OIDN (5), DLSS, XeSS | **DONE** | Phase 1 |
| **Subpackages** | Callbacks & Types folder grouping (`embree`, `vkl`, `oidn`, `mkl`) | **DONE** | Phase 1 |
| **Typography** | 0% AWT, 0% ICU, 0% Java BiDi | **DONE** | Phase 2 |
| **Typography** | Unified `jz_main.json` / `minecraft:default` overwrite (23 TTFs) | **DONE** | Phase 2 |
| **Math** | Intel oneMKL `cblas_sgemm` & `cblas_sgemv` (`MklMath.java`) | **DONE** | Phase 3 |
| **Windowing** | GLFW OpenGL context stripping & `WindowMixin` hook | **DONE** | Phase 4 |
| **Windowing** | Win32 bare-metal HWND / Vulkan surface bridge | **DONE** | Phase 4 |
| **Shaders** | Multi-stage über SPIR-V compilation (`jing_uber.spv`) | **DONE** | Phase 4 |
| **Graphics** | Pure Vulkan Swapchain & Blaze3D GL presentation bypass | *ACTIVE* | Phase 4 |
| **Math** | Global camera & matrix transformation pipeline via MKL | *PLANNED* | Phase 3 |
| **Ray Tracing** | Embree 4 BVH + Open VKL volumetric density pipeline | *PLANNED* | Phase 5 |
| **AI Upscaling** | DLSS 3.x Frame Generation & XeSS/XeFG runtime bridge | *PLANNED* | Phase 5 |
| **Mod Loader** | Zstd-22 in-memory recompression & Forge hijack | *PLANNED* | Phase 6 |
| **Physics** | Jolt Physics rigid body collision integration | *PLANNED* | Phase 7 |

---

*Authored for the JingZero Core Development Team.*
