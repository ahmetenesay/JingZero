# JingZero — Architectural Notice & Legal Framework

**Copyright (c) 2026 Chiretallyn. All Rights Reserved (ARR).**

---

## 1. Proprietary Statement & Core Philosophy

**JingZero** (`jz`) is a next-generation, high-performance runtime engine and native hardware acceleration framework
engineered specifically for high-load graphical, physical, and computational simulation environments.

All original architectural designs, mathematical algorithms, native Java Panama FFM bindings, off-heap execution
pipelines, and associated software artifacts contained within this repository are the proprietary intellectual property
of **Chiretallyn**, protected under international copyright treaties, intellectual property conventions, and applicable
statutory laws.

Except as expressly authorized under the **JingZero Source-Available License (`LICENSE.md`)**, all rights are strictly
reserved.

---

## 2. Summary of Permitted & Prohibited Scope

| Action                         |    Status     | Conditions & Notes                                                                                 |
|:-------------------------------|:-------------:|:---------------------------------------------------------------------------------------------------|
| **Source Code Inspection**     | **PERMITTED** | For research, security auditing, and educational study.                                            |
| **Non-Commercial Integration** | **PERMITTED** | Allowed inside or outside Minecraft with full attribution to Chiretallyn & JingZero.               |
| **Mod Loader Porting**         | **PERMITTED** | Fabric, Quilt, etc. — **must** preserve exact logic flow, original name (`JingZero`), and license. |
| **Repository Forking & PRs**   | **PERMITTED** | Strictly for testing and submitting compliant Pull Requests per `CONTRIBUTING.md`.                 |
| **Commercial Exploitation**    | **FORBIDDEN** | No paid servers, commercial games, SaaS, or monetization without written consent.                  |
| **Modified Redistribution**    | **FORBIDDEN** | Do not modify source code and republish as a standalone fork or renamed project.                   |
| **Removing Attribution**       | **FORBIDDEN** | Original author notices, branding, and `NOTICE.md` must remain intact.                             |

---

## 3. Trademarks, Identity & Branding

The names and marks:

* **JingZero**
* **Chiretallyn**

alongside all associated logos, icons, styling, documentation formats, and brand identifiers are proprietary trademarks
and trade dress of the author. Any permitted integration or mod loader port must clearly display:

> *"Powered by JingZero Engine — Original Architecture by Chiretallyn."*

---

## 4. Third-Party Technologies, Libraries & Vendor SDKs

JingZero incorporates, ports, or interfaces with the following third-party open-source libraries and industry SDKs.
Their respective copyright holders retain all rights to their intellectual property under their applicable licenses:

### A. Physics & Core Simulation

* **`bepu` — BepuPhysics v2 (Extended Java Port):**
    * JingZero includes an extended, off-heap SIMD and hardware-accelerated Java 25 port of **BepuPhysics v2**,
      originally developed by Ross Nordby / Bepu Entertainment LLC and licensed under the **Apache License 2.0**.
      Original copyright notices and Apache-2.0 terms apply to the underlying upstream BepuPhysics v2 design.

### B. Graphics, Ray Tracing, Upscaling & UI

* **`vulkan` — Vulkan API & Headers (Khronos Group):**
    * Licensed under the **Apache License 2.0**. *Vulkan* is a registered trademark of the Khronos Group Inc.
* **`shaderc` — Google shaderc (`libshaderc`):**
    * Runtime GLSL-to-SPIR-V shader compilation library by Google LLC, licensed under the **Apache License 2.0**.
* **`ktx` — Khronos KTX Software (`libktx` / KTX2):**
    * GPU texture container and transcoding library by the Khronos Group Inc., licensed under the **Apache License
      2.0**.
* **`glfw` — GLFW:**
    * Multi-platform window, context, and input library, licensed under the **zlib/libpng License**.
* **`skia` — Google Skia Graphics Library:**
    * 2D hardware-accelerated graphics and vector rendering engine by Google LLC, licensed under the **BSD 3-Clause
      License**.
* **`dlss` — NVIDIA DLSS SDK:**
    * Deep Learning Super Sampling technology by NVIDIA Corporation. Governed by the **NVIDIA DLSS SDK License
      Agreement**. *NVIDIA* and *DLSS* are trademarks of NVIDIA Corporation.
* **`xess` — Intel XeSS (Xe Super Sampling):**
    * AI-enhanced upscaling SDK by Intel Corporation, governed by the **Intel XeSS SDK License**.

### C. Intel oneAPI & High-Performance Compute Kernels

* **`embree` — Intel Embree 4:**
    * High-performance ray tracing kernel library by Intel Corporation, licensed under the **Apache License 2.0**.
* **`mkl` — Intel oneMKL (oneAPI Math Kernel Library):**
    * Optimized math and linear algebra routines by Intel Corporation, governed by the **Intel Simplified Software
      License (ISSL)**.
* **`tbb` — Intel oneTBB (oneAPI Threading Building Blocks):**
    * Parallel task scheduling and concurrency library by Intel Corporation, licensed under the **Apache License 2.0**.
* **`oidn` — Intel Open Image Denoise:**
    * AI-based ray tracing denoising library by Intel Corporation, licensed under the **Apache License 2.0**.
* **`vkl` — Intel Open VKL (Open Volume Kernel Library):**
    * Volumetric computation and traversal kernel library by Intel Corporation, licensed under the **Apache License
      2.0**.
* **`advisor` & `vtune` — Intel Advisor & Intel VTune Profiler Instrumentation APIs:**
    * Performance profiling and telemetry annotation headers/APIs by Intel Corporation, governed by their respective
      Intel BSD / oneAPI licenses.

### D. Profiling, Audio & Compression

* **`nvtx` — NVIDIA Tools Extension (NVTX):**
    * Performance profiling markers and range annotations by NVIDIA Corporation, licensed under the **Apache License
      2.0**.
* **`miniaudio` — miniaudio:**
    * Single-file audio playback, capture, and 3D spatial DSP library by David Reid, dual-licensed under **Public
      Domain (Unlicense) / MIT-0**.
* **`brotli` — Google Brotli:**
    * Lossless data compression library by Google LLC, licensed under the **MIT License**.
* **`zstd` — Zstandard (`libzstd`):**
    * Fast real-time compression algorithm by Meta Platforms, Inc., dual-licensed under the **BSD 3-Clause License /
      GPLv2** (used under BSD 3-Clause).

### E. Ecosystem Disclaimer

* **Minecraft:** *Minecraft* is a registered trademark of Mojang AB / Microsoft Corporation. JingZero is an independent
  community project and is not affiliated with, endorsed, or approved by Mojang or Microsoft.

---

## 5. Warranty Disclaimer & Limitation of Liability

JINGZERO IS PROVIDED ON AN **"AS IS"** AND **"AS AVAILABLE"** BASIS, WITHOUT WARRANTIES OF ANY KIND, EXPRESS OR IMPLIED,
INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE, TITLE, ACCURACY, AND
NON-INFRINGEMENT.

IN NO EVENT SHALL THE COPYRIGHT HOLDER (**CHIRETALLYN**) OR ANY CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT,
INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES ARISING OUT OF THE USE OR INABILITY TO USE THIS SOFTWARE.

---

**Author & Project Lead:** Chiretallyn  
**Project:** JingZero Engine  
**All Rights Reserved (ARR) © 2026**