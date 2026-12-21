package net.chiretallyn.xess;

import net.chiretallyn.jing_zero.NativeLoader;
import net.chiretallyn.jing_zero.platform.annotations.NativeCapability;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance native library loader for Intel XeSS Java bindings.
 * Shipped binaries exist strictly for {@code windows-x64}; other OS/Arch targets degrade cleanly
 * to Vulkan SPIR-V upscaling via {@code FallbackLadder}.
 */
@NativeCapability(
        id = "xess",
        platforms = {"windows-x64"},
        required = false,
        defaultTier = 1,
        fallbackHint = "SPIR-V-Upscale"
)
public final class XessLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("xess")
            .primary("windows-x64", "libxess.dll", "libxell.dll", "libxess_fg.dll", "libxess_dx11.dll")
            .systemFallbacks("libxess", "xess");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private XessLoader() {}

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
