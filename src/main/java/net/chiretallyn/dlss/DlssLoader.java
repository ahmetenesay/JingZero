package net.chiretallyn.dlss;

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
 * High-performance native library loader for NVIDIA Streamline / DLSS Java bindings.
 * <p>
 * Manages runtime linking and extraction for NVIDIA Streamline components:
 * <ul>
 *   <li>{@code sl.interposer.dll} (Core Streamline Interposer dispatcher)</li>
 *   <li>{@code sl.common.dll} (Streamline Common runtime)</li>
 *   <li>{@code sl.dlss.dll} (DLSS Super Resolution plugin)</li>
 *   <li>{@code sl.dlss_g.dll} (DLSS Frame Generation plugin)</li>
 *   <li>{@code sl.dlss_d.dll} (DLSS Ray Reconstruction plugin)</li>
 *   <li>{@code sl.reflex.dll} (NVIDIA Reflex low latency plugin)</li>
 *   <li>{@code sl.nis.dll} (NVIDIA Image Scaling plugin)</li>
 * </ul>
 * Performs SHA-256 cryptographic integrity verification, caches to Minecraft natives,
 * and skips extraction when already valid.
 */
public final class DlssLoader {

    private static final Logger LOGGER = Logger.getLogger(DlssLoader.class.getName());

    public enum Platform {
        WINDOWS_X64("windows-x64", "sl.interposer.dll", new String[] {
            "sl.common.dll", "sl.dlss.dll", "sl.dlss_g.dll", "sl.dlss_d.dll", "sl.reflex.dll", "sl.nis.dll"
        });

        private final String id;
        private final String primaryLib;
        private final String[] pluginLibs;

        Platform(String id, String primaryLib, String[] pluginLibs) {
            this.id = id;
            this.primaryLib = primaryLib;
            this.pluginLibs = pluginLibs;
        }

        public String getId() {
            return id;
        }

        public String getPrimaryLib() {
            return primaryLib;
        }

        public String[] getPluginLibs() {
            return pluginLibs;
        }

        public String getResourcePath(String libName) {
            return "/natives/dlss/" + id + "/" + libName;
        }
    }

    private static volatile boolean loaded = false;
    private static Platform currentPlatform = null;
    private static Path loadedPath = null;

    private DlssLoader() {
        // Utility class
    }

    /**
     * Initializes and loads the NVIDIA Streamline runtime libraries.
     */
    public static synchronized void load() {
        if (loaded) {
            return;
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("win")) {
            LOGGER.warning("[DlssLoader] NVIDIA Streamline / DLSS is only supported on Windows.");
            throw new UnsatisfiedLinkError("[DlssLoader] NVIDIA Streamline / DLSS is only supported on Windows.");
        }

        currentPlatform = Platform.WINDOWS_X64;
        LOGGER.info("[DlssLoader] Initializing NVIDIA Streamline loader for platform: " + currentPlatform.getId());

        Throwable lastError = null;

        // 1. Explicit override via System property (-Ddlss.library.path=... or -Djingzero.dlss.path=...)
        String customPath = System.getProperty("dlss.library.path", System.getProperty("jingzero.dlss.path"));
        if (customPath != null && !customPath.isBlank()) {
            Path path = Path.of(customPath);
            if (Files.isDirectory(path)) {
                tryLoadFromDirectory(path);
                if (loaded) return;
            } else if (Files.isRegularFile(path)) {
                try {
                    loadFromPath(path);
                    return;
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING, "[DlssLoader] Failed loading from dlss.library.path: " + customPath, t);
                    lastError = t;
                }
            }
        }

        // 2. Development mode: check local project file paths
        Path devDir = Path.of("src", "main", "resources", "natives", "dlss", currentPlatform.getId());
        if (Files.isDirectory(devDir)) {
            tryLoadFromDirectory(devDir);
            if (loaded) return;
        }

        // 3. Classpath extraction to Minecraft's natives directory with SHA-256 integrity validation
        try {
            extractAndLoadFromClasspath();
            if (loaded) return;
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[DlssLoader] Classpath extraction failed", t);
            lastError = t;
        }

        // 4. System.loadLibrary fallback
        try {
            LOGGER.info("[DlssLoader] Attempting System.loadLibrary(\"sl.interposer\")...");
            System.loadLibrary("sl.interposer");
            loaded = true;
            LOGGER.info("[DlssLoader] Successfully loaded sl.interposer via System.loadLibrary");
            return;
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[DlssLoader] System.loadLibrary fallback failed", t);
            if (lastError == null) lastError = t;
        }

        LOGGER.severe("[DlssLoader] NVIDIA Streamline native binaries (sl.interposer.dll) not found on library path.");
        throw new UnsatisfiedLinkError("[DlssLoader] Could not load NVIDIA Streamline native library (sl.interposer.dll) for platform "
                + currentPlatform.getId() + ". Last error: " + (lastError != null ? lastError.getMessage() : "not found"));
    }

    private static void tryLoadFromDirectory(Path dir) {
        // Load plugins / companion dlls if present
        for (String plugin : currentPlatform.getPluginLibs()) {
            Path p = dir.resolve(plugin);
            if (Files.isRegularFile(p)) {
                try {
                    System.load(p.toAbsolutePath().toString());
                    LOGGER.fine("[DlssLoader] Preloaded companion DLL: " + plugin);
                } catch (Throwable ignored) {}
            }
        }

        Path primary = dir.resolve(currentPlatform.getPrimaryLib());
        if (Files.isRegularFile(primary)) {
            try {
                loadFromPath(primary);
            } catch (Throwable t) {
                LOGGER.log(Level.WARNING, "[DlssLoader] Failed loading primary DLL: " + primary, t);
            }
        }
    }

    private static void extractAndLoadFromClasspath() {
        // Extract companions first
        for (String plugin : currentPlatform.getPluginLibs()) {
            extractLibraryResource(plugin, false);
        }
        // Extract and load primary
        Path primary = extractLibraryResource(currentPlatform.getPrimaryLib(), true);
        if (primary != null) {
            loadFromPath(primary);
        }
    }

    private static Path extractLibraryResource(String libName, boolean required) {
        String resPath = currentPlatform.getResourcePath(libName);
        try {
            byte[] bytes = readResourceBytes(resPath);
            if (bytes == null || bytes.length == 0) {
                if (required) {
                    LOGGER.warning("[DlssLoader] Required resource not found: " + resPath);
                }
                return null;
            }
            return getOrExtractNativeBinary(bytes, libName);
        } catch (Throwable t) {
            if (required) {
                LOGGER.log(Level.SEVERE, "[DlssLoader] Failed extracting " + libName, t);
            }
            return null;
        }
    }

    private static void loadFromPath(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        LOGGER.info("[DlssLoader] Loading native library: " + abs + " (" + (abs.toFile().length() / 1024) + " KB)");
        System.load(abs.toString());
        loadedPath = abs;
        loaded = true;

        // Panama SymbolLookup verification
        boolean hasSlInit = SymbolLookup.loaderLookup().find("slInit").isPresent();
        LOGGER.info("[DlssLoader] NVIDIA Streamline loaded and verified. slInit accessible: " + hasSlInit);
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = DlssLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = DlssLoader.class.getResourceAsStream("/" + path);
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

    private static Path getOrExtractNativeBinary(byte[] resourceBytes, String libName) throws IOException {
        String expectedHash = computeSha256(resourceBytes);
        long expectedSize = resourceBytes.length;

        List<Path> candidateDirs = resolveNativesCandidateDirectories();

        for (Path dir : candidateDirs) {
            try {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                }

                Path targetFile = dir.resolve(libName);

                if (Files.isRegularFile(targetFile)) {
                    if (Files.size(targetFile) == expectedSize && computeSha256(targetFile).equalsIgnoreCase(expectedHash)) {
                        LOGGER.info("[DlssLoader] Verified native library integrity: " + targetFile.toAbsolutePath() 
                                + " [SHA-256: " + expectedHash.substring(0, 12) + "...]. Extraction skipped.");
                        return targetFile;
                    }
                }

                Path tempFile = dir.resolve(libName + ".tmp." + System.nanoTime());
                try {
                    Files.write(tempFile, resourceBytes);
                    Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException ex) {
                    Files.write(targetFile, resourceBytes);
                } finally {
                    Files.deleteIfExists(tempFile);
                }

                if (computeSha256(targetFile).equalsIgnoreCase(expectedHash)) {
                    LOGGER.info("[DlssLoader] Native library successfully extracted and verified: " + targetFile.toAbsolutePath());
                    return targetFile;
                }
            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "[DlssLoader] Could not extract " + libName + " to: " + dir, ex);
            }
        }
        return null;
    }

    private static List<Path> resolveNativesCandidateDirectories() {
        List<Path> dirs = new ArrayList<>();
        String lwjgl = System.getProperty("org.lwjgl.librarypath");
        if (lwjgl != null && !lwjgl.isBlank()) {
            Path p = Path.of(lwjgl);
            dirs.add(p);
            dirs.add(p.resolve("jing_zero"));
        }

        Path mcRoot = findMinecraftRoot();
        if (mcRoot != null && Files.isDirectory(mcRoot)) {
            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve("dlss"));
            dirs.add(mcRoot.resolve("natives"));
        }

        Path gameDir = Path.of(System.getProperty("user.dir"));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve("dlss"));
        dirs.add(gameDir.resolve("natives"));

        Path userHome = Path.of(System.getProperty("user.home"));
        dirs.add(userHome.resolve(".minecraft").resolve("natives").resolve("jing_zero").resolve("dlss"));
        dirs.add(Path.of(System.getProperty("java.io.tmpdir"), "minecraft_natives_jingzero", "dlss"));

        return dirs;
    }

    private static Path findMinecraftRoot() {
        String appData = System.getenv("APPDATA");
        if (appData != null) {
            Path p = Path.of(appData, ".minecraft");
            if (Files.isDirectory(p)) return p;
        }
        Path userMc = Path.of(System.getProperty("user.home"), ".minecraft");
        if (Files.isDirectory(userMc)) return userMc;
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

    public static boolean isLoaded() {
        return loaded;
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
