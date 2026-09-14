package net.chiretallyn.vulkan;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * High-performance, cross-platform native library loader for Vulkan Java bindings.
 * <p>
 * Automatically detects the operating system (Windows, Linux, macOS) and architecture (x86_64, ARM64),
 * resolves the appropriate native binary (vulkan-1.dll, libvulkan.so, libvulkan.dylib / libMoltenVK.dylib),
 * and links it into the JVM via {@link System#load(String)}.
 * <p>
 * Once loaded, Java Panama FFM bindings in {@link Vulkan} and {@link vulkan_h} automatically bind
 * to all Vulkan functions across all supported platforms.
 */
public final class VulkanLoader {

    private static final Logger LOGGER = Logger.getLogger(VulkanLoader.class.getName());

    public enum Platform {
        WINDOWS_X64("windows-x64", "vulkan-1.dll"),
        WINDOWS_ARM64("windows-arm64", "vulkan-1.dll"),
        LINUX_X64("linux-x64", "libvulkan.so"),
        LINUX_ARM64("linux-arm64", "libvulkan.so"),
        MACOS_X64("macos-x64", "libvulkan.dylib", "libMoltenVK.dylib"),
        MACOS_ARM64("macos-arm64", "libvulkan.dylib", "libMoltenVK.dylib");

        private final String id;
        private final String primaryLibName;
        private final String secondaryLibName;

        Platform(String id, String primaryLibName) {
            this(id, primaryLibName, null);
        }

        Platform(String id, String primaryLibName, String secondaryLibName) {
            this.id = id;
            this.primaryLibName = primaryLibName;
            this.secondaryLibName = secondaryLibName;
        }

        public String getId() {
            return id;
        }

        public String getPrimaryLibName() {
            return primaryLibName;
        }

        public String getSecondaryLibName() {
            return secondaryLibName;
        }

        public String getPrimaryResourcePath() {
            return "/natives/vulkan/" + id + "/" + primaryLibName;
        }

        public String getSecondaryResourcePath() {
            return secondaryLibName != null ? "/natives/vulkan/" + id + "/" + secondaryLibName : null;
        }
    }

    private static volatile boolean loaded = false;
    private static Platform currentPlatform = null;
    private static Path loadedPrimaryPath = null;

    private VulkanLoader() {
        // Utility class
    }

    /**
     * Ensures that the Vulkan native library is loaded and verified.
     * Thread-safe and idempotent.
     */
    public static synchronized void load() {
        if (loaded) {
            return;
        }

        currentPlatform = detectPlatform();
        LOGGER.info("[VulkanLoader] Detected platform: " + currentPlatform.getId());

        Throwable lastError = null;

        // 1. Explicit system property override (-Dvulkan.library.path=...)
        String customPath = System.getProperty("vulkan.library.path");
        if (customPath != null && !customPath.isBlank()) {
            Path path = Path.of(customPath);
            if (Files.isRegularFile(path)) {
                try {
                    loadFromPath(path);
                    return;
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING, "[VulkanLoader] Failed loading from vulkan.library.path: " + customPath, t);
                    lastError = t;
                }
            }
        }

        boolean isMac = currentPlatform == Platform.MACOS_X64 || currentPlatform == Platform.MACOS_ARM64;

        // 2. Bundled local/development binary priority: src/main/resources/natives/vulkan/<platform>/
        Path devPrimary = Path.of("src", "main", "resources", "natives", "vulkan", currentPlatform.getId(), currentPlatform.getPrimaryLibName());
        if (Files.isRegularFile(devPrimary)) {
            try {
                // On macOS, load MoltenVK first if present
                if (isMac && currentPlatform.getSecondaryLibName() != null) {
                    Path devSecondary = devPrimary.getParent().resolve(currentPlatform.getSecondaryLibName());
                    if (Files.isRegularFile(devSecondary)) {
                        tryLoadLibrary(devSecondary);
                    }
                }
                loadFromPath(devPrimary);
                return;
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[VulkanLoader] Bundled dev path load failed, trying extraction/system: " + devPrimary, t);
                lastError = t;
            }
        }

        // 3. Bundled classpath extraction (packaged JAR / production)
        try {
            // On macOS: extract and load MoltenVK first
            if (isMac && currentPlatform.getSecondaryResourcePath() != null) {
                try (InputStream inSec = resolveResource(currentPlatform.getSecondaryResourcePath())) {
                    if (inSec != null) {
                        Path extractedSec = extractNativeBinary(inSec, currentPlatform, currentPlatform.getSecondaryLibName());
                        tryLoadLibrary(extractedSec);
                    }
                }
            }

            // Extract primary Vulkan library
            try (InputStream inPri = resolveResource(currentPlatform.getPrimaryResourcePath())) {
                if (inPri != null) {
                    Path extractedPri = extractNativeBinary(inPri, currentPlatform, currentPlatform.getPrimaryLibName());
                    loadFromPath(extractedPri);
                    return;
                }
            }
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[VulkanLoader] Classpath extraction fallback, checking system: " + t.getMessage());
            lastError = t;
        }

        // 4. OS System library fallback (vulkan-1.dll / libvulkan.so)
        if (!isMac) {
            try {
                String libName = currentPlatform.getId().startsWith("windows") ? "vulkan-1" : "vulkan";
                LOGGER.info("[VulkanLoader] Attempting system library lookup for " + libName + "...");
                System.loadLibrary(libName);
                if (verifyPanamaSymbols()) {
                    loaded = true;
                    LOGGER.info("[VulkanLoader] Successfully linked system " + libName + " into JVM");
                    return;
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[VulkanLoader] System library lookup failed", t);
                lastError = t;
            }
        }


        // 5. Final fallback: on macOS try direct MoltenVK load if primary failed
        if (isMac) {
            try {
                System.loadLibrary("MoltenVK");
                if (verifyPanamaSymbols()) {
                    loaded = true;
                    LOGGER.info("[VulkanLoader] Successfully loaded MoltenVK fallback");
                    return;
                }
            } catch (Throwable t) {
                if (lastError == null) lastError = t;
            }
        }

        throw new UnsatisfiedLinkError("[VulkanLoader] Could not load Vulkan native library for platform: " 
                + currentPlatform.getId() + ". Last error: " + (lastError != null ? lastError.getMessage() : "unknown"));
    }

    private static void tryLoadLibrary(Path path) {
        try {
            Path abs = path.toAbsolutePath().normalize();
            LOGGER.fine("[VulkanLoader] Pre-loading dependent library: " + abs);
            System.load(abs.toString());
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[VulkanLoader] Pre-load notice for " + path.getFileName() + ": " + t.getMessage());
        }
    }

    private static void loadFromPath(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        LOGGER.info("[VulkanLoader] Loading Vulkan native binary: " + abs);
        System.load(abs.toString());
        loadedPrimaryPath = abs;
        loaded = true;

        boolean verified = verifyPanamaSymbols();
        LOGGER.info("[VulkanLoader] Vulkan library loaded successfully. vkCreateInstance available: " + verified);
    }

    private static boolean verifyPanamaSymbols() {
        return SymbolLookup.loaderLookup().find("vkCreateInstance").isPresent()
            || SymbolLookup.loaderLookup().find("vkGetInstanceProcAddr").isPresent();
    }

    private static InputStream resolveResource(String path) {
        InputStream in = VulkanLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = VulkanLoader.class.getResourceAsStream("/" + path);
        }
        if (in == null) {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl != null) {
                in = cl.getResourceAsStream(path.startsWith("/") ? path.substring(1) : path);
            }
        }
        return in;
    }

    private static Path extractNativeBinary(InputStream in, Platform platform, String fileName) throws IOException {
        String tmpDir = System.getProperty("java.io.tmpdir");
        String user = System.getProperty("user.name", "def");
        Path cacheDir = Path.of(tmpDir, "jingzero_natives_" + user, "vulkan", platform.getId());
        Files.createDirectories(cacheDir);

        Path target = cacheDir.resolve(fileName);

        if (Files.isRegularFile(target)) {
            long existingSize = Files.size(target);
            if (existingSize > 0) {
                LOGGER.fine("[VulkanLoader] Reusing cached native binary: " + target + " (" + existingSize + " bytes)");
                return target;
            }
        }

        Path tempFile = Files.createTempFile(cacheDir, "lib_", "_" + fileName);
        try {
            try (OutputStream out = Files.newOutputStream(tempFile)) {
                in.transferTo(out);
            }
            try {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return target;
            } catch (IOException moveEx) {
                LOGGER.warning("[VulkanLoader] Could not overwrite cached file, falling back to temp file: " + tempFile);
                tempFile.toFile().deleteOnExit();
                return tempFile;
            }
        } finally {
            if (Files.exists(tempFile) && !tempFile.equals(target)) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (Exception ignored) {}
            }
        }
    }

    /**
     * Detects operating system and CPU architecture.
     */
    public static Platform detectPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        boolean isWin = os.contains("win");
        boolean isMac = os.contains("mac") || os.contains("darwin");
        boolean isLinux = os.contains("linux") || os.contains("nix") || os.contains("nux") || os.contains("aix");

        boolean isArm = arch.equals("aarch64") || arch.equals("arm64");
        boolean isX86_64 = arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64");

        if (isWin) {
            if (isX86_64) return Platform.WINDOWS_X64;
            if (isArm) return Platform.WINDOWS_ARM64;
        } else if (isLinux) {
            if (isX86_64) return Platform.LINUX_X64;
            if (isArm) return Platform.LINUX_ARM64;
        } else if (isMac) {
            if (isArm) return Platform.MACOS_ARM64;
            if (isX86_64) return Platform.MACOS_X64;
        }

        throw new UnsupportedOperationException(
            String.format("Unsupported platform: os.name='%s', os.arch='%s'", os, arch)
        );
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static Platform getPlatform() {
        return currentPlatform != null ? currentPlatform : detectPlatform();
    }

    public static Path getLoadedPrimaryPath() {
        return loadedPrimaryPath;
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }
}
