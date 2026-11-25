package net.chiretallyn.xess;

import net.chiretallyn.jing_zero.NativeLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for Intel XeSS Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
public final class XessLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("xess")
            .primary("windows-x64", "libxess.dll", "libxell.dll", "libxess_fg.dll")
            .primary("windows-arm64", "libxess.dll", "libxell.dll", "libxess_fg.dll")
            .primary("linux-x64", "libxess.so", "libxell.so", "libxess_fg.so")
            .primary("linux-arm64", "libxess.so", "libxell.so", "libxess_fg.so")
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
