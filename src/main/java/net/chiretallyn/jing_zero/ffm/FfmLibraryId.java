package net.chiretallyn.jing_zero.ffm;

/**
 * Canonical identifiers for all 20 native C/C++ libraries bridged through Panama FFM in JingZero.
 */
public enum FfmLibraryId {
    VULKAN("Vulkan 1.4 ICD / Volk / VMA"),
    SKIA("Skia 2D & Ganesh Vulkan"),
    TBB("Intel oneTBB & tbbmalloc"),
    MKL("Intel oneMKL BLAS / VML / DFTI / VSL"),
    EMBREE("Intel Embree 4 BVH Ray & Collision"),
    OPENVKL("Intel OpenVKL Volumetric Kernels"),
    OIDN("Intel Open Image Denoise 2"),
    MINIAUDIO("Miniaudio 0.11.26 Multichannel Audio"),
    SDL3("SDL 3 Gamepad / Wheel / Haptics"),
    GLFW("GLFW 3.4 Window & Raw Input"),
    ZSTD("Zstandard 1.5 Native Codec"),
    BROTLI("Brotli Asset & Stream Codec"),
    KTX2("Khronos KTX2 / BasisU UASTC-BC7"),
    SHADERC("Google libshaderc SPIR-V JIT"),
    DLSS_STREAMLINE("NVIDIA Streamline / DLSS / Reflex"),
    XESS("Intel XeSS 2 Vulkan Upscaler"),
    NVTX("NVIDIA NVTX 3 GPU/CPU Profiler"),
    VTUNE("Intel VTune ITT Profiler"),
    ADVISOR("Intel Advisor Annotation Bridge"),
    SQLITE("SQLite WAL Chunk Storage");

    private final String displayName;

    FfmLibraryId(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
