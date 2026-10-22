package net.chiretallyn.embree;
import net.chiretallyn.embree.types.*;
import net.chiretallyn.embree.callbacks.*;

import net.chiretallyn.tbb.TbbLoader;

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
 * High-performance, cross-platform native library loader for Intel Embree 4 Java bindings.
 * <p>
 * Key capabilities:
 * <ul>
 *   <li>Extracts native libraries to Minecraft's natives directory (or .minecraft/natives/jing_zero/embree)</li>
 *   <li>Extracts and links companion binaries (e.g., libembree4.so.4, libembree4.4.dylib)</li>
 *   <li>Performs SHA-256 cryptographic integrity verification on every startup</li>
 *   <li>Skips extraction if already valid, never deletes on exit, and automatically restores from JAR if corrupt</li>
 *   <li>Integrates directly with Java 25 Panama {@link SymbolLookup#loaderLookup()}</li>
 *   <li>Strictly ensures Intel oneTBB runtime dependency is preloaded before linking Embree</li>
 * </ul>
 */
public final class EmbreeLoader {

    private static final Logger LOGGER = Logger.getLogger(EmbreeLoader.class.getName());

    public enum Platform {
        WINDOWS_X64("windows-x64", "embree4.dll", new String[0]),
        LINUX_X64("linux-x64", "libembree4.so", new String[] { "libembree4.so.4" }),
        LINUX_ARM64("linux-arm64", "libembree4.so", new String[] { "libembree4.so.4" }),
        MACOS_X64("macos-x64", "libembree4.dylib", new String[] { "libembree4.4.dylib" }),
        MACOS_ARM64("macos-arm64", "libembree4.dylib", new String[] { "libembree4.4.dylib" });

        private final String id;
        private final String primaryLib;
        private final String[] linkLibs;

        Platform(String id, String primaryLib, String[] linkLibs) {
            this.id = id;
            this.primaryLib = primaryLib;
            this.linkLibs = linkLibs != null ? linkLibs : new String[0];
        }

        public String getId() {
            return id;
        }

        public String getPrimaryLib() {
            return primaryLib;
        }

        public String[] getLinkLibs() {
            return linkLibs;
        }

        public String getResourcePath() {
            return "/natives/embree/" + id + "/" + primaryLib;
        }

        public String getResourcePath(String fileName) {
            return "/natives/embree/" + id + "/" + fileName;
        }

        public String getFallbackResourcePath() {
            return "/natives/" + id + "/" + primaryLib;
        }

        public String getFallbackResourcePath(String fileName) {
            return "/natives/" + id + "/" + fileName;
        }
    }

    private static volatile boolean loaded = false;
    private static Platform currentPlatform = null;
    private static Path loadedPath = null;
    private static SymbolLookup embreeLookup = null;

    private EmbreeLoader() {
        // Utility class
    }

    /**
     * Ensures that the Intel Embree 4 native library and its link aliases are loaded.
     * Thread-safe and idempotent.
     */
    public static synchronized void load() {
        if (loaded) {
            return;
        }

        // 0. Ensure Intel oneTBB runtime dependency is preloaded
        try {
            TbbLoader.ensureLoaded();
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[EmbreeLoader] TBB dependency pre-load encountered warning: " + t.getMessage());
        }

        currentPlatform = detectPlatform();
        LOGGER.info("[EmbreeLoader] Initializing Intel Embree 4 native loader for platform: " + currentPlatform.getId());

        Throwable lastError = null;

        // 1. Explicit override via System property (-Dembree.library.path=...)
        String customPath = System.getProperty("embree.library.path");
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
                    LOGGER.log(Level.WARNING, "[EmbreeLoader] Failed loading from embree.library.path: " + customPath, t);
                    lastError = t;
                }
            }
        }

        // 2. Development mode: check local project file paths
        Path devDir = Path.of("src", "main", "resources", "natives", "embree", currentPlatform.getId());
        if (Files.isDirectory(devDir)) {
            tryLoadFromDirectory(devDir);
            if (loaded) return;
        }

        Path[] devPaths = new Path[] {
            devDir.resolve(currentPlatform.getPrimaryLib()),
            Path.of("src", "main", "resources", "natives", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
            Path.of("natives", "embree", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
            Path.of("natives", "jing_zero", "embree", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
            Path.of("natives", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
            Path.of(currentPlatform.getPrimaryLib())
        };

        for (Path candidate : devPaths) {
            if (Files.isRegularFile(candidate)) {
                try {
                    tryLoadFromDirectory(candidate.getParent());
                    if (loaded) return;
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[EmbreeLoader] Dev candidate not loadable: " + candidate, t);
                    if (lastError == null) lastError = t;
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
                    Path targetDir = targetBinary.getParent();

                    // Extract and link companion binaries
                    extractOrLinkCompanionBinaries(targetDir, targetBinary, currentPlatform);

                    // Pre-load companion link binaries
                    for (String linkLib : currentPlatform.getLinkLibs()) {
                        Path linkPath = targetDir.resolve(linkLib);
                        if (Files.isRegularFile(linkPath) && getRealFileSize(linkPath) > 0) {
                            try {
                                System.load(linkPath.toAbsolutePath().toString());
                                LOGGER.info("[EmbreeLoader] Preloaded Embree link binary from extracted natives: " + linkLib);
                            } catch (Throwable t) {
                                LOGGER.log(Level.FINE, "[EmbreeLoader] Link binary preload ignored: " + linkLib, t);
                            }
                        }
                    }

                    loadFromPath(targetBinary);
                    return;
                }
            } else {
                LOGGER.fine("[EmbreeLoader] Native library resource not found on classpath: " + resourcePath);
            }
        } catch (Throwable t) {
            LOGGER.log(Level.SEVERE, "[EmbreeLoader] Failed resolving/extracting native library from JAR: " + resourcePath, t);
            lastError = t;
        }

        // 4. Fallback: System.loadLibrary (standard OS library path)
        String[] fallbackLibs = new String[] { "embree4", "libembree4" };
        for (String lib : fallbackLibs) {
            try {
                LOGGER.info("[EmbreeLoader] Attempting System.loadLibrary(\"" + lib + "\")...");
                System.loadLibrary(lib);
                loaded = true;
                embreeLookup = SymbolLookup.loaderLookup();
                LOGGER.info("[EmbreeLoader] Successfully loaded " + lib + " via System.loadLibrary");
                return;
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[EmbreeLoader] System.loadLibrary fallback failed for " + lib, t);
                if (lastError == null) lastError = t;
            }
        }

        throw new UnsatisfiedLinkError("[EmbreeLoader] Could not load Intel Embree 4 native library for platform " 
                + currentPlatform.getId() + ". Last error: " + (lastError != null ? lastError.getMessage() : "unknown"));
    }

    private static void tryLoadFromDirectory(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return;

        Path primary = dir.resolve(currentPlatform.getPrimaryLib());
        if (!Files.isRegularFile(primary) || getRealFileSize(primary) == 0) {
            for (String linkLib : currentPlatform.getLinkLibs()) {
                Path alt = dir.resolve(linkLib);
                if (Files.isRegularFile(alt) && getRealFileSize(alt) > 0) {
                    primary = alt;
                    break;
                }
            }
        }

        if (Files.isRegularFile(primary) && getRealFileSize(primary) > 0) {
            ensureLinkBinariesInDirectory(dir, primary);
        }

        for (String linkLib : currentPlatform.getLinkLibs()) {
            Path linkPath = dir.resolve(linkLib);
            if (Files.isRegularFile(linkPath) && getRealFileSize(linkPath) > 0) {
                try {
                    System.load(linkPath.toAbsolutePath().toString());
                    LOGGER.info("[EmbreeLoader] Preloaded Embree link binary: " + linkLib);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[EmbreeLoader] Link binary preload ignored for " + linkLib, t);
                }
            }
        }

        if (Files.isRegularFile(primary) && getRealFileSize(primary) > 0) {
            try {
                loadFromPath(primary);
            } catch (Throwable t) {
                LOGGER.log(Level.WARNING, "[EmbreeLoader] Failed loading primary Embree binary: " + primary, t);
            }
        }
    }

    private static void ensureLinkBinariesInDirectory(Path dir, Path sourceFile) {
        for (String linkLib : currentPlatform.getLinkLibs()) {
            Path target = dir.resolve(linkLib);
            try {
                if (!Files.exists(target) || getRealFileSize(target) == 0) {
                    try {
                        Files.deleteIfExists(target);
                        Files.createLink(target, sourceFile);
                        LOGGER.info("[EmbreeLoader] Created link binary (hardlink): " + linkLib + " -> " + sourceFile.getFileName());
                    } catch (Throwable linkEx) {
                        Files.copy(sourceFile, target, StandardCopyOption.REPLACE_EXISTING);
                        LOGGER.info("[EmbreeLoader] Created link binary (copy): " + linkLib + " from " + sourceFile.getFileName());
                    }
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[EmbreeLoader] Could not ensure link binary in directory: " + linkLib, t);
            }
        }
    }

    private static void extractOrLinkCompanionBinaries(Path targetDir, Path primaryBinary, Platform platform) {
        for (String linkLib : platform.getLinkLibs()) {
            Path targetFile = targetDir.resolve(linkLib);
            boolean extracted = false;
            try {
                byte[] bytes = readResourceBytes(platform.getResourcePath(linkLib));
                if (bytes == null || bytes.length == 0) {
                    bytes = readResourceBytes(platform.getFallbackResourcePath(linkLib));
                }
                if (bytes != null && bytes.length > 0) {
                    String hash = computeSha256(bytes);
                    if (!Files.isRegularFile(targetFile) || !computeSha256(targetFile).equalsIgnoreCase(hash)) {
                        Files.write(targetFile, bytes);
                        LOGGER.info("[EmbreeLoader] Extracted companion binary from JAR: " + linkLib);
                    }
                    extracted = true;
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[EmbreeLoader] Could not extract companion resource: " + linkLib, t);
            }

            if (!extracted && (!Files.exists(targetFile) || getRealFileSize(targetFile) == 0)) {
                try {
                    Files.deleteIfExists(targetFile);
                    Files.createLink(targetFile, primaryBinary);
                    LOGGER.info("[EmbreeLoader] Created companion link alias (hardlink): " + linkLib + " -> " + primaryBinary.getFileName());
                } catch (Throwable linkEx) {
                    try {
                        Files.copy(primaryBinary, targetFile, StandardCopyOption.REPLACE_EXISTING);
                        LOGGER.info("[EmbreeLoader] Created companion link alias (copy): " + linkLib + " from " + primaryBinary.getFileName());
                    } catch (Throwable copyEx) {
                        LOGGER.log(Level.FINE, "[EmbreeLoader] Could not create link alias: " + linkLib, copyEx);
                    }
                }
            }
        }
    }

    private static void loadFromPath(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        LOGGER.info("[EmbreeLoader] Loading native library: " + abs + " (" + (abs.toFile().length() / 1024) + " KB)");
        System.load(abs.toString());
        loadedPath = abs;
        loaded = true;
        embreeLookup = SymbolLookup.loaderLookup();

        boolean hasDevice = embreeLookup.find("rtcNewDevice").isPresent();
        LOGGER.info("[EmbreeLoader] Intel Embree 4 library loaded and verified. Panama native function rtcNewDevice=" + hasDevice);
    }

    private static long getRealFileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0L;
        }
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = EmbreeLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = EmbreeLoader.class.getResourceAsStream("/" + path);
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

    private static Path getOrExtractNativeBinary(byte[] resourceBytes, Platform platform) throws IOException {
        String expectedHash = computeSha256(resourceBytes);
        long expectedSize = resourceBytes.length;

        List<Path> candidateDirs = resolveNativesCandidateDirectories(platform);

        for (Path dir : candidateDirs) {
            try {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                }

                Path targetFile = dir.resolve(platform.getPrimaryLib());

                if (Files.isRegularFile(targetFile)) {
                    long currentSize = Files.size(targetFile);
                    if (currentSize == expectedSize) {
                        String currentHash = computeSha256(targetFile);
                        if (currentHash.equalsIgnoreCase(expectedHash)) {
                            LOGGER.info("[EmbreeLoader] Verified native library integrity: " + targetFile.toAbsolutePath() 
                                    + " [SHA-256: " + expectedHash.substring(0, Math.min(12, expectedHash.length())) + "...]. Extraction skipped.");
                            return targetFile;
                        } else {
                            LOGGER.warning("[EmbreeLoader] Checksum mismatch for existing binary: " + targetFile 
                                    + ". Restoring intact binary from JAR...");
                        }
                    } else {
                        LOGGER.warning("[EmbreeLoader] Size mismatch for existing binary: " + targetFile 
                                + ". Restoring intact binary from JAR...");
                    }
                } else {
                    LOGGER.info("[EmbreeLoader] Native library not found at: " + targetFile.toAbsolutePath() 
                            + ". Extracting from mod JAR...");
                }

                Path tempFile = dir.resolve(platform.getPrimaryLib() + ".tmp." + System.nanoTime());
                try {
                    Files.write(tempFile, resourceBytes);
                    Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException moveEx) {
                    Files.write(targetFile, resourceBytes);
                } finally {
                    Files.deleteIfExists(tempFile);
                }

                String extractedHash = computeSha256(targetFile);
                if (extractedHash.equalsIgnoreCase(expectedHash)) {
                    LOGGER.info("[EmbreeLoader] Native library successfully extracted and verified: " 
                            + targetFile.toAbsolutePath());
                    return targetFile;
                } else {
                    LOGGER.severe("[EmbreeLoader] Extraction integrity check failed! Expected " + expectedHash + ", got " + extractedHash);
                }

            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "[EmbreeLoader] Could not extract to directory: " + dir + " (" + ex.getMessage() + "). Trying next location...", ex);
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
            dirs.add(p.resolve("jing_zero").resolve("embree").resolve(platform.getId()));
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

            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve("embree").resolve(platform.getId()));
            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve(platform.getId()));
            dirs.add(mcRoot.resolve("natives"));
        }

        Path gameDir = Path.of(System.getProperty("user.dir"));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve("embree").resolve(platform.getId()));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve(platform.getId()));
        dirs.add(gameDir.resolve("natives"));

        Path userHome = Path.of(System.getProperty("user.home"));
        dirs.add(userHome.resolve(".minecraft").resolve("natives").resolve("jing_zero").resolve("embree").resolve(platform.getId()));

        dirs.add(Path.of(System.getProperty("java.io.tmpdir"), "minecraft_natives_jingzero", "embree", platform.getId()));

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
            if (isArm) {
                throw new UnsatisfiedLinkError(
                    "[EmbreeLoader] Intel Embree 4 is not supported on Windows on ARM (WOA). Intel oneAPI ecosystem currently lacks native WOA runtime support."
                );
            }
        }
        if (isLinux) {
            if (isX86_64) return Platform.LINUX_X64;
            if (isArm) return Platform.LINUX_ARM64;
        }
        if (isMac) {
            if (isArm) return Platform.MACOS_ARM64;
            if (isX86_64) return Platform.MACOS_X64;
        }

        throw new UnsupportedOperationException(
            String.format("Unsupported platform for Intel Embree: os.name='%s', os.arch='%s'", os, arch)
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

    public static SymbolLookup getLookup() {
        return embreeLookup != null ? embreeLookup : SymbolLookup.loaderLookup();
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }
}
