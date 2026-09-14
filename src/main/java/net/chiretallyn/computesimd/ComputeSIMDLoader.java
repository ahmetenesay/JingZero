package net.chiretallyn.computesimd;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * High-performance, cross-platform native library loader for ComputeSIMD Java bindings.
 * <p>
 * Extracts native libraries to Minecraft's natives directory (or .minecraft/natives/jing_zero),
 * performs SHA-256 cryptographic integrity verification on every startup,
 * skips extraction if already valid, never deletes on exit, and automatically restores from JAR if deleted.
 */
public final class ComputeSIMDLoader {

    private static final Logger LOGGER = Logger.getLogger(ComputeSIMDLoader.class.getName());

    public enum Platform {
        WINDOWS_X64("windows-x64", "libcomputesimd.dll", new String[] {
            "tbb12.dll",
            "tbbbind_2_5.dll",
            "tbbmalloc.dll",
            "tbbmalloc_proxy.dll",
            "openvino.dll",
            "openvino_c.dll",
            "openvino_auto_batch_plugin.dll",
            "openvino_auto_plugin.dll",
            "openvino_hetero_plugin.dll",
            "openvino_intel_cpu_plugin.dll",
            "openvino_intel_gpu_plugin.dll",
            "openvino_intel_npu_plugin.dll",
            "openvino_ir_frontend.dll",
            "openvino_onnx_frontend.dll",
            "openvino_paddle_frontend.dll",
            "openvino_pytorch_frontend.dll",
            "openvino_tensorflow_frontend.dll",
            "openvino_tensorflow_lite_frontend.dll"
        }),
        WINDOWS_ARM64("windows-arm64", "libcomputesimd.dll", new String[0]),
        LINUX_X64("linux-x64", "libcomputesimd.so", new String[] {
            "libhwloc.so.15",
            "libtbb.so.12",
            "libtbb.so",
            "libtbbbind_2_5.so.3",
            "libtbbmalloc.so.2",
            "libtbbmalloc_proxy.so.2",
            "libopenvino.so.2540",
            "libopenvino.so",
            "libopenvino_c.so.2540",
            "libopenvino_c.so",
            "libopenvino_auto_batch_plugin.so",
            "libopenvino_auto_plugin.so",
            "libopenvino_hetero_plugin.so",
            "libopenvino_intel_cpu_plugin.so",
            "libopenvino_intel_gpu_plugin.so",
            "libopenvino_intel_npu_plugin.so",
            "libopenvino_ir_frontend.so.2540",
            "libopenvino_jax_frontend.so.2540",
            "libopenvino_onnx_frontend.so.2540",
            "libopenvino_paddle_frontend.so.2540",
            "libopenvino_pytorch_frontend.so.2540",
            "libopenvino_tensorflow_frontend.so.2540",
            "libopenvino_tensorflow_lite_frontend.so.2540"
        }),
        LINUX_ARM64("linux-arm64", "libcomputesimd.so", new String[] {
            "libhwloc.so.15",
            "libtbb.so.12",
            "libtbb.so",
            "libtbbbind_2_5.so.3",
            "libtbbmalloc.so.2",
            "libtbbmalloc_proxy.so.2",
            "libopenvino.so.2540",
            "libopenvino.so",
            "libopenvino_c.so.2540",
            "libopenvino_c.so",
            "libopenvino_arm_cpu_plugin.so",
            "libopenvino_auto_batch_plugin.so",
            "libopenvino_auto_plugin.so",
            "libopenvino_hetero_plugin.so",
            "libopenvino_ir_frontend.so.2540",
            "libopenvino_jax_frontend.so.2540",
            "libopenvino_onnx_frontend.so.2540",
            "libopenvino_paddle_frontend.so.2540",
            "libopenvino_pytorch_frontend.so.2540",
            "libopenvino_tensorflow_frontend.so.2540",
            "libopenvino_tensorflow_lite_frontend.so.2540"
        }),
        MACOS_X64("macos-x64", "libcomputesimd.dylib", new String[] {
            "libhwloc.dylib",
            "libtbb.12.dylib",
            "libtbb.dylib",
            "libtbbbind_2_5.3.dylib",
            "libtbbmalloc.2.dylib",
            "libtbbmalloc_proxy.2.dylib",
            "libopenvino.2540.dylib",
            "libopenvino.dylib",
            "libopenvino_c.2540.dylib",
            "libopenvino_c.dylib",
            "libopenvino_auto_batch_plugin.so",
            "libopenvino_auto_plugin.so",
            "libopenvino_hetero_plugin.so",
            "libopenvino_intel_cpu_plugin.so",
            "libopenvino_ir_frontend.2540.dylib",
            "libopenvino_jax_frontend.2540.dylib",
            "libopenvino_onnx_frontend.2540.dylib",
            "libopenvino_paddle_frontend.2540.dylib",
            "libopenvino_pytorch_frontend.2540.dylib",
            "libopenvino_tensorflow_frontend.2540.dylib",
            "libopenvino_tensorflow_lite_frontend.2540.dylib"
        }),
        MACOS_ARM64("macos-arm64", "libcomputesimd.dylib", new String[] {
            "libhwloc.dylib",
            "libtbb.12.dylib",
            "libtbb.dylib",
            "libtbbbind_2_5.3.dylib",
            "libtbbmalloc.2.dylib",
            "libtbbmalloc_proxy.2.dylib",
            "libopenvino.2540.dylib",
            "libopenvino.dylib",
            "libopenvino_c.2540.dylib",
            "libopenvino_c.dylib",
            "libopenvino_arm_cpu_plugin.so",
            "libopenvino_auto_batch_plugin.so",
            "libopenvino_auto_plugin.so",
            "libopenvino_hetero_plugin.so",
            "libopenvino_ir_frontend.2540.dylib",
            "libopenvino_jax_frontend.2540.dylib",
            "libopenvino_onnx_frontend.2540.dylib",
            "libopenvino_paddle_frontend.2540.dylib",
            "libopenvino_pytorch_frontend.2540.dylib",
            "libopenvino_tensorflow_frontend.2540.dylib",
            "libopenvino_tensorflow_lite_frontend.2540.dylib"
        });

        private final String id;
        private final String libName;
        private final String[] dependencyLibs;

        Platform(String id, String libName, String[] dependencyLibs) {
            this.id = id;
            this.libName = libName;
            this.dependencyLibs = dependencyLibs != null ? dependencyLibs : new String[0];
        }

        public String getId() {
            return id;
        }

        public String getLibName() {
            return libName;
        }

        public String[] getDependencyLibs() {
            return dependencyLibs;
        }

        public String getResourcePath(String fileName) {
            return "/natives/computesimd/" + id + "/" + fileName;
        }

        public String getFallbackResourcePath(String fileName) {
            return "/natives/" + id + "/" + fileName;
        }
    }

    private static volatile boolean loaded = false;
    private static Platform currentPlatform = null;
    private static Path loadedPath = null;

    private ComputeSIMDLoader() {
        // Utility class
    }

    /**
     * Ensures that the ComputeSIMD native library and its dependencies are loaded.
     * Thread-safe and idempotent.
     */
    public static synchronized void load() {
        if (loaded) {
            return;
        }

        currentPlatform = detectPlatform();
        LOGGER.info("[ComputeSIMDLoader] Initializing ComputeSIMD native loader for platform: " + currentPlatform.getId());

        Throwable lastError = null;

        // 1. Explicit override via System property (-Dcomputesimd.library.path=... or -Djingzero.computesimd.path=...)
        String customPath = System.getProperty("computesimd.library.path", System.getProperty("jingzero.computesimd.path"));
        if (customPath != null && !customPath.isBlank()) {
            Path path = Path.of(customPath);
            if (Files.isDirectory(path)) {
                tryLoadFromDirectory(path);
                if (loaded) return;
            } else if (Files.isRegularFile(path)) {
                preloadDependenciesInDirectory(path.getParent());
                try {
                    loadFromPath(path);
                    return;
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING, "[ComputeSIMDLoader] Failed loading from computesimd.library.path: " + customPath, t);
                    lastError = t;
                }
            }
        }

        // 2. Development mode: check local project file paths
        Path devDir = Path.of("src", "main", "resources", "natives", "computesimd", currentPlatform.getId());
        if (Files.isDirectory(devDir)) {
            tryLoadFromDirectory(devDir);
            if (loaded) return;
        }

        Path[] fallbackDevDirs = new Path[] {
            Path.of("src", "main", "resources", "natives", currentPlatform.getId()),
            Path.of("natives", "computesimd", currentPlatform.getId()),
            Path.of("natives", "jing_zero", currentPlatform.getId()),
            Path.of("natives", currentPlatform.getId()),
            Path.of("modules", "ComputeSIMD", "build"),
            Path.of("modules", "ComputeSIMD", "build", "Release"),
            Path.of("modules", "ComputeSIMD", "build", "Debug")
        };
        for (Path dir : fallbackDevDirs) {
            if (Files.isDirectory(dir)) {
                tryLoadFromDirectory(dir);
                if (loaded) return;
            }
        }

        // 3. Classpath extraction to Minecraft's natives directory with SHA-256 integrity validation
        try {
            extractAndLoadFromClasspath();
            if (loaded) return;
        } catch (Throwable t) {
            LOGGER.log(Level.SEVERE, "[ComputeSIMDLoader] Failed resolving/extracting native libraries from JAR", t);
            lastError = t;
        }

        // 4. Fallback: System.loadLibrary (standard OS library path)
        String[] fallbackLibNames = new String[] { "libcomputesimd", "computesimd" };
        for (String libName : fallbackLibNames) {
            try {
                LOGGER.info("[ComputeSIMDLoader] Attempting System.loadLibrary(\"" + libName + "\")...");
                System.loadLibrary(libName);
                loaded = true;
                LOGGER.info("[ComputeSIMDLoader] Successfully loaded " + libName + " via System.loadLibrary");
                return;
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[ComputeSIMDLoader] System.loadLibrary fallback failed for: " + libName, t);
                if (lastError == null) lastError = t;
            }
        }

        throw new UnsatisfiedLinkError("[ComputeSIMDLoader] Could not load ComputeSIMD native library for platform " 
                + currentPlatform.getId() + ". Last error: " + (lastError != null ? lastError.getMessage() : "unknown"));
    }

    private static void tryLoadFromDirectory(Path dir) {
        preloadDependenciesInDirectory(dir);

        Path primary = dir.resolve(currentPlatform.getLibName());
        if (Files.isRegularFile(primary)) {
            try {
                loadFromPath(primary);
            } catch (Throwable t) {
                LOGGER.log(Level.WARNING, "[ComputeSIMDLoader] Failed loading primary ComputeSIMD binary from: " + primary, t);
            }
        }
    }

    private static void preloadDependenciesInDirectory(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return;

        for (String dep : currentPlatform.getDependencyLibs()) {
            Path p = dir.resolve(dep);
            if (Files.isRegularFile(p)) {
                try {
                    System.load(p.toAbsolutePath().toString());
                    LOGGER.fine("[ComputeSIMDLoader] Preloaded dependency: " + dep);
                } catch (Throwable ignored) {
                    // Plugins or optional modules might load dynamically on demand
                }
            }
        }
    }

    private static void extractAndLoadFromClasspath() {
        // Extract all dependency binaries first into the destination natives folder
        for (String dep : currentPlatform.getDependencyLibs()) {
            extractLibraryResource(dep, false);
        }

        // Extract primary ComputeSIMD library
        Path primary = extractLibraryResource(currentPlatform.getLibName(), true);
        if (primary != null) {
            // Preload extracted dependencies from the target directory before primary
            preloadDependenciesInDirectory(primary.getParent());
            loadFromPath(primary);
        }
    }

    private static Path extractLibraryResource(String fileName, boolean required) {
        String resPath = currentPlatform.getResourcePath(fileName);
        try {
            byte[] bytes = readResourceBytes(resPath);
            if (bytes == null || bytes.length == 0) {
                bytes = readResourceBytes(currentPlatform.getFallbackResourcePath(fileName));
            }
            if (bytes == null || bytes.length == 0) {
                if (required) {
                    LOGGER.warning("[ComputeSIMDLoader] Required resource not found: " + resPath);
                }
                return null;
            }
            return getOrExtractNativeBinary(bytes, currentPlatform, fileName);
        } catch (Throwable t) {
            if (required) {
                LOGGER.log(Level.SEVERE, "[ComputeSIMDLoader] Failed extracting " + fileName, t);
            } else {
                LOGGER.log(Level.FINE, "[ComputeSIMDLoader] Optional dependency " + fileName + " not extracted: " + t.getMessage());
            }
            return null;
        }
    }

    private static void loadFromPath(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        LOGGER.info("[ComputeSIMDLoader] Loading native library: " + abs + " (" + (abs.toFile().length() / 1024) + " KB)");
        System.load(abs.toString());
        loadedPath = abs;
        loaded = true;

        // Panama SymbolLookup verification
        boolean hasCpuInfo = SymbolLookup.loaderLookup().find("ComputeSIMD_get_cpu_info").isPresent();
        boolean hasInit = SymbolLookup.loaderLookup().find("ComputeSIMD_init").isPresent();
        LOGGER.info("[ComputeSIMDLoader] ComputeSIMD library loaded and verified. Panama native functions accessible: " 
                + "ComputeSIMD_get_cpu_info=" + hasCpuInfo + ", ComputeSIMD_init=" + hasInit);
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = ComputeSIMDLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = ComputeSIMDLoader.class.getResourceAsStream("/" + path);
        }
        if (in == null) {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl != null) {
                in = cl.getResourceAsStream(path.startsWith("/") ? path.substring(1) : path);
            }
        }
        if (in == null) return null;
        try (InputStream stream = in) {
            return stream.readAllBytes();
        }
    }

    /**
     * Resolves target natives directories in order of priority:
     * 1. Minecraft's active launcher natives directory (org.lwjgl.librarypath)
     * 2. .minecraft/versions/<version>/natives/
     * 3. .minecraft/natives/jing_zero/<platform>/
     * 4. <gameDir>/natives/jing_zero/<platform>/
     * 5. User home / Temp directory fallback
     */
    private static Path getOrExtractNativeBinary(byte[] resourceBytes, Platform platform, String targetFileName) throws IOException {
        String expectedHash = computeSha256(resourceBytes);
        long expectedSize = resourceBytes.length;

        List<Path> candidateDirs = resolveNativesCandidateDirectories(platform);

        for (Path dir : candidateDirs) {
            try {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                }

                Path targetFile = dir.resolve(targetFileName);

                // Check if file already exists on disk
                if (Files.isRegularFile(targetFile)) {
                    long currentSize = Files.size(targetFile);
                    if (currentSize == expectedSize) {
                        String currentHash = computeSha256(targetFile);
                        if (currentHash.equalsIgnoreCase(expectedHash)) {
                            // INTEGRITY VERIFIED! SKIP EXTRACTION
                            LOGGER.info("[ComputeSIMDLoader] Verified native library integrity: " + targetFile.toAbsolutePath() 
                                    + " [SHA-256: " + expectedHash.substring(0, 12) + "...]. Extraction skipped (reusing existing file).");
                            return targetFile;
                        } else {
                            LOGGER.warning("[ComputeSIMDLoader] Checksum mismatch for existing binary: " + targetFile 
                                    + " (expected " + expectedHash + ", found " + currentHash + "). Restoring intact binary from JAR...");
                        }
                    } else {
                        LOGGER.warning("[ComputeSIMDLoader] Size mismatch for existing binary: " + targetFile 
                                + " (expected " + expectedSize + "B, found " + currentSize + "B). Restoring intact binary from JAR...");
                    }
                } else {
                    LOGGER.info("[ComputeSIMDLoader] Native library not found at: " + targetFile.toAbsolutePath() 
                            + ". Extracting from mod JAR...");
                }

                // Extract fresh binary from JAR (atomic write, never delete on exit)
                Path tempFile = dir.resolve(targetFileName + ".tmp." + System.nanoTime());
                try {
                    Files.write(tempFile, resourceBytes);
                    Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException moveEx) {
                    // Direct write fallback if atomic move fails
                    Files.write(targetFile, resourceBytes);
                } finally {
                    Files.deleteIfExists(tempFile);
                }

                // Verify the extracted file
                String extractedHash = computeSha256(targetFile);
                if (extractedHash.equalsIgnoreCase(expectedHash)) {
                    LOGGER.info("[ComputeSIMDLoader] Native library successfully extracted and verified: " 
                            + targetFile.toAbsolutePath() + " [SHA-256: " + extractedHash.substring(0, 12) + "...]");
                    return targetFile;
                } else {
                    LOGGER.severe("[ComputeSIMDLoader] Extraction integrity check failed! Expected hash " + expectedHash + ", got " + extractedHash);
                }

            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "[ComputeSIMDLoader] Could not extract " + targetFileName + " to directory: " + dir + " (" + ex.getMessage() + "). Trying next location...", ex);
            }
        }

        return null;
    }

    private static List<Path> resolveNativesCandidateDirectories(Platform platform) {
        List<Path> dirs = new ArrayList<>();

        // 1. LWJGL Library Path (Minecraft launcher natives directory: .minecraft/versions/<version>/natives)
        String lwjgl = System.getProperty("org.lwjgl.librarypath");
        if (lwjgl != null && !lwjgl.isBlank()) {
            Path p = Path.of(lwjgl);
            dirs.add(p);
            dirs.add(p.resolve("jing_zero"));
        }

        // 2. Locate .minecraft root
        Path mcRoot = findMinecraftRoot();
        if (mcRoot != null && Files.isDirectory(mcRoot)) {
            // Check versions/*/natives
            Path versionsDir = mcRoot.resolve("versions");
            if (Files.isDirectory(versionsDir)) {
                try (var stream = Files.list(versionsDir)) {
                    for (Path ver : stream.toList()) {
                        if (Files.isDirectory(ver)) {
                            Path verNatives = ver.resolve("natives");
                            if (Files.isDirectory(verNatives)) {
                                dirs.add(verNatives);
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }

            // Standard permanent mod natives folder: .minecraft/natives/jing_zero/<platform>/
            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve(platform.getId()));
            dirs.add(mcRoot.resolve("natives"));
        }

        // 3. Current execution directory (gameDir / run / instance directory)
        Path gameDir = Path.of(System.getProperty("user.dir"));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve(platform.getId()));
        dirs.add(gameDir.resolve("natives"));

        // 4. User home fallback: ~/.minecraft/natives/jing_zero/<platform>/
        Path userHome = Path.of(System.getProperty("user.home"));
        dirs.add(userHome.resolve(".minecraft").resolve("natives").resolve("jing_zero").resolve(platform.getId()));

        // 5. System temp directory (permanent, not deleted on exit)
        dirs.add(Path.of(System.getProperty("java.io.tmpdir"), "minecraft_natives_jingzero", platform.getId()));

        return dirs;
    }

    private static Path findMinecraftRoot() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                String appData = System.getenv("APPDATA");
                if (appData != null) {
                    Path p = Path.of(appData, ".minecraft");
                    if (Files.isDirectory(p)) return p;
                }
                Path userMc = Path.of(System.getProperty("user.home"), ".minecraft");
                if (Files.isDirectory(userMc)) return userMc;
            } else if (os.contains("mac")) {
                Path p = Path.of(System.getProperty("user.home"), "Library", "Application Support", "minecraft");
                if (Files.isDirectory(p)) return p;
            } else {
                Path p = Path.of(System.getProperty("user.home"), ".minecraft");
                if (Files.isDirectory(p)) return p;
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static String computeSha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 algorithm missing", e);
        }
    }

    public static String computeSha256(Path file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    digest.update(buf, 0, n);
                }
            }
            byte[] hash = digest.digest();
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Detects the operating system and architecture.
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

    public static Path getLoadedPath() {
        return loadedPath;
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }
}
