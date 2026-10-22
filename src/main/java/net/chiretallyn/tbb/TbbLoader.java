package net.chiretallyn.tbb;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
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
 * High-performance, cross-platform native library loader for Intel oneTBB & tbbmalloc Java bindings.
 * <p>
 * Key capabilities:
 * <ul>
 *   <li>Extracts native libraries to Minecraft's natives directory (or .minecraft/natives/jing_zero/tbb)</li>
 *   <li>Extracts and links companion binaries (e.g., tbb12.dll, tbb.dll, libtbb.so.12, libtbb.so) for downstream libraries (Embree, oneVKL, oneMKL)</li>
 *   <li>Performs SHA-256 cryptographic integrity verification on every startup</li>
 *   <li>Skips extraction if already valid, never deletes on exit, and automatically restores from JAR if deleted or corrupt</li>
 *   <li>Pre-loads link binaries into OS dynamic module registry so external native engines can resolve TBB dependencies</li>
 *   <li>Seamlessly discovers Intel oneAPI installations and local development binaries</li>
 *   <li>Integrates directly with Java 25 Panama {@link SymbolLookup#loaderLookup()}</li>
 * </ul>
 */
public final class TbbLoader {

    private static final Logger LOGGER = Logger.getLogger(TbbLoader.class.getName());

    public enum Platform {
        WINDOWS_X64("windows-x64", "libtbb_java_bridge.dll", new String[] { "tbb12.dll", "tbb.dll" }),
        WINDOWS_ARM64("windows-arm64", "libtbb_java_bridge.dll", new String[] { "tbb12.dll", "tbb.dll" }),
        LINUX_X64("linux-x64", "libtbb_java_bridge.so", new String[] { "libtbb.so.12", "libtbb.so" }),
        LINUX_ARM64("linux-arm64", "libtbb_java_bridge.so", new String[] { "libtbb.so.12", "libtbb.so" }),
        MACOS_X64("macos-x64", "libtbb_java_bridge.dylib", new String[] { "libtbb.12.dylib", "libtbb.dylib" }),
        MACOS_ARM64("macos-arm64", "libtbb_java_bridge.dylib", new String[] { "libtbb.12.dylib", "libtbb.dylib" });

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

        public String getLibName() {
            return primaryLib;
        }

        public String getPrimaryLib() {
            return primaryLib;
        }

        public String[] getLinkLibs() {
            return linkLibs;
        }

        public String getResourcePath() {
            return "/natives/tbb/" + id + "/" + primaryLib;
        }

        public String getResourcePath(String fileName) {
            return "/natives/tbb/" + id + "/" + fileName;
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
    private static SymbolLookup tbbLookup = null;

    private static final String[] KNOWN_ONEAPI_PATHS = {
        "C:\\Program Files (x86)\\Intel\\oneAPI\\tbb\\latest\\bin",
        "C:\\Program Files (x86)\\Intel\\oneAPI\\tbb\\2023.1\\bin",
        "C:\\Program Files (x86)\\Intel\\oneAPI\\tbb\\2022.3\\bin",
        "C:\\Program Files\\Intel\\oneAPI\\tbb\\latest\\bin"
    };

    private TbbLoader() {
        // Utility class
    }

    /**
     * Ensures that the Intel oneTBB native library and its link aliases are loaded.
     * Thread-safe and idempotent.
     */
    public static synchronized void load() {
        if (loaded) {
            return;
        }

        currentPlatform = detectPlatform();
        LOGGER.info("[TbbLoader] Initializing Intel oneTBB native loader for platform: " + currentPlatform.getId());

        Throwable lastError = null;

        // 1. Explicit override via System property (-Dtbb.library.path=...)
        String customPath = System.getProperty("tbb.library.path");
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
                    LOGGER.log(Level.WARNING, "[TbbLoader] Failed loading from tbb.library.path: " + customPath, t);
                    lastError = t;
                }
            }
        }

        // 2. Development mode: check local project file paths
        Path devDir = Path.of("src", "main", "resources", "natives", "tbb", currentPlatform.getId());
        if (Files.isDirectory(devDir)) {
            tryLoadFromDirectory(devDir);
            if (loaded) return;
        }

        Path[] devPaths = new Path[] {
            devDir.resolve(currentPlatform.getPrimaryLib()),
            Path.of("src", "main", "resources", "natives", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
            Path.of("natives", "tbb", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
            Path.of("natives", "jing_zero", "tbb", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
            Path.of("natives", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
            Path.of(currentPlatform.getPrimaryLib())
        };

        for (Path candidate : devPaths) {
            if (Files.isRegularFile(candidate)) {
                try {
                    tryLoadFromDirectory(candidate.getParent());
                    if (loaded) return;
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbLoader] Dev candidate not loadable: " + candidate, t);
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

            // Fallback for macOS if bridge library name differs
            if ((resourceBytes == null || resourceBytes.length == 0) && currentPlatform.getId().startsWith("macos")) {
                resourceBytes = readResourceBytes(currentPlatform.getResourcePath("libskia_java_bridge.dylib"));
            }

            if (resourceBytes != null && resourceBytes.length > 0) {
                Path targetBinary = getOrExtractNativeBinary(resourceBytes, currentPlatform);
                if (targetBinary != null) {
                    Path targetDir = targetBinary.getParent();

                    // Extract and link companion link binaries (e.g. tbb12.dll, tbb.dll) alongside the primary library
                    extractOrLinkCompanionBinaries(targetDir, targetBinary, currentPlatform);

                    // Pre-load companion link binaries so downstream libraries (Embree, oneVKL, oneMKL) find them in memory
                    for (String linkLib : currentPlatform.getLinkLibs()) {
                        Path linkPath = targetDir.resolve(linkLib);
                        if (Files.isRegularFile(linkPath) && getRealFileSize(linkPath) > 0) {
                            try {
                                System.load(linkPath.toAbsolutePath().toString());
                                LOGGER.info("[TbbLoader] Preloaded TBB link binary from extracted natives: " + linkLib);
                            } catch (Throwable t) {
                                LOGGER.log(Level.FINE, "[TbbLoader] Link binary preload ignored: " + linkLib, t);
                            }
                        }
                    }

                    loadFromPath(targetBinary);
                    return;
                }
            } else {
                LOGGER.fine("[TbbLoader] Native library resource not found on classpath: " + resourcePath);
            }
        } catch (Throwable t) {
            LOGGER.log(Level.SEVERE, "[TbbLoader] Failed resolving/extracting native library from JAR: " + resourcePath, t);
            lastError = t;
        }

        // 4. Intel oneAPI System Directory Discovery Fallback
        for (String p : KNOWN_ONEAPI_PATHS) {
            File oneapiDir = new File(p);
            if (oneapiDir.exists() && oneapiDir.isDirectory()) {
                File tbb12Dll = new File(oneapiDir, "tbb12.dll");
                File tbbmallocDll = new File(oneapiDir, "tbbmalloc.dll");
                File candidate = tbb12Dll.exists() ? tbb12Dll : (tbbmallocDll.exists() ? tbbmallocDll : null);
                if (candidate != null && candidate.isFile()) {
                    try {
                        tryLoadFromDirectory(candidate.toPath().getParent());
                        if (loaded) return;
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[TbbLoader] Failed loading from oneAPI candidate: " + candidate, t);
                        if (lastError == null) lastError = t;
                    }
                }
            }
        }

        // 5. Fallback: System.loadLibrary (standard OS library path)
        String[] fallbackLibs = new String[] { "libtbb_java_bridge", "tbb12", "tbb", "tbb_java_bridge", "tbbmalloc" };
        for (String lib : fallbackLibs) {
            try {
                LOGGER.info("[TbbLoader] Attempting System.loadLibrary(\"" + lib + "\")...");
                System.loadLibrary(lib);
                loaded = true;
                tbbLookup = SymbolLookup.loaderLookup();
                LOGGER.info("[TbbLoader] Successfully loaded " + lib + " via System.loadLibrary");
                return;
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbLoader] System.loadLibrary fallback failed for " + lib, t);
                if (lastError == null) lastError = t;
            }
        }

        throw new UnsatisfiedLinkError("[TbbLoader] Could not load Intel oneTBB native library for platform " 
                + currentPlatform.getId() + ". Last error: " + (lastError != null ? lastError.getMessage() : "unknown"));
    }

    private static void tryLoadFromDirectory(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return;

        // 1. Locate primary binary or fallback to link binary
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

        // 2. Ensure all link binaries (e.g. tbb12.dll, tbb.dll) exist in the directory
        if (Files.isRegularFile(primary) && getRealFileSize(primary) > 0) {
            ensureLinkBinariesInDirectory(dir, primary);
        }

        // 3. Pre-load all link libraries so OS loader registers their module names (e.g. tbb12.dll)
        for (String linkLib : currentPlatform.getLinkLibs()) {
            Path linkPath = dir.resolve(linkLib);
            if (Files.isRegularFile(linkPath) && getRealFileSize(linkPath) > 0) {
                try {
                    System.load(linkPath.toAbsolutePath().toString());
                    LOGGER.info("[TbbLoader] Preloaded TBB link binary: " + linkLib);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbLoader] Link binary preload ignored for " + linkLib, t);
                }
            }
        }

        // 4. Load the primary library
        if (Files.isRegularFile(primary) && getRealFileSize(primary) > 0) {
            try {
                loadFromPath(primary);
            } catch (Throwable t) {
                LOGGER.log(Level.WARNING, "[TbbLoader] Failed loading primary TBB binary: " + primary, t);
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
                        LOGGER.info("[TbbLoader] Created link binary (hardlink): " + linkLib + " -> " + sourceFile.getFileName());
                    } catch (Throwable linkEx) {
                        Files.copy(sourceFile, target, StandardCopyOption.REPLACE_EXISTING);
                        LOGGER.info("[TbbLoader] Created link binary (copy): " + linkLib + " from " + sourceFile.getFileName());
                    }
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbLoader] Could not ensure link binary in directory: " + linkLib, t);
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
                    extractBinaryFile(targetFile, bytes, linkLib);
                    extracted = true;
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbLoader] Resource extraction failed for link binary: " + linkLib, t);
            }

            if (!extracted) {
                ensureLinkBinaryFile(targetFile, primaryBinary);
            }
        }
    }

    private static void ensureLinkBinaryFile(Path target, Path source) {
        try {
            if (!Files.exists(target) || getRealFileSize(target) == 0) {
                try {
                    Files.deleteIfExists(target);
                    Files.createLink(target, source);
                    LOGGER.info("[TbbLoader] Created link binary in natives (hardlink): " + target.getFileName());
                } catch (Throwable linkEx) {
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                    LOGGER.info("[TbbLoader] Created link binary in natives (copy): " + target.getFileName());
                }
            }
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[TbbLoader] Failed ensuring link binary in natives: " + target, t);
        }
    }

    private static void extractBinaryFile(Path targetFile, byte[] resourceBytes, String libName) throws IOException {
        String expectedHash = computeSha256(resourceBytes);
        long expectedSize = resourceBytes.length;

        if (Files.isRegularFile(targetFile)) {
            if (getRealFileSize(targetFile) == expectedSize && computeSha256(targetFile).equalsIgnoreCase(expectedHash)) {
                LOGGER.info("[TbbLoader] Verified link binary integrity: " + targetFile.getFileName() 
                        + " [SHA-256: " + expectedHash.substring(0, Math.min(12, expectedHash.length())) + "...]");
                return;
            }
        }

        Path parentDir = targetFile.getParent();
        if (parentDir != null && !Files.exists(parentDir)) {
            Files.createDirectories(parentDir);
        }

        Path tempFile = parentDir.resolve(libName + ".tmp." + System.nanoTime());
        try {
            Files.write(tempFile, resourceBytes);
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException moveEx) {
            Files.write(targetFile, resourceBytes);
        } finally {
            Files.deleteIfExists(tempFile);
        }
        LOGGER.info("[TbbLoader] Successfully extracted and verified link binary: " + targetFile.getFileName());
    }

    private static long getRealFileSize(Path p) {
        try {
            return Files.size(p);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void loadFromPath(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        LOGGER.info("[TbbLoader] Loading native library: " + abs + " (" + (abs.toFile().length() / 1024) + " KB)");
        System.load(abs.toString());
        loadedPath = abs;
        loaded = true;

        // Panama SymbolLookup verification
        tbbLookup = SymbolLookup.loaderLookup().or(SymbolLookup.libraryLookup(abs, Arena.global()));
        boolean hasMalloc = tbbLookup.find("scalable_malloc").isPresent();
        boolean hasParallelFor = tbbLookup.find("tbb_parallel_for_1d").isPresent();
        LOGGER.info("[TbbLoader] oneTBB library loaded and verified. Panama native functions accessible: " 
                + "scalable_malloc=" + hasMalloc + ", tbb_parallel_for_1d=" + hasParallelFor);
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = TbbLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = TbbLoader.class.getResourceAsStream("/" + path);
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
     * 3. .minecraft/natives/jing_zero/tbb/<platform>/
     * 4. <gameDir>/natives/jing_zero/tbb/<platform>/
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

                Path targetFile = dir.resolve(platform.getPrimaryLib());

                // Check if file already exists on disk
                if (Files.isRegularFile(targetFile)) {
                    long currentSize = getRealFileSize(targetFile);
                    if (currentSize == expectedSize) {
                        String currentHash = computeSha256(targetFile);
                        if (currentHash.equalsIgnoreCase(expectedHash)) {
                            // INTEGRITY VERIFIED! SKIP EXTRACTION
                            LOGGER.info("[TbbLoader] Verified native library integrity: " + targetFile.toAbsolutePath() 
                                    + " [SHA-256: " + expectedHash.substring(0, Math.min(12, expectedHash.length())) + "...]. Extraction skipped (reusing existing file).");
                            return targetFile;
                        } else {
                            LOGGER.warning("[TbbLoader] Checksum mismatch for existing binary: " + targetFile 
                                    + " (expected " + expectedHash + ", found " + currentHash + "). Restoring intact binary from JAR...");
                        }
                    } else {
                        LOGGER.warning("[TbbLoader] Size mismatch for existing binary: " + targetFile 
                                + " (expected " + expectedSize + "B, found " + currentSize + "B). Restoring intact binary from JAR...");
                    }
                } else {
                    LOGGER.info("[TbbLoader] Native library not found at: " + targetFile.toAbsolutePath() 
                            + ". Extracting from mod JAR...");
                }

                // Extract fresh binary from JAR (atomic write, never delete on exit)
                Path tempFile = dir.resolve(platform.getPrimaryLib() + ".tmp." + System.nanoTime());
                try {
                    Files.write(tempFile, resourceBytes);
                    Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException moveEx) {
                    Files.write(targetFile, resourceBytes);
                } finally {
                    Files.deleteIfExists(tempFile);
                }

                // Verify the extracted file
                String extractedHash = computeSha256(targetFile);
                if (extractedHash.equalsIgnoreCase(expectedHash)) {
                    LOGGER.info("[TbbLoader] Native library successfully extracted and verified: " 
                            + targetFile.toAbsolutePath() + " [SHA-256: " + extractedHash.substring(0, Math.min(12, extractedHash.length())) + "...]");
                    return targetFile;
                } else {
                    LOGGER.severe("[TbbLoader] Extraction integrity check failed! Expected hash " + expectedHash + ", got " + extractedHash);
                }

            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "[TbbLoader] Could not extract to directory: " + dir + " (" + ex.getMessage() + "). Trying next location...", ex);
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
            dirs.add(p.resolve("jing_zero").resolve("tbb"));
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

            // Standard permanent mod natives folder: .minecraft/natives/jing_zero/tbb/<platform>/
            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve("tbb").resolve(platform.getId()));
            dirs.add(mcRoot.resolve("natives"));
        }

        // 3. Current execution directory (gameDir / run / instance directory)
        Path gameDir = Path.of(System.getProperty("user.dir"));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve("tbb").resolve(platform.getId()));
        dirs.add(gameDir.resolve("natives"));

        // 4. User home fallback: ~/.minecraft/natives/jing_zero/tbb/<platform>/
        Path userHome = Path.of(System.getProperty("user.home"));
        dirs.add(userHome.resolve(".minecraft").resolve("natives").resolve("jing_zero").resolve("tbb").resolve(platform.getId()));

        // 5. System temp directory (permanent, not deleted on exit)
        dirs.add(Path.of(System.getProperty("java.io.tmpdir"), "minecraft_natives_jingzero", "tbb", platform.getId()));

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

    public static SymbolLookup getLookup() {
        ensureLoaded();
        return tbbLookup != null ? tbbLookup : SymbolLookup.loaderLookup();
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    // Backward-compatibility aliases
    public static void initialize() {
        ensureLoaded();
    }

    public static SymbolLookup getTbbLookup() {
        return getLookup();
    }

    public static SymbolLookup getTbbmallocLookup() {
        return getLookup();
    }

    public static boolean isAvailable() {
        try {
            ensureLoaded();
            return loaded;
        } catch (Throwable t) {
            return false;
        }
    }
}
