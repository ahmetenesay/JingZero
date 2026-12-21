package net.chiretallyn.vkl;

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.jing_zero.NativeLoader;
import net.chiretallyn.jing_zero.platform.annotations.NativeCapability;
import net.chiretallyn.tbb.TbbLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for Intel Open Volume Kernel Library (oneVKL) Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
@NativeCapability(
        id = "vkl",
        platforms = {"windows-x64", "linux-x64", "linux-arm64", "macos-x64", "macos-arm64"},
        required = false,
        defaultTier = 0,
        fallbackHint = "GPU-3D-Volume"
)
public final class VklLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("vkl")
            .primary("windows-x64", "openvkl.dll",
                    "msvcp140.dll", "vcruntime140.dll", "rkcommon.dll",
                    "openvkl_module_cpu_device.dll", "openvkl_module_cpu_device_4.dll",
                    "openvkl_module_cpu_device_8.dll", "openvkl_module_cpu_device_16.dll")
            .primary("linux-x64", "libopenvkl.so",
                    "librkcommon.so", "libopenvkl.so.2", "libopenvkl_module_cpu_device.so",
                    "libopenvkl_module_cpu_device_4.so", "libopenvkl_module_cpu_device_8.so", "libopenvkl_module_cpu_device_16.so")
            .primary("linux-arm64", "libopenvkl.so",
                    "libopenvkl.so.2", "libopenvkl_module_cpu_device.so", "libopenvkl_module_cpu_device_4.so")
            .primary("macos-x64", "libopenvkl.dylib",
                    "librkcommon.dylib", "libopenvkl.2.dylib", "libopenvkl_module_cpu_device.dylib",
                    "libopenvkl_module_cpu_device_4.dylib", "libopenvkl_module_cpu_device_8.dylib", "libopenvkl_module_cpu_device_16.dylib")
            .primary("macos-arm64", "libopenvkl.dylib",
                    "libopenvkl.2.dylib", "libopenvkl_module_cpu_device.dylib", "libopenvkl_module_cpu_device_4.dylib")
            .systemFallbacks("openvkl", "libopenvkl");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private VklLoader() {}

    public static synchronized void load() {
        if (loaded) return;
        // Dependencies: oneTBB and Embree 4 must be initialized
        TbbLoader.ensureLoaded();
        EmbreeLoader.ensureLoaded();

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
