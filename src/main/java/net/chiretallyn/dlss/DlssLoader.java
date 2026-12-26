package net.chiretallyn.dlss;

import net.chiretallyn.jing_zero.NativeLoader;
import net.chiretallyn.jing_zero.platform.annotations.NativeCapability;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance native library loader for NVIDIA Streamline / DLSS Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
@NativeCapability(
        id = "dlss",
        platforms = {"windows-x64"},
        required = false,
        defaultTier = 0,
        fallbackHint = "SPIR-V-Upscale"
)
public final class DlssLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("dlss")
            .primary("windows-x64", "sl.interposer.dll",
                    "sl.common.dll", "sl.dlss.dll", "sl.dlss_g.dll", "sl.dlss_d.dll",
                    "sl.reflex.dll", "sl.pcl.dll", "sl.nis.dll", "sl.deepdvc.dll",
                    "NvLowLatencyVk.dll",
                    "nvngx_dlss.dll", "nvngx_dlssd.dll", "nvngx_dlssg.dll", "nvngx_deepdvc.dll")
            .systemFallbacks("sl.interposer", "nvapi64");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private DlssLoader() {}

    public static synchronized void load() {
        if (loaded) return;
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
