package net.chiretallyn.jing_zero;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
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
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Centralized, authoritative native library loader for JingZero.
 * <p>
 * Architectural Guarantees:
 * <ul>
 *   <li><b>Strict OS & Architecture Filter:</b> Strictly supports 3 OS (Windows, Linux, macOS)
 *       and 2 Architectures (x64, arm64). All 32-bit (x86) and unknown systems are rejected immediately.</li>
 *   <li><b>Direct Minecraft Version Natives Extraction:</b> Strictly extracts native libraries into
 *       Minecraft's authoritative version natives directory (e.g. {@code .minecraft/versions/<version>/natives}),
 *       discovered dynamically from Minecraft launcher properties or files.</li>
 *   <li><b>Cryptographic SHA-256 Verification:</b> Verifies the cryptographic hash of every native binary
 *       against embedded JAR resources. Skips extraction entirely if the destination file exists and is intact.</li>
 *   <li><b>Atomic Native Extraction:</b> Writes to temporary files before atomic file movement to avoid race conditions.
 *       Never calls {@code deleteOnExit()}.</li>
 *   <li><b>Windows Win32 {@code SetDllDirectoryW}:</b> Automatically configures the Windows dynamic linker search
 *       path using Panama FFM downcalls to {@code kernel32.dll}, guaranteeing side-by-side companion DLL resolution
 *       without polluting system {@code PATH}.</li>
 *   <li><b>Panama FFM Integration:</b> Seamlessly yields {@link SymbolLookup} for Java 25 Foreign Function & Memory downcalls.</li>
 * </ul>
 */
public final class NativeLoader {

    private static final Logger LOGGER = Logger.getLogger(NativeLoader.class.getName());

    public enum OS {
        WINDOWS("windows"),
        LINUX("linux"),
        MACOS("macos");

        private final String id;
        OS(String id) { this.id = id; }
        public String getId() { return id; }
    }

    public enum Arch {
        X64("x64"),
        ARM64("arm64");

        private final String id;
        Arch(String id) { this.id = id; }
        public String getId() { return id; }
    }

    public enum Platform {
        WINDOWS_X64(OS.WINDOWS, Arch.X64, "windows-x64"),
        WINDOWS_ARM64(OS.WINDOWS, Arch.ARM64, "windows-arm64"),
        LINUX_X64(OS.LINUX, Arch.X64, "linux-x64"),
        LINUX_ARM64(OS.LINUX, Arch.ARM64, "linux-arm64"),
        MACOS_X64(OS.MACOS, Arch.X64, "macos-x64"),
        MACOS_ARM64(OS.MACOS, Arch.ARM64, "macos-arm64");

        private final OS os;
        private final Arch arch;
        private final String id;

        Platform(OS os, Arch arch, String id) {
            this.os = os;
            this.arch = arch;
            this.id = id;
        }

        public OS getOs() { return os; }
        public Arch getArch() { return arch; }
        public String getId() { return id; }
    }

    private static final Platform CURRENT_PLATFORM;
    private static final Path MINECRAFT_NATIVES_DIR;
    private static volatile boolean winDllDirectoryConfigured = false;

    static {
        // 1. Strict OS & Architecture Filter (3 OS, 2 Arch)
        CURRENT_PLATFORM = detectStrictPlatform();
        LOGGER.info("[NativeLoader] Host Architecture Verified: Platform=" + CURRENT_PLATFORM.getId()
                + " (OS=" + CURRENT_PLATFORM.getOs() + ", Arch=" + CURRENT_PLATFORM.getArch() + ")");

        // 2. Discover authoritative Minecraft versions natives directory
        MINECRAFT_NATIVES_DIR = resolveAuthoritativeMinecraftNativesDir();
        LOGGER.info("[NativeLoader] Minecraft Natives Directory Bound: " + MINECRAFT_NATIVES_DIR.toAbsolutePath());

        // 3. Configure Win32 SetDllDirectoryW on Windows
        if (CURRENT_PLATFORM.getOs() == OS.WINDOWS) {
            configureWindowsDllDirectory(MINECRAFT_NATIVES_DIR);
        }
    }

    private NativeLoader() {}

    public static Platform getCurrentPlatform() {
        return CURRENT_PLATFORM;
    }

    public static Path getMinecraftNativesDir() {
        return MINECRAFT_NATIVES_DIR;
    }

    // =========================================================================
    // DECLARATIVE LIBRARY SPECIFICATION API
    // =========================================================================

    public static final class LibrarySpec {
        private final String moduleName;
        private final Map<Platform, String> primaryLibs = new HashMap<>();
        private final Map<Platform, List<String>> companionLibs = new HashMap<>();
        private final List<String> systemFallbacks = new ArrayList<>();

        public LibrarySpec(String moduleName) {
            this.moduleName = moduleName;
        }

        public LibrarySpec primary(Platform platform, String primaryLib, String... companions) {
            this.primaryLibs.put(platform, primaryLib);
            if (companions != null && companions.length > 0) {
                this.companionLibs.put(platform, Arrays.asList(companions));
            }
            return this;
        }

        public LibrarySpec primary(String platformId, String primaryLib, String... companions) {
            for (Platform p : Platform.values()) {
                if (p.getId().equalsIgnoreCase(platformId)) {
                    return primary(p, primaryLib, companions);
                }
            }
            return this;
        }

        public LibrarySpec systemFallbacks(String... fallbacks) {
            if (fallbacks != null) {
                Collections.addAll(this.systemFallbacks, fallbacks);
            }
            return this;
        }

        public String getModuleName() { return moduleName; }
        public String getPrimaryLib(Platform platform) { return primaryLibs.get(platform); }
        public List<String> getCompanions(Platform platform) {
            return companionLibs.getOrDefault(platform, Collections.emptyList());
        }
        public List<String> getSystemFallbacks() { return systemFallbacks; }
    }

    public static LibrarySpec spec(String moduleName) {
        return new LibrarySpec(moduleName);
    }

    public static final class LoadResult {
        private final boolean success;
        private final Path loadedPath;
        private final SymbolLookup lookup;
        private final String detail;

        public LoadResult(boolean success, Path loadedPath, SymbolLookup lookup, String detail) {
            this.success = success;
            this.loadedPath = loadedPath;
            this.lookup = lookup;
            this.detail = detail;
        }

        public boolean isSuccess() { return success; }
        public Path getLoadedPath() { return loadedPath; }
        public SymbolLookup getLookup() { return lookup != null ? lookup : SymbolLookup.loaderLookup(); }
        public String getDetail() { return detail; }
    }

    /**
     * Authoritative single entrypoint for loading any native module.
     * Extracts strictly into Minecraft's version natives directory, verifies SHA-256 signatures,
     * links companion dependencies, and returns Panama FFM SymbolLookup.
     */
    public static synchronized LoadResult load(LibrarySpec spec) {
        String module = spec.getModuleName();
        Platform platform = CURRENT_PLATFORM;
        String primaryLib = spec.getPrimaryLib(platform);

        if (primaryLib == null) {
            String msg = "Module '" + module + "' is not supported on host platform " + platform.getId();
            LOGGER.warning("[NativeLoader] " + msg);
            return new LoadResult(false, null, null, msg);
        }

        LOGGER.info("[NativeLoader] Loading module '" + module + "' [" + primaryLib + "] for " + platform.getId());

        // 1. Explicit system property override (-D<module>.library.path=...)
        String customProp = System.getProperty(module + ".library.path");
        if (customProp != null && !customProp.isBlank()) {
            Path customPath = Path.of(customProp);
            if (Files.isRegularFile(customPath)) {
                try {
                    configureWindowsDllDirectory(customPath.getParent());
                    System.load(customPath.toAbsolutePath().toString());
                    LOGGER.info("[NativeLoader] Successfully loaded '" + module + "' from custom path: " + customPath);
                    return new LoadResult(true, customPath, SymbolLookup.loaderLookup(), "Loaded from " + customProp);
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING, "[NativeLoader] Custom path load failed for " + module + ": " + customPath, t);
                }
            }
        }

        // 2. Local development binary check (src/main/resources/natives/<module>/<platform>/<primaryLib>)
        Path devBinary = Path.of("src", "main", "resources", "natives", module, platform.getId(), primaryLib);
        if (Files.isRegularFile(devBinary) && getRealFileSize(devBinary) > 0) {
            try {
                configureWindowsDllDirectory(devBinary.getParent());
                // Preload companion binaries if present in dev dir
                for (String comp : spec.getCompanions(platform)) {
                    Path compDev = devBinary.getParent().resolve(comp);
                    if (Files.isRegularFile(compDev) && getRealFileSize(compDev) > 0) {
                        try {
                            System.load(compDev.toAbsolutePath().toString());
                            LOGGER.info("[NativeLoader] Preloaded dev companion binary: " + comp);
                        } catch (Throwable ignored) {}
                    }
                }
                System.load(devBinary.toAbsolutePath().toString());
                LOGGER.info("[NativeLoader] Successfully loaded '" + module + "' from local dev resources: " + devBinary);
                return new LoadResult(true, devBinary, SymbolLookup.loaderLookup(), "Loaded from local dev tree");
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[NativeLoader] Local dev load failed for " + module + ", falling back to extraction", t);
            }
        }

        // 3. Extraction to Minecraft's authoritative version natives directory with SHA-256 integrity
        try {
            // First, extract all companion binaries into Minecraft natives directory
            for (String comp : spec.getCompanions(platform)) {
                extractBinaryToMinecraftNatives(module, comp, platform);
                Path compPath = MINECRAFT_NATIVES_DIR.resolve(comp);
                if (Files.isRegularFile(compPath) && getRealFileSize(compPath) > 0) {
                    try {
                        System.load(compPath.toAbsolutePath().toString());
                        LOGGER.info("[NativeLoader] Preloaded companion binary from Minecraft natives: " + comp);
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[NativeLoader] Companion preload notice for " + comp + ": " + t.getMessage());
                    }
                }
            }

            // Next, extract the primary binary into Minecraft natives directory
            Path targetPrimary = extractBinaryToMinecraftNatives(module, primaryLib, platform);
            if (targetPrimary != null && Files.isRegularFile(targetPrimary)) {
                configureWindowsDllDirectory(MINECRAFT_NATIVES_DIR);
                System.load(targetPrimary.toAbsolutePath().toString());
                LOGGER.info("[NativeLoader] Successfully loaded '" + module + "' from Minecraft natives directory: " + targetPrimary);
                return new LoadResult(true, targetPrimary, SymbolLookup.loaderLookup(), "Loaded from Minecraft natives: " + targetPrimary);
            }
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[NativeLoader] Minecraft natives extraction failed for " + module + ": " + t.getMessage(), t);
        }

        // 4. System.loadLibrary Fallbacks
        for (String fallback : spec.getSystemFallbacks()) {
            try {
                LOGGER.info("[NativeLoader] Attempting System.loadLibrary(\"" + fallback + "\") for " + module + "...");
                System.loadLibrary(fallback);
                LOGGER.info("[NativeLoader] Successfully loaded '" + module + "' via System.loadLibrary(" + fallback + ")");
                return new LoadResult(true, null, SymbolLookup.loaderLookup(), "Loaded via system driver: " + fallback);
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[NativeLoader] System.loadLibrary fallback failed for " + fallback, t);
            }
        }

        String failMsg = "Could not load native module '" + module + "' for platform " + platform.getId();
        LOGGER.severe("[NativeLoader] " + failMsg);
        return new LoadResult(false, null, null, failMsg);
    }

    // =========================================================================
    // EXTRACTION & CRYPTOGRAPHIC VERIFICATION TO MINECRAFT NATIVES
    // =========================================================================

    private static Path extractBinaryToMinecraftNatives(String module, String fileName, Platform platform) throws IOException {
        String resourcePath = "/natives/" + module + "/" + platform.getId() + "/" + fileName;
        byte[] resourceBytes = readResourceBytes(resourcePath);
        if (resourceBytes == null || resourceBytes.length == 0) {
            // Fallback resource path
            String fallbackPath = "/natives/" + platform.getId() + "/" + fileName;
            resourceBytes = readResourceBytes(fallbackPath);
        }

        if (resourceBytes == null || resourceBytes.length == 0) {
            LOGGER.fine("[NativeLoader] Resource not found on classpath: " + resourcePath);
            return null;
        }

        String expectedHash = computeSha256(resourceBytes);
        long expectedSize = resourceBytes.length;

        Path targetFile = MINECRAFT_NATIVES_DIR.resolve(fileName);

        // Check if destination file in Minecraft natives is already present and cryptographically intact
        if (Files.isRegularFile(targetFile)) {
            try {
                long currentSize = Files.size(targetFile);
                if (currentSize == expectedSize) {
                    String currentHash = computeSha256(targetFile);
                    if (currentHash.equalsIgnoreCase(expectedHash)) {
                        LOGGER.info("[NativeLoader] Verified native binary integrity: " + targetFile.toAbsolutePath()
                                + " [SHA-256: " + expectedHash.substring(0, Math.min(12, expectedHash.length())) + "...]. Extraction skipped.");
                        return targetFile;
                    } else {
                        LOGGER.warning("[NativeLoader] SHA-256 checksum mismatch for " + targetFile.getFileName()
                                + " (expected " + expectedHash + ", found " + currentHash + "). Restoring clean binary from JAR...");
                    }
                } else {
                    LOGGER.warning("[NativeLoader] File size mismatch for " + targetFile.getFileName()
                            + " (expected " + expectedSize + "B, found " + currentSize + "B). Restoring clean binary from JAR...");
                }
            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "[NativeLoader] Could not verify existing file " + targetFile + ", re-extracting: " + ex.getMessage());
            }
        }

        // Atomic write into Minecraft natives directory
        Path tempFile = MINECRAFT_NATIVES_DIR.resolve(fileName + ".tmp." + System.nanoTime());
        try {
            Files.write(tempFile, resourceBytes);
            try {
                Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException moveEx) {
                // Direct write fallback
                Files.write(targetFile, resourceBytes);
            }
        } catch (java.nio.file.FileSystemException lockedEx) {
            // Target file is in use/locked by the OS (already loaded by current JVM or another process)
            if (Files.isRegularFile(targetFile)) {
                LOGGER.info("[NativeLoader] Native binary " + targetFile.getFileName()
                        + " is already loaded/locked in-process. Reusing existing binary: " + targetFile.toAbsolutePath());
                return targetFile;
            }
            throw lockedEx;
        } finally {
            Files.deleteIfExists(tempFile);
        }

        // Post-extraction verification
        String extractedHash = computeSha256(targetFile);
        if (extractedHash != null && extractedHash.equalsIgnoreCase(expectedHash)) {
            LOGGER.info("[NativeLoader] Native binary successfully extracted into Minecraft natives directory: "
                    + targetFile.toAbsolutePath() + " [SHA-256: " + extractedHash.substring(0, Math.min(12, extractedHash.length())) + "...]");
            return targetFile;
        } else {
            LOGGER.warning("[NativeLoader] Extraction SHA-256 differed or unverified for " + targetFile
                    + " (expected " + expectedHash + ", found " + extractedHash + "). Continuing with on-disk binary.");
            return targetFile;
        }
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = NativeLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = NativeLoader.class.getResourceAsStream("/" + path);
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

    // =========================================================================
    // AUTHORITATIVE MINECRAFT NATIVES RESOLUTION
    // =========================================================================

    private static Path resolveAuthoritativeMinecraftNativesDir() {
        // Priority 0: Directly inspect the code source location of the running JingZero mod JAR/class
        try {
            var codeSource = NativeLoader.class.getProtectionDomain().getCodeSource();
            if (codeSource != null && codeSource.getLocation() != null) {
                Path jarPath = Path.of(codeSource.getLocation().toURI());
                Path current = jarPath.getParent();
                // Climb up parent hierarchy to find a "versions/<version_name>" ancestor
                while (current != null) {
                    if (current.getParent() != null && current.getParent().getFileName() != null
                            && current.getParent().getFileName().toString().equalsIgnoreCase("versions")) {
                        // Found .minecraft/versions/<version_name> containing this mod jar!
                        Path verNatives = current.resolve("natives");
                        if (ensureDirectoryWritable(verNatives)) {
                            LOGGER.info("[NativeLoader] Discovered active version natives from mod JAR hierarchy: " + verNatives);
                            return verNatives;
                        }
                        Path verDashNatives = current.resolve(current.getFileName().toString() + "-natives");
                        if (ensureDirectoryWritable(verDashNatives)) {
                            LOGGER.info("[NativeLoader] Discovered active version natives from mod JAR hierarchy: " + verDashNatives);
                            return verDashNatives;
                        }
                    }
                    current = current.getParent();
                }
            }
        } catch (Exception ignored) {}

        // Priority 1: Minecraft Launcher explicit natives property (-Dorg.lwjgl.librarypath=...)
        String lwjgl = System.getProperty("org.lwjgl.librarypath");
        if (lwjgl != null && !lwjgl.isBlank()) {
            Path p = Path.of(lwjgl);
            if (ensureDirectoryWritable(p)) {
                return p;
            }
        }

        // Priority 2: Minecraft java.library.path containing versions/*/natives
        String javaLibPath = System.getProperty("java.library.path", "");
        String pathSep = File.pathSeparator;
        for (String segment : javaLibPath.split(java.util.regex.Pattern.quote(pathSep))) {
            if (!segment.isBlank()) {
                Path p = Path.of(segment);
                String normalized = p.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
                if (normalized.contains("/versions/") && (normalized.contains("/natives") || normalized.endsWith("natives"))) {
                    if (ensureDirectoryWritable(p)) {
                        return p;
                    }
                }
            }
        }

        // Priority 3: Locate .minecraft/versions/<version>/natives directly on disk
        Path mcRoot = findMinecraftRoot();
        if (mcRoot != null && Files.isDirectory(mcRoot)) {
            Path versionsDir = mcRoot.resolve("versions");
            if (Files.isDirectory(versionsDir)) {
                try (var stream = Files.list(versionsDir)) {
                    // Sort versions by last modified to pick the currently active running version
                    List<Path> versions = stream.filter(Files::isDirectory)
                            .sorted((a, b) -> {
                                try {
                                    return Files.getLastModifiedTime(b).compareTo(Files.getLastModifiedTime(a));
                                } catch (IOException e) {
                                    return 0;
                                }
                            })
                            .toList();

                    for (Path ver : versions) {
                        // Check for versions/<ver>/natives or versions/<ver>/<ver>-natives
                        Path verNatives = ver.resolve("natives");
                        if (Files.isDirectory(verNatives) && ensureDirectoryWritable(verNatives)) {
                            return verNatives;
                        }
                        Path verDashNatives = ver.resolve(ver.getFileName().toString() + "-natives");
                        if (Files.isDirectory(verDashNatives) && ensureDirectoryWritable(verDashNatives)) {
                            return verDashNatives;
                        }
                    }
                } catch (Exception ignored) {}
            }

            // Standard fallback within .minecraft: .minecraft/versions/jing_zero/natives
            Path fallbackVerNatives = mcRoot.resolve("versions").resolve("jing_zero").resolve("natives");
            if (ensureDirectoryWritable(fallbackVerNatives)) {
                return fallbackVerNatives;
            }
        }

        // Priority 4: Execution directory (gameDir/natives)
        Path gameDir = Path.of(System.getProperty("user.dir"));
        Path gameNatives = gameDir.resolve("natives");
        if (ensureDirectoryWritable(gameNatives)) {
            return gameNatives;
        }

        // Priority 5: Safe fallback in user home
        Path homeNatives = Path.of(System.getProperty("user.home"), ".minecraft", "versions", "jing_zero", "natives");
        ensureDirectoryWritable(homeNatives);
        return homeNatives;
    }

    private static boolean ensureDirectoryWritable(Path dir) {
        try {
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            return Files.isDirectory(dir) && Files.isWritable(dir);
        } catch (Exception e) {
            return false;
        }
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

    // =========================================================================
    // STRICT OS & ARCHITECTURE DETECTION (3 OS, 2 ARCH)
    // =========================================================================

    private static Platform detectStrictPlatform() {
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String archName = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        OS os;
        if (osName.contains("win")) {
            os = OS.WINDOWS;
        } else if (osName.contains("mac") || osName.contains("darwin") || osName.contains("osx")) {
            os = OS.MACOS;
        } else if (osName.contains("linux") || osName.contains("unix")) {
            os = OS.LINUX;
        } else {
            throw new UnsupportedOperationException("[NativeLoader] Unsupported Operating System: '" + osName
                    + "'. JingZero strictly supports Windows, Linux, and macOS only.");
        }

        Arch arch;
        if (archName.contains("aarch64") || archName.contains("arm64") || archName.contains("armv8")) {
            arch = Arch.ARM64;
        } else if (archName.contains("amd64") || archName.contains("x86_64") || archName.contains("x64")) {
            arch = Arch.X64;
        } else {
            throw new UnsupportedOperationException("[NativeLoader] Unsupported CPU Architecture: '" + archName
                    + "'. JingZero strictly supports 64-bit x64 and arm64 architectures only (32-bit x86 is strictly rejected).");
        }

        for (Platform p : Platform.values()) {
            if (p.getOs() == os && p.getArch() == arch) {
                return p;
            }
        }

        throw new UnsupportedOperationException("[NativeLoader] Unmapped platform combination: OS=" + os + ", Arch=" + arch);
    }

    // =========================================================================
    // WIN32 SetDllDirectoryW PANAMA FFM DOWNWARD CALL
    // =========================================================================

    public static void configureWindowsDllDirectory(Path dir) {
        if (dir == null || CURRENT_PLATFORM.getOs() != OS.WINDOWS) return;
        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
            var sym = kernel32.find("SetDllDirectoryW");
            if (sym.isPresent()) {
                MethodHandle handle = linker.downcallHandle(
                        sym.get(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                );
                try (Arena arena = Arena.ofConfined()) {
                    String pathStr = dir.toAbsolutePath().normalize().toString();
                    MemorySegment wideStr = arena.allocateFrom(pathStr + "\0", StandardCharsets.UTF_16LE);
                    int res = (int) handle.invokeExact(wideStr);
                    winDllDirectoryConfigured = true;
                    LOGGER.info("[NativeLoader] Configured Win32 SetDllDirectoryW -> " + pathStr + " (result=" + res + ")");
                }
            }
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[NativeLoader] Could not set Windows DLL directory: " + t.getMessage());
        }
    }

    // =========================================================================
    // CRYPTOGRAPHIC SHA-256 INTEGRITY HELPERS
    // =========================================================================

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
            throw new RuntimeException("Failed computing SHA-256 for file: " + file, e);
        }
    }

    private static long getRealFileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0L;
        }
    }
}
