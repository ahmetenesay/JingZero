package net.chiretallyn.skia;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
 * High-performance, cross-platform native library loader for Skia Java bindings.
 * <p>
 * Extracts native libraries to Minecraft's natives directory (or .minecraft/natives/jing_zero),
 * performs SHA-256 cryptographic integrity verification on every startup,
 * skips extraction if already valid, never deletes on exit, and automatically restores from JAR if deleted.
 */
public final class SkiaLoader {

    private static final Logger LOGGER = Logger.getLogger(SkiaLoader.class.getName());

    public enum Platform {
        WINDOWS_X64("windows-x64", "skia_java_bridge.dll"),
        WINDOWS_ARM64("windows-arm64", "skia_java_bridge.dll"),
        LINUX_X64("linux-x64", "libskia_java_bridge.so"),
        LINUX_ARM64("linux-arm64", "libskia_java_bridge.so"),
        MACOS_X64("macos-x64", "libskia_java_bridge.dylib"),
        MACOS_ARM64("macos-arm64", "libskia_java_bridge.dylib");

        private final String id;
        private final String libName;

        Platform(String id, String libName) {
            this.id = id;
            this.libName = libName;
        }

        public String getId() {
            return id;
        }

        public String getLibName() {
            return libName;
        }

        public String getResourcePath() {
            return "/natives/skia/" + id + "/" + libName;
        }

        public String getFallbackResourcePath() {
            return "/natives/" + id + "/" + libName;
        }
    }

    private static volatile boolean loaded = false;
    private static Platform currentPlatform = null;
    private static Path loadedPath = null;

    private SkiaLoader() {
        // Utility class
    }

    /**
     * Ensures that the Skia native library is loaded.
     * Thread-safe and idempotent.
     */
    public static synchronized void load() {
        if (loaded) {
            return;
        }

        currentPlatform = detectPlatform();
        LOGGER.info("[SkiaLoader] Initializing Skia native loader for platform: " + currentPlatform.getId());

        Throwable lastError = null;

        // 1. Explicit override via System property (-Dskia.library.path=...)
        String customPath = System.getProperty("skia.library.path");
        if (customPath != null && !customPath.isBlank()) {
            Path path = Path.of(customPath);
            if (Files.exists(path) && Files.isRegularFile(path)) {
                try {
                    loadFromPath(path);
                    return;
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING, "[SkiaLoader] Failed loading from skia.library.path: " + customPath, t);
                    lastError = t;
                }
            }
        }

        // 2. Development mode: check local project file paths
        Path[] devPaths = new Path[] {
            Path.of("src", "main", "resources", "natives", "skia", currentPlatform.getId(), currentPlatform.getLibName()),
            Path.of("src", "main", "resources", "natives", currentPlatform.getId(), currentPlatform.getLibName()),
            Path.of("natives", "skia", currentPlatform.getId(), currentPlatform.getLibName()),
            Path.of("natives", "jing_zero", currentPlatform.getId(), currentPlatform.getLibName()),
            Path.of("natives", currentPlatform.getId(), currentPlatform.getLibName()),
            Path.of(currentPlatform.getLibName())
        };

        for (Path candidate : devPaths) {
            if (Files.isRegularFile(candidate)) {
                try {
                    loadFromPath(candidate);
                    return;
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[SkiaLoader] Dev candidate not loadable: " + candidate, t);
                    lastError = t;
                }
            }
        }

        // 3. Classpath extraction to Minecraft's natives directory with SHA-256 integrity validation
        String resourcePath = currentPlatform.getResourcePath();
        try {
            byte[] resourceBytes = readResourceBytes(resourcePath);
            if (resourceBytes == null || resourceBytes.length == 0) {
                resourceBytes = readResourceBytes(currentPlatform.getFallbackResourcePath());
            }
            if (resourceBytes != null && resourceBytes.length > 0) {
                Path targetBinary = getOrExtractNativeBinary(resourceBytes, currentPlatform);
                if (targetBinary != null) {
                    loadFromPath(targetBinary);
                    return;
                }
            } else {
                LOGGER.warning("[SkiaLoader] Native library resource not found on classpath: " + resourcePath);
            }
        } catch (Throwable t) {
            LOGGER.log(Level.SEVERE, "[SkiaLoader] Failed resolving/extracting native library from JAR: " + resourcePath, t);
            lastError = t;
        }

        // 4. Fallback: System.loadLibrary (standard OS library path)
        try {
            LOGGER.info("[SkiaLoader] Attempting System.loadLibrary(\"skia_java_bridge\")...");
            System.loadLibrary("skia_java_bridge");
            loaded = true;
            LOGGER.info("[SkiaLoader] Successfully loaded skia_java_bridge via System.loadLibrary");
            return;
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[SkiaLoader] System.loadLibrary fallback failed", t);
            if (lastError == null) lastError = t;
        }

        throw new UnsatisfiedLinkError("[SkiaLoader] Could not load Skia native library for platform " 
                + currentPlatform.getId() + ". Last error: " + (lastError != null ? lastError.getMessage() : "unknown"));
    }

    private static void loadFromPath(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        LOGGER.info("[SkiaLoader] Loading native library: " + abs + " (" + (abs.toFile().length() / 1024) + " KB)");
        System.load(abs.toString());
        loadedPath = abs;
        loaded = true;

        // Panama SymbolLookup verification
        boolean hasRaster = SymbolLookup.loaderLookup().find("SkSurfaces_Raster").isPresent();
        boolean hasCanvas = SymbolLookup.loaderLookup().find("SkCanvas_drawRect").isPresent();
        LOGGER.info("[SkiaLoader] Skia library loaded and verified. Panama native functions accessible: " 
                + "SkSurfaces_Raster=" + hasRaster + ", SkCanvas_drawRect=" + hasCanvas);
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = SkiaLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = SkiaLoader.class.getResourceAsStream("/" + path);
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
    private static Path getOrExtractNativeBinary(byte[] resourceBytes, Platform platform) throws IOException {
        String expectedHash = computeSha256(resourceBytes);
        long expectedSize = resourceBytes.length;

        List<Path> candidateDirs = resolveNativesCandidateDirectories(platform);

        for (Path dir : candidateDirs) {
            try {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                }

                Path targetFile = dir.resolve(platform.getLibName());

                // Check if file already exists on disk
                if (Files.isRegularFile(targetFile)) {
                    long currentSize = Files.size(targetFile);
                    if (currentSize == expectedSize) {
                        String currentHash = computeSha256(targetFile);
                        if (currentHash.equalsIgnoreCase(expectedHash)) {
                            // INTEGRITY VERIFIED! SKIP EXTRACTION
                            LOGGER.info("[SkiaLoader] Verified native library integrity: " + targetFile.toAbsolutePath() 
                                    + " [SHA-256: " + expectedHash.substring(0, 12) + "...]. Extraction skipped (reusing existing file).");
                            return targetFile;
                        } else {
                            LOGGER.warning("[SkiaLoader] Checksum mismatch for existing binary: " + targetFile 
                                    + " (expected " + expectedHash + ", found " + currentHash + "). Restoring intact binary from JAR...");
                        }
                    } else {
                        LOGGER.warning("[SkiaLoader] Size mismatch for existing binary: " + targetFile 
                                + " (expected " + expectedSize + "B, found " + currentSize + "B). Restoring intact binary from JAR...");
                    }
                } else {
                    LOGGER.info("[SkiaLoader] Native library not found at: " + targetFile.toAbsolutePath() 
                            + ". Extracting from mod JAR...");
                }

                // Extract fresh binary from JAR (atomic write, never delete on exit)
                Path tempFile = dir.resolve(platform.getLibName() + ".tmp." + System.nanoTime());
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
                    LOGGER.info("[SkiaLoader] Native library successfully extracted and verified: " 
                            + targetFile.toAbsolutePath() + " [SHA-256: " + extractedHash.substring(0, 12) + "...]");
                    return targetFile;
                } else {
                    LOGGER.severe("[SkiaLoader] Extraction integrity check failed! Expected hash " + expectedHash + ", got " + extractedHash);
                }

            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "[SkiaLoader] Could not extract to directory: " + dir + " (" + ex.getMessage() + "). Trying next location...", ex);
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
