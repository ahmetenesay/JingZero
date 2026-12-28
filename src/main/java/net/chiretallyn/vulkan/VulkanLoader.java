package net.chiretallyn.vulkan;

import net.chiretallyn.jing_zero.NativeLoader;
import net.chiretallyn.jing_zero.memory.TbbArena;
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
            .primary("windows-x64", "vulkan-1.dll", "shaderc_shared.dll", "vma.dll")
            .primary("windows-arm64", "vulkan-1.dll", "shaderc_shared.dll", "vma.dll")
            .primary("linux-x64", "libvulkan.so", "libshaderc.so.1", "libvma.so.1")
            .primary("linux-arm64", "libvulkan.so", "libshaderc.so.1", "libvma.so.1")
            .primary("macos-x64", "libvulkan.dylib", "libMoltenVK.dylib", "libshaderc_shared.1.dylib", "libvma.1.dylib")
            .primary("macos-arm64", "libvulkan.dylib", "libMoltenVK.dylib", "libshaderc_shared.1.dylib", "libvma.1.dylib")
            .systemFallbacks("vulkan-1", "vulkan", "MoltenVK");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private VulkanLoader() {}

    public static synchronized void load() {
        if (loaded) return;
        if (tryLoadSystemVulkanLoaderOnWindows()) {
            loaded = true;
            return;
        }
        loadResult = NativeLoader.load(SPEC);
        if (!loadResult.isSuccess()) {
            throw new UnsatisfiedLinkError(loadResult.getDetail());
        }
        configureMacOsMoltenVkIcd();
        loaded = true;
    }

    /**
     * Prefers the OS/driver-installed {@code C:\Windows\System32\vulkan-1.dll} (e.g. 1.4.357.0) over the
     * older bundled Dev Build loader ({@code 1.3.283.0}) so Vulkan 1.4 extensions and NVIDIA Streamline
     * interop run on a real production ICD loader, while still loading bundled {@code shaderc_shared.dll}
     * and {@code vma.dll}. Opt out with {@code -Djz.useBundledVulkanLoader=true}.
     */
    private static boolean tryLoadSystemVulkanLoaderOnWindows() {
        if (NativeLoader.getCurrentPlatform().getOs() != NativeLoader.OS.WINDOWS) return false;
        if (Boolean.getBoolean("jz.useBundledVulkanLoader")) return false;
        String customProp = System.getProperty("vulkan.library.path");
        if (customProp != null && !customProp.isBlank()) return false;
        String sysRoot = System.getenv("SystemRoot");
        if (sysRoot == null || sysRoot.isBlank()) sysRoot = "C:\\Windows";
        Path sysVulkan = Path.of(sysRoot, "System32", "vulkan-1.dll");
        if (!Files.isRegularFile(sysVulkan)) return false;
        try {
            // Ensure companion DLLs (shaderc_shared.dll, vma.dll) exist before committing to System32 loader
            Path devDir = Path.of("src", "main", "resources", "natives", "vulkan", NativeLoader.getCurrentPlatform().getId());
            Path nativeDir = Files.isDirectory(devDir) ? devDir : NativeLoader.getMinecraftNativesDir();
            var companions = SPEC.getCompanions(NativeLoader.getCurrentPlatform());
            for (String comp : companions) {
                if (!Files.isRegularFile(nativeDir.resolve(comp))
                        && !Files.isRegularFile(NativeLoader.getMinecraftNativesDir().resolve(comp))) {
                    return false;
                }
            }
            // Load official Windows Vulkan loader first so companion DLLs & glfw/Streamline resolve to it.
            System.load(sysVulkan.toAbsolutePath().toString());
            for (String comp : companions) {
                Path compPath = nativeDir.resolve(comp);
                if (!Files.isRegularFile(compPath)) {
                    compPath = NativeLoader.getMinecraftNativesDir().resolve(comp);
                }
                if (Files.isRegularFile(compPath)) {
                    try {
                        System.load(compPath.toAbsolutePath().toString());
                    } catch (Throwable ignored) {}
                }
            }
            loadResult = new NativeLoader.LoadResult(true, sysVulkan, java.lang.foreign.SymbolLookup.loaderLookup(),
                    "Loaded official Windows Vulkan loader: " + sysVulkan);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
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
                try (Arena arena = TbbArena.ofConfined()) {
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
