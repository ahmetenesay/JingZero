package net.chiretallyn.vulkan;

import net.chiretallyn.jing_zero.NativeLoader;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * Native library loader for Vulkan 1.4 Java bindings.
 * Delegates extraction, SHA-256 verification, and platform checks to {@link NativeLoader}.
 */
public final class VulkanLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("vulkan")
            .primary("windows-x64", "vulkan-1.dll")
            .primary("windows-arm64", "vulkan-1.dll")
            .primary("linux-x64", "libvulkan.so", "libvulkan.so.1")
            .primary("linux-arm64", "libvulkan.so", "libvulkan.so.1")
            .primary("macos-x64", "libvulkan.dylib", "libMoltenVK.dylib")
            .primary("macos-arm64", "libvulkan.dylib", "libMoltenVK.dylib")
            .systemFallbacks("vulkan-1", "vulkan", "MoltenVK");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private VulkanLoader() {}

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

    public static Path getLoadedPrimaryPath() {
        return getLoadedPath();
    }

    public static SymbolLookup getLookup() {
        return loadResult != null ? loadResult.getLookup() : SymbolLookup.loaderLookup();
    }

    public static NativeLoader.Platform getPlatform() {
        return NativeLoader.getCurrentPlatform();
    }
}
