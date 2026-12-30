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
    private static volatile SymbolLookup dedicatedVulkanLookup = null;

    private VulkanLoader() {}

    public static synchronized void load() {
        if (loaded) return;
        if (tryLoadSystemVulkanLoader()) {
            configureMacOsMoltenVkIcd();
            loaded = true;
            return;
        }
        loadResult = NativeLoader.load(SPEC);
        if (!loadResult.isSuccess()) {
            throw new UnsatisfiedLinkError(loadResult.getDetail());
        }
        bindDedicatedLookup(loadResult.getLoadedPath());
        configureMacOsMoltenVkIcd();
        loaded = true;
    }

    private static void bindDedicatedLookup(Path primaryPath) {
        if (dedicatedVulkanLookup != null) return;
        try {
            if (primaryPath != null && Files.isRegularFile(primaryPath)) {
                dedicatedVulkanLookup = SymbolLookup.libraryLookup(primaryPath.toAbsolutePath(), Arena.global());
                return;
            }
            NativeLoader.OS os = NativeLoader.getCurrentPlatform().getOs();
            if (os == NativeLoader.OS.WINDOWS) {
                dedicatedVulkanLookup = SymbolLookup.libraryLookup("vulkan-1", Arena.global());
            } else if (os == NativeLoader.OS.MACOS) {
                dedicatedVulkanLookup = SymbolLookup.libraryLookup("libvulkan.1.dylib", Arena.global());
            } else {
                dedicatedVulkanLookup = SymbolLookup.libraryLookup("libvulkan.so.1", Arena.global());
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Prefers the OS/driver-installed system Vulkan loader across ALL platforms (Windows
     * {@code System32\vulkan-1.dll}, Linux {@code libvulkan.so.1}, macOS system {@code libvulkan.1.dylib})
     * so Vulkan 1.4 ICDs, OS implicit layers, and NVIDIA Streamline run on the host's native driver
     * loader while still loading bundled companions ({@code shaderc_shared}, {@code vma}, {@code MoltenVK}).
     * Falls back to bundled loader only when no system loader is present (or with {@code -Djz.useBundledVulkanLoader=true}).
     */
    private static boolean tryLoadSystemVulkanLoader() {
        if (Boolean.getBoolean("jz.useBundledVulkanLoader")) return false;
        String customProp = System.getProperty("vulkan.library.path");
        if (customProp != null && !customProp.isBlank()) return false;

        NativeLoader.Platform platform = NativeLoader.getCurrentPlatform();
        NativeLoader.OS os = platform.getOs();
        Path sysVulkan = resolveSystemVulkanPath(os);
        if (sysVulkan == null && os != NativeLoader.OS.LINUX) {
            return false;
        }
        try {
            // Ensure companion libs (shaderc_shared, vma, MoltenVK) exist before committing to system loader
            Path devDir = Path.of("src", "main", "resources", "natives", "vulkan", platform.getId());
            Path nativeDir = Files.isDirectory(devDir) ? devDir : NativeLoader.getMinecraftNativesDir();
            var companions = SPEC.getCompanions(platform);
            for (String comp : companions) {
                if (!Files.isRegularFile(nativeDir.resolve(comp))
                        && !Files.isRegularFile(NativeLoader.getMinecraftNativesDir().resolve(comp))) {
                    return false;
                }
            }

            if (sysVulkan != null) {
                System.load(sysVulkan.toAbsolutePath().toString());
            } else {
                // Linux fallback: resolve libvulkan.so.1 via dynamic linker search path
                System.loadLibrary("vulkan");
            }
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
            bindDedicatedLookup(sysVulkan);
            SymbolLookup primaryLookup = (dedicatedVulkanLookup != null)
                    ? dedicatedVulkanLookup.or(SymbolLookup.loaderLookup())
                    : SymbolLookup.loaderLookup();
            loadResult = new NativeLoader.LoadResult(true, sysVulkan, primaryLookup,
                    "Loaded OS system Vulkan loader: " + (sysVulkan != null ? sysVulkan : "libvulkan"));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Path resolveSystemVulkanPath(NativeLoader.OS os) {
        if (os == NativeLoader.OS.WINDOWS) {
            String sysRoot = System.getenv("SystemRoot");
            if (sysRoot == null || sysRoot.isBlank()) sysRoot = "C:\\Windows";
            Path p = Path.of(sysRoot, "System32", "vulkan-1.dll");
            return Files.isRegularFile(p) ? p : null;
        }
        if (os == NativeLoader.OS.LINUX) {
            String[] candidates = {
                    "/usr/lib/x86_64-linux-gnu/libvulkan.so.1",
                    "/usr/lib/aarch64-linux-gnu/libvulkan.so.1",
                    "/usr/lib64/libvulkan.so.1",
                    "/usr/lib/libvulkan.so.1",
                    "/lib/x86_64-linux-gnu/libvulkan.so.1",
                    "/lib/aarch64-linux-gnu/libvulkan.so.1"
            };
            for (String c : candidates) {
                Path p = Path.of(c);
                if (Files.isRegularFile(p)) return p;
            }
            return null;
        }
        if (os == NativeLoader.OS.MACOS) {
            String[] candidates = {
                    "/usr/local/lib/libvulkan.1.dylib",
                    "/opt/homebrew/lib/libvulkan.1.dylib",
                    "/usr/local/lib/libvulkan.dylib",
                    "/opt/homebrew/lib/libvulkan.dylib"
            };
            for (String c : candidates) {
                Path p = Path.of(c);
                if (Files.isRegularFile(p)) return p;
            }
            return null;
        }
        return null;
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
        ensureLoaded();
        if (dedicatedVulkanLookup != null) {
            return dedicatedVulkanLookup.or(SymbolLookup.loaderLookup());
        }
        return loadResult != null ? loadResult.getLookup() : SymbolLookup.loaderLookup();
    }

    /**
     * Returns a dynamic symbol lookup that ALWAYS queries the primary Vulkan loader library
     * ({@code vulkan-1.dll} / {@code libvulkan.so.1} / {@code libvulkan.1.dylib}) BEFORE falling back
     * to {@link SymbolLookup#loaderLookup()}, preventing companion libraries like {@code ktx.dll}
     * from shadowing {@code vk*} symbols with uninitialized function-pointer slots.
     */
    public static SymbolLookup getVulkanSymbolLookup() {
        return name -> {
            ensureLoaded();
            SymbolLookup ded = dedicatedVulkanLookup;
            if (ded != null) {
                var found = ded.find(name);
                if (found.isPresent()) {
                    return found;
                }
            }
            return SymbolLookup.loaderLookup().find(name);
        };
    }

    public static NativeLoader.Platform getPlatform() {
        return NativeLoader.getCurrentPlatform();
    }
}
