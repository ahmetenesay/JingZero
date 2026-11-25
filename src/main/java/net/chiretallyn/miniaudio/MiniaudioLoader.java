package net.chiretallyn.miniaudio;
import net.chiretallyn.miniaudio.*;
import net.chiretallyn.miniaudio.callbacks.*;
import net.chiretallyn.miniaudio.config.*;
import net.chiretallyn.miniaudio.device.*;
import net.chiretallyn.miniaudio.dsp.*;
import net.chiretallyn.miniaudio.types.*;
import net.chiretallyn.miniaudio.exceptions.*;
import net.chiretallyn.miniaudio.annotations.*;


import net.chiretallyn.jing_zero.NativeLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * High-performance, cross-platform native library loader for miniaudio 0.11.26 Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
public final class MiniaudioLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("miniaudio")
            .primary("windows-x64", "miniaudio.dll")
            .primary("windows-arm64", "miniaudio.dll")
            .primary("linux-x64", "libminiaudio.so")
            .primary("linux-arm64", "libminiaudio.so")
            .primary("macos-x64", "libminiaudio.dylib")
            .primary("macos-arm64", "libminiaudio.dylib")
            .systemFallbacks("miniaudio", "libminiaudio");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private MiniaudioLoader() {}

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