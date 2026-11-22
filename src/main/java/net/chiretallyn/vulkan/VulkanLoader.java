package net.chiretallyn.vulkan;

import net.chiretallyn.jing_zero.NativeLoader;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Native library loader for Vulkan 1.4 Java bindings.
 * Delegates extraction, SHA-256 verification, and platform checks to {@link NativeLoader}.
 */
public final class VulkanLoader {

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("vulkan")
            .primary("windows-x64", "vulkan-1.dll", "shaderc_shared.dll", "volk.dll", "vma.dll")
            .primary("windows-arm64", "vulkan-1.dll", "shaderc_shared.dll", "volk.dll", "vma.dll")
            .primary("linux-x64", "libvulkan.so", "libshaderc.so.1", "libvolk.so", "libvma.so")
            .primary("linux-arm64", "libvulkan.so", "libshaderc.so.1", "libvolk.so", "libvma.so")
            .primary("macos-x64", "libvulkan.dylib", "libMoltenVK.dylib", "libshaderc_shared.1.dylib", "libvolk.dylib", "libvma.dylib")
            .primary("macos-arm64", "libvulkan.dylib", "libMoltenVK.dylib", "libshaderc_shared.1.dylib", "libvolk.dylib", "libvma.dylib")
            .systemFallbacks("vulkan-1", "vulkan", "MoltenVK", "volk", "vma");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private VulkanLoader() {}

    public static synchronized void load() {
        if (loaded) return;
        loadResult = NativeLoader.load(SPEC);
        if (!loadResult.isSuccess()) {
            throw new UnsatisfiedLinkError(loadResult.getDetail());
        }
        configureMacOsMoltenVkIcd();
        loaded = true;
    }

    private static void configureMacOsMoltenVkIcd() {
        if (NativeLoader.getCurrentPlatform().getOs() != NativeLoader.OS.MACOS) return;
        if (System.getenv("VK_ICD_FILENAMES") != null || System.getenv("VK_DRIVER_FILES") != null) return;
        try {
            Path libDir = (loadResult != null && loadResult.getLoadedPath() != null)
                    ? loadResult.getLoadedPath().getParent()
                    : NativeLoader.getMinecraftNativesDir();
            if (libDir == null) return;
            Path moltenVk = libDir.resolve("libMoltenVK.dylib");
            if (!Files.isRegularFile(moltenVk)) {
                moltenVk = NativeLoader.getMinecraftNativesDir().resolve("libMoltenVK.dylib");
                libDir = moltenVk.getParent();
            }
            if (!Files.isRegularFile(moltenVk)) return;

            Path icdJson = libDir.resolve("MoltenVK_icd.json");
            String json = "{\n"
                    + "  \"file_format_version\": \"1.0.0\",\n"
                    + "  \"ICD\": {\n"
                    + "    \"library_path\": \"./libMoltenVK.dylib\",\n"
                    + "    \"api_version\": \"1.2.0\",\n"
                    + "    \"is_portability_driver\": true\n"
                    + "  }\n"
                    + "}\n";
            if (!Files.isRegularFile(icdJson)) {
                Files.writeString(icdJson, json, StandardCharsets.UTF_8);
            }
            var setenvOpt = Linker.nativeLinker().defaultLookup().find("setenv");
            if (setenvOpt.isPresent()) {
                MethodHandle mh = Linker.nativeLinker().downcallHandle(
                        setenvOpt.get(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
                try (Arena arena = Arena.ofConfined()) {
                    MemorySegment icdPath = arena.allocateFrom(icdJson.toAbsolutePath().toString());
                    int unused1 = (int) mh.invokeExact(arena.allocateFrom("VK_ICD_FILENAMES"), icdPath, 0);
                    int unused2 = (int) mh.invokeExact(arena.allocateFrom("VK_DRIVER_FILES"), icdPath, 0);
                }
            }
        } catch (Throwable ignored) {}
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
