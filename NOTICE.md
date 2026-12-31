# JingZero — Architectural Notice & Third-Party Attributions

**Copyright (c) 2026 Chiretallyn. Licensed under the JingZero Source-Available License (JZ-SAL v1.1). All rights not
expressly granted are reserved.**

---

## 1. Proprietary Core (`jz`)

All original architectural designs, Java 25 Project Panama (FFM) bindings, rendering pipelines, engine orchestration,
and software artifacts under `jz` are the original intellectual property of **Chiretallyn**, governed by the **JingZero
Source-Available License (JZ-SAL v1.1)** (`LICENSE.md`).

---

## 2. Third-Party Libraries, Ports & Vendor SDK Attributions

JingZero incorporates, ports, or interfaces with the following third-party technologies. All respective owners retain
full intellectual property rights over their components:

### A. Physics, Math & Engine Optimization Ports

* **BepuPhysics v2 (`bepu`)**
    * **Copyright:** Copyright (c) Ross Nordby / Bepu Entertainment LLC.
    * **License:** Apache License 2.0.
    * **Notice:** JingZero includes an extended, off-heap SIMD and hardware-accelerated Java 25 port of BepuPhysics v2,
      integrating custom native acceleration hooks while preserving upstream physics logic.
* **Lithium (`lithium`)**
    * **Copyright:** Copyright (c) CaffeineMC / JellySquid, 2No2Name & Contributors.
    * **License:** GNU Lesser General Public License v3.0 (LGPLv3; see
      `src/main/java/net/caffeinemc/lithium/LICENSE_LITHIUM.txt` and `NOTICE_LITHIUM.txt`).
    * **Notice:** JingZero ports Minecraft 1.20.1 + Forge 47.4.10 optimizations cleanly under
      `net.caffeinemc.lithium` via `lithium.mixins.json` (zero-allocation enum/composter/chunk-random helpers,
      FastUtil collections across NBT/attributes/brains/chunk tickers/entity trackers/chunk tickets,
      VoxelShape/CubePointRange/full-block caches, active-only pathfinding navigation tracking, bucketed
      `OrderedTickQueue` scheduler, chunk-interior redstone wire evaluation, Forge-safe zero-stream hopper
      checks, and stream-free AI/raid optimizations), while omitting subsystems already superseded by JingZero's
      TBB/MKL/Embree/BEPU/Vector-API engines.
* **FerriteCore (`malte0811.ferritecore`)** — Minecraft memory usage optimizations (`FastMap` state/property
  storage, collision/occlusion `BlockStateCache` VoxelShape deduplication, `ModelResourceLocation` string
  sharing, `BakedQuad` vertex interning, multipart model & predicate canonicalization).
    * **Source:** FerriteCore (`https://github.com/malte0811/FerriteCore`) by malte0811 and contributors.
    * **License:** MIT License (see `src/main/java/malte0811/ferritecore/LICENSE_FERRITECORE.txt` and
      `NOTICE_FERRITECORE.txt`).
* **LazyDFU (`me.steinborn.lazydfu`)** — Defers DataFixerUpper rule compilation until an older world actually
  requires upgrading (`SharedConstantsMixin` via `lazydfu.mixins.json`).
    * **Source:** LazyDFU (`https://github.com/astei/lazydfu`) by Andrew Steinborn.
    * **License:** MIT License (see `src/main/java/me/steinborn/lazydfu/LICENSE_LAZYDFU.txt` and
      `NOTICE_LAZYDFU.txt`).
* **Krypton (`me.steinborn.krypton`)** — High-throughput Netty packet pipeline (`Varint21FrameDecoder`,
  `MinecraftVarintPrepender`, `FriendlyByteBuf` VarInt/UTF-8 micro-optimizations, Velocity native zlib
  compression and AES-CFB8 encryption with automatic Java fallback via `com.velocitypowered:velocity-native`).
    * **Source:** Krypton (`https://github.com/astei/krypton`) by Andrew Steinborn & Contributors.
    * **License:** GNU Lesser General Public License v3.0 (LGPLv3; see
      `src/main/java/me/steinborn/krypton/LICENSE_KRYPTON.txt` and `NOTICE_KRYPTON.txt`).
* **ModernFix (`org.embeddedt.modernfix`)** — Selective non-conflicting 1.20.1 + Forge optimizations
  (`AttributeSupplier` FastUtil compaction & template interning, `ForgeRegistry` bit-scan caching, redundant
  `@ObjectHolder` cleanup, `PotentialSpawns` zero-alloc event lists, `LazySearchTree`, `CreativeModeTab`
  memoization, `ModelDataManager` & `RegistryOps` CME fixes via `modernfix.mixins.json`).
    * **Source:** ModernFix (`https://github.com/embeddedt/ModernFix`) by embeddedt & Contributors.
    * **License:** GNU Lesser General Public License v3.0 (LGPLv3; see
      `src/main/java/org/embeddedt/modernfix/LICENSE_MODERNFIX.txt` and `NOTICE_MODERNFIX.txt`).

### B. Intel® oneAPI, Ray Tracing & Upscaling Technologies

* **Intel® Embree (`embree`)** — High-Performance Ray Tracing Kernels. Licensed under the Apache License 2.0.
* **Intel® Open Volume Kernel Library (`vkl`)** — Volume Rendering & Sampling Kernels. Licensed under the Apache License
  2.0.
* **Intel® Open Image Denoise (`oidn`)** — AI-Accelerated Ray Tracing Denoising Filters. Licensed under the Apache
  License 2.0.
* **Intel® oneAPI Threading Building Blocks (`tbb`)** — Parallel Task Scheduling & Flow Graph Runtime. Licensed under
  the Apache License 2.0.
* **Intel® oneAPI Math Kernel Library (`mkl`)** — Vector & Matrix Math Routines. Governed by the Intel Simplified
  Software License (ISSL).
* **Intel® XeSS (`xess`)** — Xe Super Sampling Upscaling SDK. Governed by the Intel XeSS SDK License.
* **Intel® Advisor (`advisor`) & Intel® VTune™ Profiler (`vtune`)** — Performance Analysis & Instrumentation APIs
  (`ittnotify`). Licensed under the BSD 3-Clause / Apache License 2.0.

### C. NVIDIA® Technologies

* **NVIDIA® DLSS (`dlss`)** — Deep Learning Super Sampling SDK. Copyright (c) NVIDIA Corporation. Governed by the NVIDIA
  RTX SDKs License Agreement.
* **NVIDIA® Tools Extension (`nvtx`)** — Performance Profiling & Instrumentation Annotations. Copyright (c) NVIDIA
  Corporation. Licensed under the Apache License 2.0.

### D. Graphics, Shaders, Windowing & UI

* **Vulkan® (`vulkan`)** — Cross-Platform 3D Graphics and Compute API. Vulkan and the Vulkan logo are registered
  trademarks of the Khronos Group Inc. Headers/bindings licensed under the Apache License 2.0.
* **Google Shaderc (`shaderc`)** — Runtime GLSL/HLSL to SPIR-V Compiler (`libshaderc`). Copyright (c) The Shaderc
  Authors / Google LLC. Licensed under the Apache License 2.0.
* **KTX™ (`ktx`) — Khronos Texture (`libktx`)** — GPU Texture Container & Basis Universal Transcoding. Copyright (c) The
  Khronos Group Inc. Licensed under the Apache License 2.0.
* **GLFW (`glfw`)** — Multi-Platform Window, Context & Input Library. Copyright (c) Marcus Geelnard & Camilla Löwy.
  Licensed under the zlib/libpng License.
* **SDL3 (`sdl`)** — Simple DirectMedia Layer 3 for Gamepad Input & Force-Feedback Haptics. Copyright (c) Sam Lantinga
  & SDL Contributors. Licensed under the zlib License.
* **Skia (`skia`)** — 2D Graphics & UI Rendering Engine. Copyright (c) Google Inc. Licensed under the BSD 3-Clause
  License.

### E. Audio & Compression

* **miniaudio (`miniaudio`)** — Single-File Audio Playback & Spatial DSP Engine. Copyright (c) David Reid. Licensed
  under the MIT-0 (Public Domain Equivalent) License.
* **Brotli (`brotli`)** — Lossless Compression Algorithm. Copyright (c) Google Inc. Licensed under the MIT License.
* **Zstandard (`zstd`)** — Fast Real-Time Compression Algorithm. Copyright (c) Meta Platforms, Inc. and affiliates.
  Licensed under the BSD 3-Clause License.

### F. Platform Security & External Runtime Dependencies

* **Windows AMSI (`amsi`)** — Antimalware Scan Interface (`amsi.dll` dynamically loaded from `%SystemRoot%\System32`
  on Windows via Project Panama FFM / C++20 JVMTI agent). Copyright (c) Microsoft Corporation. Governed by the
  Microsoft Windows SDK License Terms.
* **SQLite JDBC (`org.xerial:sqlite-jdbc`)** — Resolved externally via **Maven Central** at build/runtime (not vendored
  or bundled in this repository). `sqlite-jdbc` is licensed under the Apache License 2.0; the underlying SQLite
  database engine is in the Public Domain.

### G. Ecosystem Disclaimers

* **Minecraft** is a registered trademark of **Mojang AB / Microsoft Corporation**. JingZero is an independent project
  and is not affiliated with, endorsed by, or approved by Mojang Studios or Microsoft Corporation.