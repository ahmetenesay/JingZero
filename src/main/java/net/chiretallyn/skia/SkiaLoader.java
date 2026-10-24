package net.chiretallyn.skia;

import net.chiretallyn.jing_zero.NativeLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for Skia Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
public final class SkiaLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("skia")
            .primary("windows-x64", "skia_java_bridge.dll")
            .primary("windows-arm64", "skia_java_bridge.dll")
            .primary("linux-x64", "libskia_java_bridge.so")
            .primary("linux-arm64", "libskia_java_bridge.so")
            .primary("macos-x64", "libskia_java_bridge.dylib")
            .primary("macos-arm64", "libskia_java_bridge.dylib")
            .systemFallbacks("skia_java_bridge", "libskia_java_bridge");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private SkiaLoader() {}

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
