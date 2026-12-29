package net.chiretallyn.oidn;

import net.chiretallyn.jing_zero.NativeLoader;
import net.chiretallyn.jing_zero.platform.annotations.NativeCapability;
import net.chiretallyn.tbb.TbbLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for Intel Open Image Denoise (OIDN) Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
@NativeCapability(
        id = "oidn",
        platforms = {"windows-x64", "linux-x64", "linux-arm64", "macos-x64", "macos-arm64"},
        required = false,
        defaultTier = 1,
        fallbackHint = "GPU-A-SVGF"
)
public final class OidnLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("oidn")
            .primary("windows-x64", "OpenImageDenoise.dll",
                    "OpenImageDenoise_core.dll", "OpenImageDenoise_device_cpu.dll",
                    "OpenImageDenoise_device_cuda.dll", "OpenImageDenoise_device_hip.dll",
                    "OpenImageDenoise_device_sycl.dll", "sycl9.dll", "ur_loader.dll",
                    "ur_adapter_level_zero.dll", "ur_adapter_level_zero_v2.dll", "ur_win_proxy_loader.dll")
            .primary("linux-x64", "libOpenImageDenoise.so",
                    "libOpenImageDenoise.so.2", "libOpenImageDenoise.so.2.5.1",
                    "libOpenImageDenoise_core.so.2.5.1",
                    "libOpenImageDenoise_device_cpu.so.2.5.1", "libOpenImageDenoise_device_cuda.so.2.5.1",
                    "libOpenImageDenoise_device_hip.so.2.5.1", "libOpenImageDenoise_device_sycl.so.2.5.1",
                    "libsycl.so.9", "libur_loader.so", "libur_adapter_level_zero.so",
                    "libur_adapter_level_zero_v2.so", "libumf.so")
            .primary("linux-arm64", "libOpenImageDenoise.so",
                    "libOpenImageDenoise.so.2", "libOpenImageDenoise.so.2.5.1",
                    "libOpenImageDenoise_core.so.2.5.1", "libOpenImageDenoise_device_cpu.so.2.5.1")
            .primary("macos-x64", "libOpenImageDenoise.dylib",
                    "libOpenImageDenoise.2.dylib", "libOpenImageDenoise.2.5.1.dylib",
                    "libOpenImageDenoise_core.2.5.1.dylib",
                    "libOpenImageDenoise_device_cpu.2.5.1.dylib")
            .primary("macos-arm64", "libOpenImageDenoise.dylib",
                    "libOpenImageDenoise.2.dylib", "libOpenImageDenoise.2.5.1.dylib",
                    "libOpenImageDenoise_core.2.5.1.dylib",
                    "libOpenImageDenoise_device_cpu.2.5.1.dylib",
                    "libOpenImageDenoise_device_metal.2.5.1.dylib")
            .systemFallbacks("OpenImageDenoise", "libOpenImageDenoise");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private OidnLoader() {}

    public static synchronized void load() {
        if (loaded) return;
        TbbLoader.ensureLoaded();

        loadResult = NativeLoader.load(SPEC);
        if (!loadResult.isSuccess()) {
            throw new UnsatisfiedLinkError(loadResult.getDetail());
        }
        loaded = true;
    }

    public static void ensureLoaded() {
        if (!loaded) load();
    }

    public static void initialize() {
        ensureLoaded();
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static boolean isAvailable() {
        try {
            ensureLoaded();
            return loaded;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Path getLoadedPath() {
        return loadResult != null ? loadResult.getLoadedPath() : null;
    }

    public static SymbolLookup getLookup() {
        return loadResult != null ? loadResult.getLookup() : SymbolLookup.loaderLookup();
    }

    public static NativeLoader.Platform getPlatform() {
        return NativeLoader.getCurrentPlatform();
    }
}
