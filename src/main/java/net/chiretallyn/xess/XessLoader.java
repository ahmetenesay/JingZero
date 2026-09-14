package net.chiretallyn.xess;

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
 * High-performance, cross-platform native library loader for Intel XeSS Java bindings.
 * <p>
 * Manages runtime linking for:
 * <ul>
 *   <li>{@code libxess.dll} / {@code libxess.so} (Core XeSS upscaler)</li>
 *   <li>{@code libxell.dll} / {@code libxell.so} (Intel Xe Low Latency)</li>
 *   <li>{@code libxess_fg.dll} / {@code libxess_fg.so} (XeSS Frame Generation)</li>
 * </ul>
 * <p>
 * Supports classpath resource extraction with SHA-256 integrity verification,
 * atomic caching to Minecraft natives directories, and explicit system property overrides.
 */
public final class XessLoader {

    private static final Logger LOGGER = Logger.getLogger(XessLoader.class.getName());

    public enum Platform {
        WINDOWS_X64("windows-x64", "libxess.dll", "libxell.dll", "libxess_fg.dll"),
        WINDOWS_ARM64("windows-arm64", "libxess.dll", "libxell.dll", "libxess_fg.dll"),
        LINUX_X64("linux-x64", "libxess.so", "libxell.so", "libxess_fg.so"),
        LINUX_ARM64("linux-arm64", "libxess.so", "libxell.so", "libxess_fg.so");

        private final String id;
        private final String coreLib;
        private final String xellLib;
        private final String fgLib;

        Platform(String id, String coreLib, String xellLib, String fgLib) {
            this.id = id;
            this.coreLib = coreLib;
            this.xellLib = xellLib;
            this.fgLib = fgLib;
        }

        public String getId() {
            return id;
        }

        public String getCoreLib() {
            return coreLib;
        }

        public String getXellLib() {
            return xellLib;
        }

        public String getFgLib() {
            return fgLib;
        }

        public String getResourcePath(String libName) {
            return "/natives/xess/" + id + "/" + libName;
        }

        public String getFallbackResourcePath(String libName) {
            return "/natives/" + id + "/" + libName;
        }
    }

    private static volatile boolean coreLoaded = false;
    private static volatile boolean xellLoaded = false;
    private static volatile boolean fgLoaded = false;
    private static Platform currentPlatform = null;
    private static Path loadedPath = null;

    private XessLoader() {
        // Utility class
    }

    /**
     * Loads the Intel XeSS native binaries (core XeSS, and optionally XeLL and XeSS FG if available).
     */
    public static synchronized void load() {
        if (coreLoaded) {
            return;
        }

        currentPlatform = detectPlatform();
        LOGGER.info("[XessLoader] Initializing Intel XeSS loader for platform: " + currentPlatform.getId());

        // 1. Check custom path override (-Dxess.library.path=...)
        String customPath = System.getProperty("xess.library.path");
        if (customPath != null && !customPath.isBlank()) {
            Path dir = Path.of(customPath);
            if (Files.isDirectory(dir)) {
                tryLoadFromDirectory(dir);
                if (coreLoaded) {
                    return;
                }
            } else if (Files.isRegularFile(dir)) {
                try {
                    loadFromPath(dir);
                    return;
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING, "[XessLoader] Failed loading from xess.library.path: " + dir, t);
                }
            }
        }

        // 2. Check local project development paths
        Path devDir = Path.of("src", "main", "resources", "natives", "xess", currentPlatform.getId());
        if (Files.isDirectory(devDir)) {
            tryLoadFromDirectory(devDir);
            if (coreLoaded) {
                return;
            }
        }

        // 3. Extract from classpath resources with SHA-256 integrity verification
        try {
            extractAndLoadFromClasspath();
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[XessLoader] Classpath extraction failed", t);
        }

        if (coreLoaded) {
            return;
        }

        // 4. System.loadLibrary fallback
        try {
            System.loadLibrary("xess");
            coreLoaded = true;
            LOGGER.info("[XessLoader] Successfully loaded xess via System.loadLibrary");
            return;
        } catch (Throwable t) {
            LOGGER.log(Level.SEVERE, "[XessLoader] System.loadLibrary(\"xess\") failed: " + t.getMessage());
            throw new UnsatisfiedLinkError("[XessLoader] Could not load Intel XeSS libraries for platform: " 
                    + currentPlatform.getId());
        }
    }

    private static void tryLoadFromDirectory(Path dir) {
        Path xellPath = dir.resolve(currentPlatform.getXellLib());
        if (Files.isRegularFile(xellPath)) {
            try {
                System.load(xellPath.toAbsolutePath().toString());
                xellLoaded = true;
                LOGGER.info("[XessLoader] Loaded XeLL: " + xellPath.toAbsolutePath());
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[XessLoader] Optional XeLL not loaded: " + t.getMessage());
            }
        }

        Path corePath = dir.resolve(currentPlatform.getCoreLib());
        if (Files.isRegularFile(corePath)) {
            try {
                loadFromPath(corePath);
            } catch (Throwable t) {
                LOGGER.log(Level.SEVERE, "[XessLoader] Failed loading Core XeSS: " + corePath, t);
            }
        }

        Path fgPath = dir.resolve(currentPlatform.getFgLib());
        if (Files.isRegularFile(fgPath)) {
            try {
                System.load(fgPath.toAbsolutePath().toString());
                fgLoaded = true;
                LOGGER.info("[XessLoader] Loaded XeSS-FG: " + fgPath.toAbsolutePath());
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[XessLoader] Optional XeSS-FG not loaded: " + t.getMessage());
            }
        }
    }

    private static void extractAndLoadFromClasspath() {
        loadExtractedBinary(currentPlatform.getXellLib(), false);
        loadExtractedBinary(currentPlatform.getCoreLib(), true);
        loadExtractedBinary(currentPlatform.getFgLib(), false);
    }

    private static void loadExtractedBinary(String libName, boolean required) {
        String resPath = currentPlatform.getResourcePath(libName);
        try {
            byte[] bytes = readResourceBytes(resPath);
            if (bytes == null || bytes.length == 0) {
                bytes = readResourceBytes(currentPlatform.getFallbackResourcePath(libName));
            }
            if (bytes == null || bytes.length == 0) {
                if (required) {
                    LOGGER.warning("[XessLoader] Required resource not found: " + resPath);
                }
                return;
            }
            Path extracted = getOrExtractNativeBinary(bytes, libName);
            if (extracted != null) {
                if (libName.equals(currentPlatform.getCoreLib())) {
                    loadFromPath(extracted);
                } else {
                    System.load(extracted.toAbsolutePath().toString());
                    if (libName.equals(currentPlatform.getXellLib())) xellLoaded = true;
                    if (libName.equals(currentPlatform.getFgLib())) fgLoaded = true;
                    LOGGER.info("[XessLoader] Successfully loaded companion: " + extracted.getFileName());
                }
            }
        } catch (Throwable t) {
            if (required) {
                LOGGER.log(Level.SEVERE, "[XessLoader] Failed loading " + libName, t);
            } else {
                LOGGER.log(Level.FINE, "[XessLoader] Optional library " + libName + " not loaded", t);
            }
        }
    }

    private static void loadFromPath(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        LOGGER.info("[XessLoader] Loading native library: " + abs + " (" + (abs.toFile().length() / 1024) + " KB)");
        System.load(abs.toString());
        loadedPath = abs;
        coreLoaded = true;

        // Panama SymbolLookup verification
        boolean hasXessInit = SymbolLookup.loaderLookup().find("xessInit").isPresent();
        LOGGER.info("[XessLoader] Intel XeSS library loaded and verified. xessInit accessible: " + hasXessInit);
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = XessLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = XessLoader.class.getResourceAsStream("/" + path);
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

        List<Path> candidateDirs = resolveCandidateDirectories();
        for (Path dir : candidateDirs) {
            try {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                }
                Path targetFile = dir.resolve(libName);
                if (Files.isRegularFile(targetFile)) {
                    if (Files.size(targetFile) == expectedSize && computeSha256(targetFile).equalsIgnoreCase(expectedHash)) {
                        LOGGER.info("[XessLoader] Verified native library integrity: " + targetFile.toAbsolutePath() 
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
                    LOGGER.info("[XessLoader] Native library successfully extracted and verified: " + targetFile.toAbsolutePath());
                    return targetFile;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static List<Path> resolveCandidateDirectories() {
        List<Path> dirs = new ArrayList<>();
        String lwjglPath = System.getProperty("org.lwjgl.librarypath");
        if (lwjglPath != null && !lwjglPath.isBlank()) {
            Path p = Path.of(lwjglPath);
            dirs.add(p);
            dirs.add(p.resolve("jing_zero"));
        }

        Path mcRoot = findMinecraftRoot();
        if (mcRoot != null && Files.isDirectory(mcRoot)) {
            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve("xess").resolve(currentPlatform.getId()));
            dirs.add(mcRoot.resolve("natives"));
        }

        Path gameDir = Path.of(System.getProperty("user.dir"));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve("xess").resolve(currentPlatform.getId()));
        dirs.add(gameDir.resolve("natives"));

        Path userHome = Path.of(System.getProperty("user.home"));
        dirs.add(userHome.resolve(".minecraft").resolve("natives").resolve("jing_zero").resolve("xess").resolve(currentPlatform.getId()));
        dirs.add(Path.of(System.getProperty("java.io.tmpdir"), "minecraft_natives_jingzero", "xess", currentPlatform.getId()));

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
            throw new RuntimeException("SHA-256 not available", e);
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
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String osArch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        boolean isArm = osArch.contains("aarch64") || osArch.contains("arm");

        if (osName.contains("win")) {
            return isArm ? Platform.WINDOWS_ARM64 : Platform.WINDOWS_X64;
        } else if (osName.contains("linux") || osName.contains("nix")) {
            return isArm ? Platform.LINUX_ARM64 : Platform.LINUX_X64;
        }

        // Default fallback
        return Platform.WINDOWS_X64;
    }

    public static boolean isLoaded() {
        return coreLoaded;
    }

    public static boolean isXellLoaded() {
        return xellLoaded;
    }

    public static boolean isFgLoaded() {
        return fgLoaded;
    }

    public static Platform getCurrentPlatform() {
        return currentPlatform;
    }

    public static Path getLoadedPath() {
        return loadedPath;
    }

    public static void ensureLoaded() {
        if (!coreLoaded) {
            load();
        }
    }
}
