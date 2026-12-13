package net.chiretallyn.sdl;

import net.chiretallyn.jing_zero.NativeLoader;

import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for SDL3 Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
public final class SdlLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("sdl")
            .primary("windows-x64", "SDL3.dll")
            .primary("windows-arm64", "SDL3.dll")
            .primary("linux-x64", "libSDL3.so", "libSDL3.so.0")
            .primary("linux-arm64", "libSDL3.so", "libSDL3.so.0")
            .primary("macos-x64", "libSDL3.dylib", "libSDL3.0.dylib")
            .primary("macos-arm64", "libSDL3.dylib", "libSDL3.0.dylib")
            .systemFallbacks("SDL3", "libSDL3");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private SdlLoader() {
    }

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
