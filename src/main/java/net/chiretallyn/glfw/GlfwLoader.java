package net.chiretallyn.glfw;

import net.chiretallyn.jing_zero.NativeLoader;

import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * Cross-platform native library loader for GLFW 3.x Panama FFM bindings.
 * Delegates extraction, SHA-256 verification, and {@link SymbolLookup} resolution to {@link NativeLoader}.
 */
public final class GlfwLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("glfw")
            .primary("windows-x64", "glfw3.dll")
            .primary("windows-arm64", "glfw3.dll")
            .primary("linux-x64", "libglfw.so")
            .primary("linux-arm64", "libglfw.so")
            .primary("macos-x64", "libglfw.3.dylib")
            .primary("macos-arm64", "libglfw.3.dylib")
            .systemFallbacks("glfw3", "glfw", "libglfw", "libglfw.3");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private GlfwLoader() {
    }

    public static synchronized void load() {
        if (loaded) {
            return;
        }
        loadResult = NativeLoader.load(SPEC);
        if (!loadResult.isSuccess()) {
            throw new UnsatisfiedLinkError(loadResult.getDetail());
        }
        loaded = true;
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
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
