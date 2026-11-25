package net.chiretallyn.zstd;
import net.chiretallyn.zstd.*;
import net.chiretallyn.zstd.exceptions.*;
import net.chiretallyn.zstd.types.*;
import net.chiretallyn.zstd.exceptions.*;
import net.chiretallyn.zstd.annotations.*;


import net.chiretallyn.jing_zero.NativeLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for Zstandard (zstd 1.5.7) Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
public final class ZstdLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("zstd")
            .primary("windows-x64", "libzstd.dll")
            .primary("windows-arm64", "libzstd.dll")
            .primary("linux-x64", "libzstd.so")
            .primary("linux-arm64", "libzstd.so")
            .primary("macos-x64", "libzstd.dylib")
            .primary("macos-arm64", "libzstd.dylib")
            .systemFallbacks("zstd", "libzstd");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private ZstdLoader() {}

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