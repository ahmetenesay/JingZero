package net.chiretallyn.jing_zero.platform;

import net.chiretallyn.jing_zero.NativeLoader;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * <h1>PlatformConstants</h1>
 * Compile-time-like {@code static final} host OS, CPU Architecture, and Native Capability flags.
 * <p>
 * Java has no C/C++ preprocessor ({@code #ifdef}), so these {@code public static final boolean} constants
 * serve as the JIT-foldable equivalent: OpenJDK 25 C2 eliminates dead branches guarded by them completely
 * from generated machine code (zero runtime branch cost).
 * <p>
 * Supports deterministic simulation/testing via {@code -Djz.simulate.platform=<os>-<arch>} and
 * forced fallback verification via {@code -Djz.forceFallback=mkl,dlss,xess,...}.
 */
public final class PlatformConstants {

    public static final NativeLoader.Platform HOST_PLATFORM = resolveEffectivePlatform();
    public static final NativeLoader.OS HOST_OS = HOST_PLATFORM.getOs();
    public static final NativeLoader.Arch HOST_ARCH = HOST_PLATFORM.getArch();

    public static final boolean IS_WINDOWS = (HOST_OS == NativeLoader.OS.WINDOWS);
    public static final boolean IS_LINUX = (HOST_OS == NativeLoader.OS.LINUX);
    public static final boolean IS_MACOS = (HOST_OS == NativeLoader.OS.MACOS);

    public static final boolean IS_X64 = (HOST_ARCH == NativeLoader.Arch.X64);
    public static final boolean IS_ARM64 = (HOST_ARCH == NativeLoader.Arch.ARM64);

    public static final Set<String> FORCED_FALLBACKS = parseForcedFallbacks();

    // JIT-foldable per-module binary availability gates (aligned 1:1 with src/main/resources/natives/)
    public static final boolean ALLOW_MKL = IS_X64 && !isForcedFallback("mkl");
    public static final boolean ALLOW_DLSS = IS_WINDOWS && IS_X64 && !isForcedFallback("dlss");
    public static final boolean ALLOW_XESS = IS_WINDOWS && IS_X64 && !isForcedFallback("xess");
    public static final boolean ALLOW_EMBREE = !(IS_WINDOWS && IS_ARM64) && !isForcedFallback("embree");
    public static final boolean ALLOW_VKL = !(IS_WINDOWS && IS_ARM64) && !isForcedFallback("vkl");
    public static final boolean ALLOW_OIDN = !(IS_WINDOWS && IS_ARM64) && !isForcedFallback("oidn");
    public static final boolean ALLOW_TBB = !isForcedFallback("tbb");
    public static final boolean ALLOW_VULKAN = !isForcedFallback("vulkan");
    public static final boolean ALLOW_SKIA = !isForcedFallback("skia");
    public static final boolean ALLOW_MINIAUDIO = !isForcedFallback("miniaudio");
    public static final boolean ALLOW_SDL = !isForcedFallback("sdl");
    public static final boolean ALLOW_GLFW = !isForcedFallback("glfw");
    public static final boolean ALLOW_ZSTD = !isForcedFallback("zstd");
    public static final boolean ALLOW_BROTLI = !isForcedFallback("brotli");

    public static final boolean IS_FULL_WINDOWS_X64 = IS_WINDOWS && IS_X64;

    private PlatformConstants() {
    }

    private static NativeLoader.Platform resolveEffectivePlatform() {
        String sim = System.getProperty("jz.simulate.platform");
        if (sim != null && !sim.isBlank()) {
            String key = sim.trim().toLowerCase(Locale.ROOT);
            for (NativeLoader.Platform p : NativeLoader.Platform.values()) {
                if (p.getId().equalsIgnoreCase(key)) {
                    return p;
                }
            }
        }
        return NativeLoader.getCurrentPlatform();
    }

    private static Set<String> parseForcedFallbacks() {
        String raw = System.getProperty("jz.forceFallback", "");
        if (raw == null || raw.isBlank()) {
            return Collections.emptySet();
        }
        Set<String> set = new HashSet<>();
        for (String tok : raw.split(",")) {
            String t = tok.trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty()) {
                set.add(t);
            }
        }
        return Collections.unmodifiableSet(set);
    }

    public static boolean isForcedFallback(String capabilityId) {
        if (capabilityId == null || FORCED_FALLBACKS.isEmpty()) {
            return false;
        }
        String norm = capabilityId.trim().toLowerCase(Locale.ROOT);
        return FORCED_FALLBACKS.contains("all") || FORCED_FALLBACKS.contains(norm);
    }

    /**
     * Pure helper returning whether a given capability ships native binaries for {@code platform}.
     */
    public static boolean supportsNativeBinary(String capabilityId, NativeLoader.Platform platform) {
        if (capabilityId == null || platform == null) {
            return false;
        }
        return switch (capabilityId.trim().toLowerCase(Locale.ROOT)) {
            case "mkl" -> platform.getArch() == NativeLoader.Arch.X64;
            case "dlss", "xess" -> platform == NativeLoader.Platform.WINDOWS_X64;
            case "embree", "vkl", "oidn" -> platform != NativeLoader.Platform.WINDOWS_ARM64;
            case "tbb", "vulkan", "skia", "miniaudio", "sdl", "glfw", "zstd", "brotli",
                 "advisor", "vtune", "nvtx" -> true;
            default -> false;
        };
    }
}
