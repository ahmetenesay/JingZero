package net.chiretallyn.ktx;
import net.chiretallyn.ktx.*;
import net.chiretallyn.ktx.callbacks.*;
import net.chiretallyn.ktx.types.*;
import net.chiretallyn.ktx.exceptions.*;
import net.chiretallyn.ktx.annotations.*;


import net.chiretallyn.jing_zero.NativeLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for Khronos KTX (libktx) Java bindings.
 * Delegates extraction, platform detection, and cryptographic validation directly to {@link NativeLoader}.
 */
public final class KtxLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("vulkan")
            .primary("windows-x64", "ktx.dll")
            .primary("windows-arm64", "ktx.dll")
            .primary("linux-x64", "libktx.so", "libktx.so.4", "libktx.so.4.4.2")
            .primary("linux-arm64", "libktx.so", "libktx.so.4", "libktx.so.4.4.2")
            .primary("macos-x64", "libktx.dylib", "libktx.4.dylib", "libktx.4.4.2.dylib")
            .primary("macos-arm64", "libktx.dylib", "libktx.4.dylib", "libktx.4.4.2.dylib")
            .systemFallbacks("ktx", "libktx");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private KtxLoader() {}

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
