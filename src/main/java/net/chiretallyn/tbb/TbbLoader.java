package net.chiretallyn.tbb;

import net.chiretallyn.jing_zero.NativeLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for Intel oneTBB & tbbmalloc Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
public final class TbbLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("tbb")
            .primary("windows-x64", "libtbb_java_bridge.dll", "tbb12.dll", "tbb.dll", "tbbmalloc.dll")
            .primary("windows-arm64", "libtbb_java_bridge.dll", "tbb12.dll", "tbb.dll", "tbbmalloc.dll")
            .primary("linux-x64", "libtbb_java_bridge.so", "libtbb.so.12", "libtbb.so")
            .primary("linux-arm64", "libtbb_java_bridge.so", "libtbb.so.12", "libtbb.so")
            .primary("macos-x64", "libtbb_java_bridge.dylib", "libtbb.12.dylib", "libtbb.dylib")
            .primary("macos-arm64", "libtbb_java_bridge.dylib", "libtbb.12.dylib", "libtbb.dylib")
            .systemFallbacks("libtbb_java_bridge", "tbb12", "tbb", "tbb_java_bridge", "tbbmalloc");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private TbbLoader() {}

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

    public static SymbolLookup getTbbLookup() {
        return getLookup();
    }

    public static SymbolLookup getTbbmallocLookup() {
        return getLookup();
    }

    public static NativeLoader.Platform getPlatform() {
        return NativeLoader.getCurrentPlatform();
    }
}
