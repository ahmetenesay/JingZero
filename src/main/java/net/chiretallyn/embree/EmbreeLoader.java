package net.chiretallyn.embree;

import net.chiretallyn.jing_zero.NativeLoader;
import net.chiretallyn.jing_zero.platform.annotations.NativeCapability;
import net.chiretallyn.tbb.TbbLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for Intel Embree 4 Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
@NativeCapability(
        id = "embree",
        platforms = {"windows-x64", "linux-x64", "linux-arm64", "macos-x64", "macos-arm64"},
        required = false,
        defaultTier = 0,
        fallbackHint = "Java-BVH-VectorAPI"
)
public final class EmbreeLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("embree")
            .primary("windows-x64", "embree4.dll", "tbb12.dll")
            .primary("linux-x64", "libembree4.so", "libembree4.so.4")
            .primary("linux-arm64", "libembree4.so", "libembree4.so.4")
            .primary("macos-x64", "libembree4.dylib", "libembree4.4.dylib")
            .primary("macos-arm64", "libembree4.dylib", "libembree4.4.dylib")
            .systemFallbacks("embree4", "libembree4");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private EmbreeLoader() {}

    public static synchronized void load() {
        if (loaded) return;
        // Ensure TBB dependency is loaded first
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
