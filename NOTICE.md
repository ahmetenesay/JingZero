# JingZero & ComputeSIMD — Architectural Notice & Legal Framework

**Copyright (c) 2026 Chiretallyn. All Rights Reserved (ARR).**

---

## 1. Proprietary Statement & Core Philosophy

**JingZero** is a next-generation, high-performance runtime infrastructure and native acceleration framework engineered specifically for high-load graphical, physical, and computational simulation environments.

All original architectural designs, mathematical algorithms, native kernels, and associated software artifacts contained within this repository are the proprietary intellectual property of **Chiretallyn**, protected under international copyright treaties, intellectual property conventions, and applicable statutory laws.

Except as expressly authorized under the **Limited Permitted Scope** defined in Section 2, all rights are strictly reserved.

---

## 2. Limited Permitted Scope (ARR / Source-Available Model)

To encourage technical research, academic review, vulnerability assessment, and upstream collaborative contributions, the copyright holder grants a **strictly limited, non-exclusive, revocable license** under the following exclusive conditions:

### Permitted Actions:
1. **Source Inspection & Code Review**:
   - You may view, audit, analyze, benchmark, and evaluate the source code for private study, security inspection, and educational comprehension.
2. **Repository Forking**:
   - You may create a fork of this repository **exclusively** for the purpose of personal experimentation, academic research, or drafting and testing improvements intended for submission back to the upstream project.
3. **Pull Requests & Contributions**:
   - You are explicitly encouraged to submit pull requests, bug fixes, algorithmic optimizations, and native platform enhancements to the official JingZero repository.

### Strictly Prohibited Actions (Without Prior Written Consent):
- **NO Commercial Exploitation**: You may NOT sell, rent, lease, monetize, sublicense, bundle, or utilize JingZero or ComputeSIMD in any commercial product, commercial SaaS platform, paid gaming server, or revenue-generating software.
- **NO Closed-Source or Third-Party Redistribution**: You may NOT repackage, mirror, rehost, or redistribute standalone binaries or compiled distributions of JingZero/ComputeSIMD under a different project name or license without explicit written authorization.
- **NO Plagiarism or Derivative Sublicensing**: You may NOT extract original algorithms, native SIMD kernels, or architectural components for use in competing proprietary engines, nor may you strip copyright headers or author attributions.

---

## 3. Pull Requests, Inventions & Contributions

Contributions to JingZero are subject to the following binding criteria:

1. **Submission**: Pull requests, algorithmic enhancements, and patches submitted to the JingZero project are reviewed at the sole discretion of the maintainer (**Chiretallyn**).
2. **Review & Governance**: The copyright holder retains the unfettered right to accept, modify, refactor, reject, postpone, or close any pull request or contribution without obligation to state justification.
3. **Contribution Licensing**: By submitting a pull request or patch, the contributor irrevocably grants **Chiretallyn** a perpetual, worldwide, non-exclusive, royalty-free, transferable, and sublicensable license to incorporate, modify, compile, optimize, and distribute the submitted material as part of JingZero and its derivative works.
4. **Originality Representation**: Contributors represent and warrant that all submitted code is their own original work or is accompanied by verifiable, legally compliant open-source rights.

---

## 4. Trademarks, Identity & Branding

The names and marks:
- **JingZero**
- **ComputeSIMD**
- **CSIMD**
- **Chiretallyn**

alongside all associated logos, icons, styling, documentation formats, and brand identifiers are proprietary trademarks and trade dress of the author. 

- Forking or reviewing the code confers **zero license** to use these identifiers for any external or competing product.
- Any authorized fork or research reproduction must clearly and conspicuously state:
  > *"Independent experimental fork based on the original JingZero / ComputeSIMD architecture created by Chiretallyn."*

---

## 5. Architectural Deep-Dive: ComputeSIMD (CSIMD)

**ComputeSIMD (CSIMD)** is the monolithic, low-level mathematical and computational accelerator powering JingZero. It represents thousands of hours of bare-metal silicon engineering, unifying discrete vector hardware units across x86-64 and ARM64 platforms into a coherent, off-heap acceleration subsystem.

### A. Mathematical & Vector Core
- **128-bit, 256-bit & 512-bit SIMD Execution**: Hand-crafted assembly and vector intrinsic pipelines (`immintrin.h`, `arm_neon.h`):
  - **AVX-512 (F, VL, DQ, CD)**: 512-bit vector processing evaluating up to 16 bounding boxes or vector projections per clock cycle.
  - **AVX2 + FMA3**: 256-bit vectorized floating-point fused multiply-accumulate operations delivering up to 16 FLOPs per core cycle.
  - **ARM NEON**: 100% feature-complete 128-bit NEON intrinsics parity (`vld1q_f32`, `vfmaq_f32`, `vsubq_f32`, `vaddq_f32`) ensuring native acceleration on Apple Silicon (M1–M4) and Qualcomm Snapdragon X Elite processors.
  - **SSE4.1 / SSE4.2**: Backward-compatible SIMD vector pipelines with hardware dot-product (`_mm_dp_ps`).

### B. Rigid Body Physics & Spatial Culling Core
- **PGS (Projected Gauss-Seidel) Physics Integrator**:
  - High-throughput rigid body kinematic integration resolving positions, linear velocities, angular velocities, and quaternion normalizations across tens of thousands of off-heap entities per millisecond.
  - Dual-path solver: SIMD Floating-Point Unit (FPU) pipeline running in tandem with a Fixed-Point (16.16) Integer ALU Cascade fallback.
  - Built-in `std::isfinite` sanitization and bounds clamping preventing numerical instability, NaN poisoning, and floating-point overflow.
- **Hierarchical Spatial Culling**:
  - 6-plane Frustum Culling with early-out rejection tested against massive AABB (Axis-Aligned Bounding Box) streams.
  - Accelerated Ray-AABB intersection kernels processing voxel raycasts and line-of-sight checks at silicon line rates.

### C. Dual-Engine Hardware Artificial Intelligence
- **Tier 1: Intel OpenVINO Dynamic Deep Learning Engine**:
  - Constructs multi-layer neural network inference topologies in RAM without requiring static ONNX/XML model assets.
  - Automatic hardware dispatch across **NPU $\rightarrow$ iGPU $\rightarrow$ CPU** via Intel AUTO plugin execution.
  - Dedicated context separation between 1D Workload Prediction models and 2D Spatial Heatmap Convolutional Networks (CNNs).
- **Tier 2: Static Tiny-ML Micro-Inference Engine**:
  - Zero-dependency, zero-allocation embedded neural network ($3 \text{ inputs} \rightarrow 8 \text{ hidden ReLU} \rightarrow 1 \text{ output}$) compiled directly into native opcodes.
  - Automatically activates if NPU or OpenVINO runtimes are absent, computing real-time physical workload saturation heuristics in under 20 nanoseconds.

### D. Real-Time Telemetry & Hardware Execution Port Balancer
- **Live Latency Sampler**:
  - Samples real execution duration using monotonic high-resolution hardware steady clocks.
  - Calculates running Exponential Moving Average (EMA) and tick latency variance to accurately quantify CPU/GPU saturation.
- **Heterogeneous ALU/FPU Routing**:
  - Dynamically routes computational workloads: when FPU pipeline pressure exceeds safety thresholds ($>90\%$), workloads cascade into Integer ALUs using custom double-float and fixed-point representations.

### E. Hardware Cryptography & Quantum Entropy Engine
- **Silicon Direct Entropy (Hardware TRNG / CSPRNG)**:
  - Direct harvesting of thermal noise and quantum diode entropy via x86 `RDRAND` / `RDSEED` and ARMv8.5-A `RNDR` / `RNDRRS`.
  - Capable of saturating off-heap Java memory buffers with cryptographic-grade entropy at gigabytes per second with zero OS syscalls.
- **64-bit PRNG (Xoshiro256\*\*)**:
  - High-throughput procedural generation generator with a period of $2^{256}-1$, generating billions of uniform random floats per second with zero JVM garbage collection.
- **Hardware AES-128 & AES-256 (CTR Mode)**:
  - Pipelined hardware acceleration utilizing Intel `AES-NI` (`_mm_aesenc_si128`) and ARMv8 Cryptographic Extensions (`vaeseq_u8`).
  - Achieves 8–12 GB/s throughput for network packet encryption, asset decryption, and save-state protection.
- **Hardware SHA-256 (NIST FIPS 180-4)**:
  - Accelerated digest generation using Intel `SHA-NI` and ARM SHA-256 instructions for anti-cheat verification and real-time state signing.

### F. Multi-Core Graph Orchestration (Intel oneTBB)
- **Asynchronous Flow Graph Pipeline**:
  - Directed Acyclic Graph (DAG) task arenas mapping execution nodes dynamically across P-Cores (Performance) and E-Cores (Efficiency) via Intel Thread Director hints.

---

## 6. Java Panama Foreign Function & Memory (FFM) Integration

- All native capabilities are bound to the Java Virtual Machine using **Project Panama (JEP 454 / JDK 25)**.
- Off-heap memory allocation via `java.lang.foreign.Arena` guarantees zero-copy native memory transfers and total elimination of Java Garbage Collection pauses.
- Generated bindings created via `jextract-25` are strictly maintained in sync with the authoritative C++ header.

---

## 7. Third-Party Technologies & Ecosystem Disclaimers

JingZero and ComputeSIMD interface with external platforms and industry-standard SDKs. The respective owners retain all rights to their intellectual property:

1. **Intel Corporation**:
   - **Intel oneTBB (Threading Building Blocks)** and **Intel OpenVINO Toolkit** are registered trademarks and software technologies of Intel Corporation. They are governed by their respective Apache-2.0 and third-party licenses.
   - Use of Intel technologies within JingZero does not constitute an endorsement or direct partnership by Intel Corporation.
2. **Microsoft Corporation & Mojang Studios**:
   - **Minecraft** is a registered trademark of Mojang AB / Microsoft Corporation. JingZero is an independent community project and is not affiliated with or approved by Mojang or Microsoft.
3. **Khronos Group**:
   - **OpenGL** and **Vulkan** are trademarks of the Khronos Group Inc.

---

## 8. Warranty Disclaimer & Limitation of Liability

JINGZERO AND COMPUTESIMD ARE PROVIDED ON AN **"AS IS"** AND **"AS AVAILABLE"** BASIS, WITHOUT WARRANTIES OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE, TITLE, ACCURACY, AND NON-INFRINGEMENT.

IN NO EVENT SHALL THE COPYRIGHT HOLDER (**CHIRETALLYN**) OR ANY CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, REVENUE, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

---

## 9. Summary Matrix of Rights

| Action | Status | Notes |
| :--- | :---: | :--- |
| **Source Code Inspection** | **PERMITTED** | For research, security auditing, and educational study. |
| **Repository Forking** | **PERMITTED** | Restricted to technical testing and preparing pull requests. |
| **Pull Requests & Patches** | **ENCOURAGED** | Subject to upstream review and maintainer approval. |
| **Commercial Exploitation** | **FORBIDDEN** | Requires explicit, written commercial licensing from Chiretallyn. |
| **Closed-Source Redistribution** | **FORBIDDEN** | You may not re-license, redistribute, or sell compiled binaries. |
| **Removing Attribution** | **FORBIDDEN** | Original author notices and trade dress must remain intact. |

---

**Author & Project Lead:** Chiretallyn  
**Project:** JingZero / ComputeSIMD Engine  
**All Rights Reserved (ARR) © 2026**
