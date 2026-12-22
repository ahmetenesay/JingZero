package net.chiretallyn.jing_zero.internal.platform;

import net.chiretallyn.jing_zero.NativeLoader;
import net.chiretallyn.jing_zero.audio.acoustic.JavaBvhAcousticFallback;
import net.chiretallyn.jing_zero.math.MklVectorFallback;
import net.chiretallyn.jing_zero.platform.*;

import java.util.List;

/**
 * Standalone verification suite for JingZero's Cross-Platform Fallback Ladder,
 * JDK 25 Vector API math fallback, and pure Java slab-intersection BVH acoustic fallback.
 */
public final class CrossPlatformFallbackLadderTest {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAILED: " + msg);
        }
        passed++;
    }

    private static void checkNear(float expected, float actual, float eps, String msg) {
        if (Math.abs(expected - actual) > eps) {
            throw new AssertionError("FAILED: " + msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
        passed++;
    }

    static void main(String[] args) {
        platformBinaryMatrixMatchesShippedAssetsAcrossAllSixTargets();
        fallbackLadderDegradesGracefullyWithoutThrowing();
        expectedBackendSelectorMatchesDesignAcrossPlatforms();
        mklVectorFallbackMatchesScalarLinearAlgebra();
        javaBvhAcousticFallbackHitsClosestBoxAccurately();
        System.out.println("[CrossPlatformFallbackLadderTest] ALL " + passed + " ASSERTIONS PASSED! SIMD="
                + MklVectorFallback.getActiveSimdDescription());
    }

    private static void platformBinaryMatrixMatchesShippedAssetsAcrossAllSixTargets() {
        for (String cap : List.of("mkl", "dlss", "xess", "embree", "vkl", "oidn", "tbb", "vulkan",
                "skia", "miniaudio", "sdl", "glfw", "zstd", "brotli")) {
            check(PlatformConstants.supportsNativeBinary(cap, NativeLoader.Platform.WINDOWS_X64),
                    "windows-x64 must support " + cap);
        }

        for (NativeLoader.Platform arm : List.of(
                NativeLoader.Platform.WINDOWS_ARM64,
                NativeLoader.Platform.LINUX_ARM64,
                NativeLoader.Platform.MACOS_ARM64)) {
            check(!PlatformConstants.supportsNativeBinary("mkl", arm), arm + " must fall back off MKL");
            check(!PlatformConstants.supportsNativeBinary("dlss", arm), arm + " must fall back off DLSS");
            check(!PlatformConstants.supportsNativeBinary("xess", arm), arm + " must fall back off XeSS");
        }

        for (NativeLoader.Platform nonWinX64 : List.of(NativeLoader.Platform.LINUX_X64, NativeLoader.Platform.MACOS_X64)) {
            check(PlatformConstants.supportsNativeBinary("mkl", nonWinX64), nonWinX64 + " supports MKL");
            check(PlatformConstants.supportsNativeBinary("oidn", nonWinX64), nonWinX64 + " supports OIDN");
            check(PlatformConstants.supportsNativeBinary("embree", nonWinX64), nonWinX64 + " supports Embree");
            check(!PlatformConstants.supportsNativeBinary("dlss", nonWinX64), nonWinX64 + " lacks DLSS");
            check(!PlatformConstants.supportsNativeBinary("xess", nonWinX64), nonWinX64 + " lacks XeSS");
        }

        check(PlatformConstants.supportsNativeBinary("oidn", NativeLoader.Platform.LINUX_ARM64),
                "linux-arm64 ships OIDN CPU");
        check(!PlatformConstants.supportsNativeBinary("embree", NativeLoader.Platform.WINDOWS_ARM64),
                "windows-arm64 falls back off Embree");
        check(!PlatformConstants.supportsNativeBinary("vkl", NativeLoader.Platform.WINDOWS_ARM64),
                "windows-arm64 falls back off OpenVKL");
        check(!PlatformConstants.supportsNativeBinary("oidn", NativeLoader.Platform.WINDOWS_ARM64),
                "windows-arm64 falls back off OIDN");
    }

    private static void fallbackLadderDegradesGracefullyWithoutThrowing() {
        var res = FallbackLadder.resolve("test_cap", List.of(
                FallbackLadder.Candidate.of(0, "UnavailNative", false, () -> {
                    throw new AssertionError("Should never execute disallowed platform candidate");
                }, "Unavailable"),
                FallbackLadder.Candidate.of(1, "CrashingNative", true, () -> {
                    throw new UnsupportedOperationException("Simulated missing driver");
                }, "Broken"),
                FallbackLadder.Candidate.fallback(2, "JDK25-VectorAPI", "Healthy SIMD fallback")
        ));
        check(res.activeTier() == 2, "must degrade to tier 2");
        check("JDK25-VectorAPI".equals(res.backendName()), "must pick JDK25-VectorAPI");
        check(res.isFallback(), "isFallback must be true");
    }

    private static void expectedBackendSelectorMatchesDesignAcrossPlatforms() {
        check("oneMKL".equals(FallbackLadder.selectExpectedBackend("mkl", NativeLoader.Platform.WINDOWS_X64)), "win-x64 MKL");
        check("JDK25-VectorAPI".equals(FallbackLadder.selectExpectedBackend("mkl", NativeLoader.Platform.MACOS_ARM64)), "mac-arm64 VectorAPI");
        check("NVIDIA-DLSS".equals(FallbackLadder.selectExpectedBackend("dlss", NativeLoader.Platform.WINDOWS_X64)), "win-x64 DLSS");
        check("SPIR-V-Upscale".equals(FallbackLadder.selectExpectedBackend("dlss", NativeLoader.Platform.LINUX_X64)), "lin-x64 SPIR-V");
        check("Java-BVH-VectorAPI".equals(FallbackLadder.selectExpectedBackend("embree", NativeLoader.Platform.WINDOWS_ARM64)), "win-arm64 BVH");
        check("OIDN".equals(FallbackLadder.selectExpectedBackend("oidn", NativeLoader.Platform.LINUX_ARM64)), "lin-arm64 OIDN");
    }

    private static void mklVectorFallbackMatchesScalarLinearAlgebra() {
        float[] a = {
                1f, 2f, 3f, 4f,
                5f, 6f, 7f, 8f,
                9f, 10f, 11f, 12f,
                13f, 14f, 15f, 16f
        };
        float[] b = {
                2f, 0f, 1f, 0f,
                0f, 2f, 0f, 1f,
                1f, 0f, 2f, 0f,
                0f, 1f, 0f, 2f
        };
        float[] out = new float[16];
        MklVectorFallback.multiply4x4(a, b, out);

        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                float exp = 0f;
                for (int p = 0; p < 4; p++) exp += a[i * 4 + p] * b[p * 4 + j];
                checkNear(exp, out[i * 4 + j], 1e-4f, "mat4[" + i + "," + j + "]");
            }
        }
        checkNear(50.0f, MklVectorFallback.sdot(
                new float[]{1f, 2f, 3f, 4f, 5f},
                new float[]{2f, 3f, 4f, 5f, 2f}, 5), 1e-4f, "sdot");
    }

    private static void javaBvhAcousticFallbackHitsClosestBoxAccurately() {
        float[] bounds = {
                5f, -1f, -1f, 7f, 1f, 1f,
                2f, -1f, -1f, 4f, 1f, 1f
        };
        int[] hitIdx = {-1};
        float t = JavaBvhAcousticFallback.intersectClosestBox(
                bounds, 2, 0f, 0f, 0f, 1f, 0f, 0f, 0.01f, 100f, hitIdx);
        check(hitIdx[0] == 1, "Closest box must be index 1");
        checkNear(2.0f, t, 1e-4f, "Closest hit distance must be 2.0");
    }
}
