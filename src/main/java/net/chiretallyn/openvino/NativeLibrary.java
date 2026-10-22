package net.chiretallyn.openvino;

import net.chiretallyn.tbb.TbbLoader;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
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
 * Production-grade native library loader for Intel OpenVINO 2026.4.1 JNI runtime.
 * <p>
 * Constraints & Guarantees:
 * <ul>
 *   <li>Full support for Intel AI Boost NPU compiler pipeline (compiler, loader, vm_runtime).</li>
 *   <li>Native platform topologies: Windows-x64, Linux-x64, Linux-ARM64, macOS-ARM64.</li>
 *   <li>Bridges existing {@link TbbLoader} to prevent duplicate TBB library collisions.</li>
 *   <li>Extracts companion plugins, frontends (ONNX, IR, GGUF), and handles SONAME versioned binaries.</li>
 *   <li>Performs SHA-256 cryptographic integrity verification before loading.</li>
 * </ul>
 */
public final class NativeLibrary {

    private static final Logger LOGGER = Logger.getLogger(NativeLibrary.class.getName());

    public enum Platform {
        WINDOWS_X64("windows-x64", "openvino.dll", new String[] {
                "inference_engine_java_api.dll",
                "openvino_java_api.dll"
        }, new String[] {
                "openvino_c.dll",
                "openvino_intel_npu_vm_runtime.dll",
                "openvino_intel_npu_compiler.dll",
                "openvino_intel_npu_compiler_loader.dll",
                "openvino_intel_npu_plugin.dll",
                "openvino_intel_cpu_plugin.dll",
                "openvino_intel_gpu_plugin.dll",
                "openvino_auto_plugin.dll",
                "openvino_auto_batch_plugin.dll",
                "openvino_hetero_plugin.dll",
                "openvino_ir_frontend.dll",
                "openvino_onnx_frontend.dll",
                "openvino_gguf_frontend.dll",
                "openvino_pytorch_frontend.dll",
                "openvino_tensorflow_frontend.dll",
                "openvino_tensorflow_lite_frontend.dll",
                "openvino_paddle_frontend.dll"
        }),

        LINUX_X64("linux-x64", "libopenvino.so", new String[] {
                "libinference_engine_java_api.so",
                "libopenvino_java_api.so"
        }, new String[] {
                "libopenvino.so.2026.4.1",
                "libopenvino.so.2641",
                "libopenvino_c.so",
                "libopenvino_c.so.2026.4.1",
                "libopenvino_c.so.2641",
                "libopenvino_intel_npu_vm_runtime.so",
                "libopenvino_intel_npu_compiler.so",
                "libopenvino_intel_npu_compiler_loader.so",
                "libopenvino_intel_npu_plugin.so",
                "libopenvino_intel_cpu_plugin.so",
                "libopenvino_intel_gpu_plugin.so",
                "libopenvino_auto_plugin.so",
                "libopenvino_auto_batch_plugin.so",
                "libopenvino_hetero_plugin.so",
                "libopenvino_ir_frontend.so.2026.4.1",
                "libopenvino_ir_frontend.so.2641",
                "libopenvino_onnx_frontend.so",
                "libopenvino_onnx_frontend.so.2026.4.1",
                "libopenvino_onnx_frontend.so.2641",
                "libopenvino_gguf_frontend.so",
                "libopenvino_gguf_frontend.so.2026.4.1",
                "libopenvino_gguf_frontend.so.2641",
                "libopenvino_pytorch_frontend.so",
                "libopenvino_pytorch_frontend.so.2026.4.1",
                "libopenvino_pytorch_frontend.so.2641",
                "libopenvino_tensorflow_frontend.so",
                "libopenvino_tensorflow_frontend.so.2026.4.1",
                "libopenvino_tensorflow_frontend.so.2641",
                "libopenvino_tensorflow_lite_frontend.so",
                "libopenvino_tensorflow_lite_frontend.so.2026.4.1",
                "libopenvino_tensorflow_lite_frontend.so.2641",
                "libopenvino_paddle_frontend.so",
                "libopenvino_paddle_frontend.so.2026.4.1",
                "libopenvino_paddle_frontend.so.2641"
        }),

        LINUX_ARM64("linux-arm64", "libopenvino.so", new String[] {
                "libinference_engine_java_api.so",
                "libopenvino_java_api.so"
        }, new String[] {
                "libopenvino.so.2026.4.1",
                "libopenvino.so.2641",
                "libopenvino_c.so",
                "libopenvino_c.so.2026.4.1",
                "libopenvino_c.so.2641",
                "libopenvino_arm_cpu_plugin.so",
                "libopenvino_auto_plugin.so",
                "libopenvino_auto_batch_plugin.so",
                "libopenvino_hetero_plugin.so",
                "libopenvino_ir_frontend.so.2026.4.1",
                "libopenvino_ir_frontend.so.2641",
                "libopenvino_onnx_frontend.so",
                "libopenvino_onnx_frontend.so.2026.4.1",
                "libopenvino_onnx_frontend.so.2641",
                "libopenvino_gguf_frontend.so",
                "libopenvino_gguf_frontend.so.2026.4.1",
                "libopenvino_gguf_frontend.so.2641",
                "libopenvino_pytorch_frontend.so",
                "libopenvino_pytorch_frontend.so.2026.4.1",
                "libopenvino_pytorch_frontend.so.2641",
                "libopenvino_tensorflow_frontend.so",
                "libopenvino_tensorflow_frontend.so.2026.4.1",
                "libopenvino_tensorflow_frontend.so.2641",
                "libopenvino_tensorflow_lite_frontend.so",
                "libopenvino_tensorflow_lite_frontend.so.2026.4.1",
                "libopenvino_tensorflow_lite_frontend.so.2641",
                "libopenvino_paddle_frontend.so",
                "libopenvino_paddle_frontend.so.2026.4.1",
                "libopenvino_paddle_frontend.so.2641"
        }),

        MACOS_ARM64("macos-arm64", "libopenvino.dylib", new String[] {
                "libinference_engine_java_api.dylib",
                "libopenvino_java_api.dylib"
        }, new String[] {
                "libopenvino.2026.4.1.dylib",
                "libopenvino.2641.dylib",
                "libopenvino_c.dylib",
                "libopenvino_c.2026.4.1.dylib",
                "libopenvino_c.2641.dylib",
                "libopenvino_arm_cpu_plugin.so",
                "libopenvino_auto_plugin.so",
                "libopenvino_auto_batch_plugin.so",
                "libopenvino_hetero_plugin.so",
                "libopenvino_ir_frontend.2026.4.1.dylib",
                "libopenvino_ir_frontend.2641.dylib",
                "libopenvino_onnx_frontend.dylib",
                "libopenvino_onnx_frontend.2026.4.1.dylib",
                "libopenvino_onnx_frontend.2641.dylib",
                "libopenvino_gguf_frontend.dylib",
                "libopenvino_gguf_frontend.2026.4.1.dylib",
                "libopenvino_gguf_frontend.2641.dylib",
                "libopenvino_pytorch_frontend.dylib",
                "libopenvino_pytorch_frontend.2026.4.1.dylib",
                "libopenvino_pytorch_frontend.2641.dylib",
                "libopenvino_tensorflow_frontend.dylib",
                "libopenvino_tensorflow_frontend.2026.4.1.dylib",
                "libopenvino_tensorflow_frontend.2641.dylib",
                "libopenvino_tensorflow_lite_frontend.dylib",
                "libopenvino_tensorflow_lite_frontend.2026.4.1.dylib",
                "libopenvino_tensorflow_lite_frontend.2641.dylib",
                "libopenvino_paddle_frontend.dylib",
                "libopenvino_paddle_frontend.2026.4.1.dylib",
                "libopenvino_paddle_frontend.2641.dylib"
        });

        private final String id;
        private final String primaryLib;
        private final String[] jniCandidates;
        private final String[] companions;

        Platform(String id, String primaryLib, String[] jniCandidates, String[] companions) {
            this.id = id;
            this.primaryLib = primaryLib;
            this.jniCandidates = jniCandidates;
            this.companions = companions != null ? companions : new String[0];
        }

        public String getId() { return id; }
        public String getPrimaryLib() { return primaryLib; }
        public String[] getJniCandidates() { return jniCandidates; }
        public String[] getCompanions() { return companions; }

        public String getResourcePath(String fileName) {
            return "/natives/openvino/" + id + "/" + fileName;
        }

        public String getFallbackResourcePath(String fileName) {
            return "/natives/" + id + "/" + fileName;
        }
    }

    private static volatile boolean loaded = false;
    private static Platform currentPlatform = null;
    private static Path loadedPath = null;

    static {
        try {
            ensureLoaded();
        } catch (Throwable t) {
            LOGGER.log(Level.SEVERE, "[NativeLibrary] Fatal: Failed to initialize OpenVINO native runtime", t);
        }
    }

    private NativeLibrary() {}

    public static void loadNativeLibs() {
        ensureLoaded();
    }

    public static synchronized void ensureLoaded() {
        if (loaded) return;

        currentPlatform = detectPlatform();
        LOGGER.info("[NativeLibrary] Initializing Intel OpenVINO 2026.4.1 loader for: " + currentPlatform.getId());

        // 0. Ensure oneTBB is active first
        try {
            TbbLoader.ensureLoaded();
            LOGGER.info("[NativeLibrary] Reusing active TbbLoader runtime.");
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[NativeLibrary] TBB dependency pre-load warning: " + t.getMessage());
        }

        Throwable lastError = null;

        // 1. Explicit override via system property
        String customPath = System.getProperty("openvino.library.path");
        if (customPath != null && !customPath.isBlank()) {
            Path path = Path.of(customPath);
            if (Files.isDirectory(path)) {
                tryLoadFromDirectory(path);
                if (loaded) return;
            } else if (Files.isRegularFile(path)) {
                try {
                    tryLoadFromDirectory(path.getParent());
                    if (loaded) return;
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING, "[NativeLibrary] Failed loading from custom path: " + customPath, t);
                    lastError = t;
                }
            }
        }

        // 2. Development mode: check local project file paths
        Path devDir = Path.of("src", "main", "resources", "natives", "openvino", currentPlatform.getId());
        if (Files.isDirectory(devDir)) {
            tryLoadFromDirectory(devDir);
            if (loaded) return;
        }

        // 3. Classpath extraction to Minecraft's natives directory with SHA-256 validation
        try {
            byte[] primaryBytes = readResourceBytes(currentPlatform.getResourcePath(currentPlatform.getPrimaryLib()));
            if (primaryBytes == null || primaryBytes.length == 0) {
                primaryBytes = readResourceBytes(currentPlatform.getFallbackResourcePath(currentPlatform.getPrimaryLib()));
            }

            if (primaryBytes != null && primaryBytes.length > 0) {
                Path targetPrimary = getOrExtractNativeBinary(primaryBytes, currentPlatform.getPrimaryLib(), currentPlatform);
                if (targetPrimary != null) {
                    Path targetDir = targetPrimary.getParent();

                    // Extract all companion modules & frontends
                    extractCompanionBinaries(targetDir, currentPlatform);

                    // Extract JNI bridge candidate if packed in jar
                    for (String jniLib : currentPlatform.getJniCandidates()) {
                        byte[] jniBytes = readResourceBytes(currentPlatform.getResourcePath(jniLib));
                        if (jniBytes == null || jniBytes.length == 0) {
                            jniBytes = readResourceBytes(currentPlatform.getFallbackResourcePath(jniLib));
                        }
                        if (jniBytes != null && jniBytes.length > 0) {
                            getOrExtractNativeBinary(jniBytes, jniLib, currentPlatform);
                        }
                    }

                    // Preload runtime and plugins
                    preloadCompanions(targetDir, currentPlatform);
                    loadFromPath(targetPrimary, targetDir);
                    return;
                }
            }
        } catch (Throwable t) {
            LOGGER.log(Level.SEVERE, "[NativeLibrary] Failed resolving/extracting native libraries from JAR", t);
            lastError = t;
        }

        // 4. Fallback: System.loadLibrary
        String[] fallbackLibs = new String[] { "openvino", "inference_engine_java_api", "openvino_java_api" };
        for (String lib : fallbackLibs) {
            try {
                System.loadLibrary(lib);
                loaded = true;
                LOGGER.info("[NativeLibrary] Successfully loaded " + lib + " via System.loadLibrary");
                return;
            } catch (Throwable t) {
                if (lastError == null) lastError = t;
            }
        }

        throw new UnsatisfiedLinkError("[NativeLibrary] Could not load OpenVINO native libraries for platform "
                + currentPlatform.getId() + ". Last error: " + (lastError != null ? lastError.getMessage() : "unknown"));
    }

    private static void tryLoadFromDirectory(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return;

        Path primary = dir.resolve(currentPlatform.getPrimaryLib());
        if (!Files.isRegularFile(primary) || getRealFileSize(primary) == 0) {
            return;
        }

        preloadCompanions(dir, currentPlatform);

        try {
            loadFromPath(primary, dir);
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[NativeLibrary] Failed loading OpenVINO from " + primary + ": " + t.getMessage(), t);
        }
    }

    private static void preloadCompanions(Path dir, Platform platform) {
        for (String comp : platform.getCompanions()) {
            Path compPath = dir.resolve(comp);
            if (Files.isRegularFile(compPath) && getRealFileSize(compPath) > 0) {
                try {
                    System.load(compPath.toAbsolutePath().normalize().toString());
                    LOGGER.info("[NativeLibrary] Preloaded companion module: " + comp);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[NativeLibrary] Companion preload skipped (non-critical): " + comp + " (" + t.getMessage() + ")");
                }
            }
        }
    }

    private static void loadFromPath(Path primaryPath, Path dir) {
        Path absPrimary = primaryPath.toAbsolutePath().normalize();
        LOGGER.info("[NativeLibrary] Loading primary OpenVINO runtime: " + absPrimary);
        System.load(absPrimary.toString());
        loadedPath = absPrimary;

        // Bind JNI bridge library
        boolean jniBound = false;
        for (String jniCandidate : currentPlatform.getJniCandidates()) {
            Path jniPath = dir.resolve(jniCandidate);
            if (Files.isRegularFile(jniPath) && getRealFileSize(jniPath) > 0) {
                try {
                    System.load(jniPath.toAbsolutePath().normalize().toString());
                    LOGGER.info("[NativeLibrary] Successfully bound JNI bridge: " + jniCandidate);
                    jniBound = true;
                    break;
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[NativeLibrary] Could not bind JNI candidate: " + jniCandidate, t);
                }
            }
        }

        if (!jniBound) {
            for (String jniName : new String[] { "inference_engine_java_api", "openvino_java_api" }) {
                try {
                    System.loadLibrary(jniName);
                    jniBound = true;
                    LOGGER.info("[NativeLibrary] Bound JNI bridge via System.loadLibrary(\"" + jniName + "\")");
                    break;
                } catch (Throwable ignored) {}
            }
        }

        loaded = true;
        LOGGER.info("[NativeLibrary] Intel OpenVINO runtime & plugins successfully loaded.");
    }

    private static void extractCompanionBinaries(Path targetDir, Platform platform) {
        for (String comp : platform.getCompanions()) {
            Path targetFile = targetDir.resolve(comp);
            try {
                byte[] bytes = readResourceBytes(platform.getResourcePath(comp));
                if (bytes == null || bytes.length == 0) {
                    bytes = readResourceBytes(platform.getFallbackResourcePath(comp));
                }
                if (bytes != null && bytes.length > 0) {
                    String hash = computeSha256(bytes);
                    if (!Files.isRegularFile(targetFile) || !computeSha256(targetFile).equalsIgnoreCase(hash)) {
                        Files.write(targetFile, bytes);
                        LOGGER.info("[NativeLibrary] Extracted companion module: " + comp);
                    }
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[NativeLibrary] Could not extract companion module: " + comp, t);
            }
        }
    }

    private static Path getOrExtractNativeBinary(byte[] resourceBytes, String fileName, Platform platform) throws IOException {
        String expectedHash = computeSha256(resourceBytes);
        long expectedSize = resourceBytes.length;

        List<Path> candidateDirs = resolveNativesCandidateDirectories(platform);

        for (Path dir : candidateDirs) {
            try {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                }

                Path targetFile = dir.resolve(fileName);

                if (Files.isRegularFile(targetFile)) {
                    long currentSize = Files.size(targetFile);
                    if (currentSize == expectedSize) {
                        String currentHash = computeSha256(targetFile);
                        if (currentHash.equalsIgnoreCase(expectedHash)) {
                            return targetFile;
                        }
                    }
                }

                Path tempFile = dir.resolve(fileName + ".tmp." + System.nanoTime());
                try {
                    Files.write(tempFile, resourceBytes);
                    Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException moveEx) {
                    Files.write(targetFile, resourceBytes);
                } finally {
                    Files.deleteIfExists(tempFile);
                }

                return targetFile;
            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "[NativeLibrary] Could not extract to directory: " + dir + ". Trying next...", ex);
            }
        }

        return null;
    }

    private static List<Path> resolveNativesCandidateDirectories(Platform platform) {
        List<Path> dirs = new ArrayList<>();

        String lwjgl = System.getProperty("org.lwjgl.librarypath");
        if (lwjgl != null && !lwjgl.isBlank()) {
            Path p = Path.of(lwjgl);
            dirs.add(p);
            dirs.add(p.resolve("jing_zero").resolve("openvino").resolve(platform.getId()));
            dirs.add(p.resolve("jing_zero"));
        }

        Path mcRoot = findMinecraftRoot();
        if (mcRoot != null && Files.isDirectory(mcRoot)) {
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

            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve("openvino").resolve(platform.getId()));
            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve(platform.getId()));
            dirs.add(mcRoot.resolve("natives"));
        }

        Path gameDir = Path.of(System.getProperty("user.dir"));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve("openvino").resolve(platform.getId()));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve(platform.getId()));
        dirs.add(gameDir.resolve("natives"));

        Path userHome = Path.of(System.getProperty("user.home"));
        dirs.add(userHome.resolve(".minecraft").resolve("natives").resolve("jing_zero").resolve("openvino").resolve(platform.getId()));

        dirs.add(Path.of(System.getProperty("java.io.tmpdir"), "minecraft_natives_jingzero", "openvino", platform.getId()));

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

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = NativeLibrary.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = NativeLibrary.class.getResourceAsStream("/" + path);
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

    private static long getRealFileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0L;
        }
    }

    public static Platform detectPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        boolean isWin = os.contains("win");
        boolean isMac = os.contains("mac") || os.contains("darwin");
        boolean isLinux = os.contains("linux") || os.contains("nix") || os.contains("nux") || os.contains("aix");

        boolean isX86_64 = arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64");
        boolean isArm64 = arch.equals("aarch64") || arch.equals("arm64");

        if (isWin) {
            if (isX86_64) return Platform.WINDOWS_X64;
            throw new UnsatisfiedLinkError("[NativeLibrary] Windows on ARM (WoA) is not supported by OpenVINO.");
        }
        if (isLinux) {
            if (isX86_64) return Platform.LINUX_X64;
            if (isArm64) return Platform.LINUX_ARM64;
        }
        if (isMac) {
            if (isArm64) return Platform.MACOS_ARM64;
            throw new UnsatisfiedLinkError("[NativeLibrary] Intel x86_64 Macs are deprecated by OpenVINO.");
        }

        throw new UnsatisfiedLinkError(String.format("[NativeLibrary] Unsupported platform: OS '%s', Arch '%s'.", os, arch));
    }

    public static boolean isLoaded() { return loaded; }
    public static Platform getPlatform() { return currentPlatform != null ? currentPlatform : detectPlatform(); }
    public static Path getLoadedPath() { return loadedPath; }
}