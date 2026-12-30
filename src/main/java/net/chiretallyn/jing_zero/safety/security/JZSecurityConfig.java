package net.chiretallyn.jing_zero.safety.security;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

import net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig;

import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persistent configuration and trusted-hash allowlist for JingZero's AMSI &amp; Multi-Vector Security Shield.
 * Stored in {@code config/jing_zero_security.properties}.
 */
public final class JZSecurityConfig {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-SecurityConfig");
    private static final JZSecurityConfig INSTANCE = new JZSecurityConfig();

    private static final List<String> TRUSTED_CLASS_PREFIXES = List.of(
            "java/", "javax/", "jdk/", "sun/", "com/sun/",
            "net/chiretallyn/", "net/minecraft/", "com/mojang/",
            "net/minecraftforge/", "cpw/mods/", "org/lwjgl/",
            "org/spongepowered/", "org/slf4j/", "org/apache/logging/log4j/",
            "com/google/gson/", "com/google/common/", "io/netty/",
            "it/unimi/dsi/fastutil/", "org/joml/",
            "net/caffeinemc/", "malte0811/", "me/steinborn/", "ca/spottedleaf/"
    );

    private static final Set<String> TRUSTED_NATIVE_STEMS = Set.of(
            "amsi", "vulkan-1", "libvulkan", "lwjgl", "lwjgl_opengl", "lwjgl_stb", "lwjgl_tinyfd", "lwjgl_remotery",
            "jemalloc", "glfw", "openal", "tbb12", "tbbmalloc", "tbbbind", "tbbbind_2_0", "tbbbind_2_5",
            "mkl_rt", "mkl_core", "mkl_intel_thread", "mkl_avx2", "mkl_avx512", "mkl_def", "libiomp5md",
            "embree4", "openvkl", "openimagedenoise", "skia", "skia_java_bridge", "miniaudio", "ktx",
            "nvngx_dlss", "nvngx_dlssd", "libxess", "jz_jvm_manipulator", "zstd", "libzstd",
            "java", "nio", "net", "zip", "verify", "jimage", "management", "management_ext", "prefs", "instrument"
    );
    private final Set<String> whitelistedSha256 = ConcurrentHashMap.newKeySet();
    private final Path configFile;
    private volatile boolean amsiEnabled = true;
    private volatile boolean modBytecodeScanEnabled = true;
    private volatile boolean nativeExtractionGuardEnabled = true;
    private volatile boolean serverThreatShieldEnabled = true;
    private volatile boolean libraryCveAuditEnabled = true;
    private volatile boolean strictAutoBlockAmsiDetections = false;
    private volatile boolean allowLocalhostServerPacks = false;
    private volatile int maxServerPackUncompressedMb = 256;
    private volatile int maxCustomPayloadKb = 8192;
    private volatile int maxNbtDepth = 512;
    private volatile int maxNbtTotalNodes = 2_000_000;

    private JZSecurityConfig() {
        this.configFile = resolveConfigDir().resolve("jing_zero_security.properties");
        load();
    }

    public static JZSecurityConfig getInstance() {
        return INSTANCE;
    }

    public static Path resolveGameDir() {
        try {
            Path fmlDir = net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get();
            if (fmlDir != null) {
                return fmlDir;
            }
        } catch (Throwable ignored) {
        }
        return Path.of(".").toAbsolutePath().normalize();
    }

    public static Path resolveConfigDir() {
        try {
            Path fmlCfg = net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get();
            if (fmlCfg != null) {
                return fmlCfg;
            }
        } catch (Throwable ignored) {
        }
        return resolveGameDir().resolve("config");
    }

    public static Path resolveQuarantineRoot() {
        return resolveGameDir().resolve("jingzero_security_quarantine");
    }

    private static int clampInt(String raw, int def, int min, int max) {
        if (raw == null || raw.isBlank()) return def;
        try {
            int v = Integer.parseInt(raw.trim());
            return Math.max(min, Math.min(max, v));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static boolean isTrustedClassInternalName(String internalName) {
        if (internalName == null || internalName.isEmpty()) return false;
        for (String prefix : TRUSTED_CLASS_PREFIXES) {
            if (internalName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isTrustedNativeLibraryFile(Path libPath) {
        if (libPath == null) return false;
        Path norm = libPath.toAbsolutePath().normalize();
        String fullLower = norm.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        String javaHome = System.getProperty("java.home", "").replace('\\', '/').toLowerCase(Locale.ROOT);
        if (!javaHome.isEmpty() && fullLower.startsWith(javaHome)) {
            return true;
        }
        String sysRoot = System.getenv("SystemRoot");
        if (sysRoot != null && !sysRoot.isBlank()) {
            String sysLower = Path.of(sysRoot).toAbsolutePath().normalize().toString().replace('\\', '/').toLowerCase(Locale.ROOT);
            if (fullLower.startsWith(sysLower + "/system32/") || fullLower.startsWith(sysLower + "/syswow64/")) {
                return true;
            }
        }
        String fileName = norm.getFileName() != null ? norm.getFileName().toString().toLowerCase(Locale.ROOT) : "";
        String stem = stripNativeAffixes(fileName);
        if (TRUSTED_NATIVE_STEMS.contains(stem)) {
            // Only auto-trust known engine stems when loaded from JingZero/LWJGL/JDK/cache directories, NOT Downloads
            return !fullLower.contains("/downloads/");
        }
        return false;
    }

    private static String stripNativeAffixes(String fileName) {
        String s = fileName;
        if (s.startsWith("lib") && (s.endsWith(".so") || s.endsWith(".dylib"))) {
            s = s.substring(3);
        }
        int dot = s.indexOf('.');
        if (dot > 0) {
            s = s.substring(0, dot);
        }
        // Strip platform suffixes like -windows-x64 or -linux-arm64
        for (String plat : new String[]{"-windows-x64", "-windows-arm64", "-linux-x64", "-linux-arm64", "-macos-x64", "-macos-arm64"}) {
            if (s.endsWith(plat)) {
                s = s.substring(0, s.length() - plat.length());
                break;
            }
        }
        return s;
    }

    public synchronized void load() {
        java.util.Map<String, String> entries = JZUnifiedXmlConfig.readSectionWithLegacyFallback("security", configFile);
        if (entries.isEmpty()) {
            save();
            return;
        }
        Properties props = JZUnifiedXmlConfig.toProperties(entries);
        try {
            amsiEnabled = Boolean.parseBoolean(props.getProperty("amsiEnabled", "true"));
            modBytecodeScanEnabled = Boolean.parseBoolean(props.getProperty("modBytecodeScanEnabled", "true"));
            nativeExtractionGuardEnabled = Boolean.parseBoolean(props.getProperty("nativeExtractionGuardEnabled", "true"));
            serverThreatShieldEnabled = Boolean.parseBoolean(props.getProperty("serverThreatShieldEnabled", "true"));
            libraryCveAuditEnabled = Boolean.parseBoolean(props.getProperty("libraryCveAuditEnabled", "true"));
            strictAutoBlockAmsiDetections = Boolean.parseBoolean(props.getProperty("strictAutoBlockAmsiDetections", "false"));
            allowLocalhostServerPacks = Boolean.parseBoolean(props.getProperty("allowLocalhostServerPacks", "false"));
            maxServerPackUncompressedMb = clampInt(props.getProperty("maxServerPackUncompressedMb"), 256, 16, 2048);
            maxCustomPayloadKb = clampInt(props.getProperty("maxCustomPayloadKb"), 8192, 256, 65536);
            maxNbtDepth = clampInt(props.getProperty("maxNbtDepth"), 512, 64, 2048);
            maxNbtTotalNodes = clampInt(props.getProperty("maxNbtTotalNodes"), 2_000_000, 50_000, 20_000_000);

            whitelistedSha256.clear();
            String rawHashes = props.getProperty("whitelistedSha256", "");
            if (!rawHashes.isBlank()) {
                for (String token : rawHashes.split(",")) {
                    String h = token.trim().toLowerCase(Locale.ROOT);
                    if (h.length() == 64) {
                        whitelistedSha256.add(h);
                    }
                }
            }
        } catch (RuntimeException e) {
            LOGGER.warn("[SecurityConfig] Failed loading <security> from {}: {}", JZUnifiedXmlConfig.getConfigPath(), e.getMessage());
        }
    }

    public synchronized void save() {
        try {
            Properties props = new Properties();
            props.setProperty("amsiEnabled", Boolean.toString(amsiEnabled));
            props.setProperty("modBytecodeScanEnabled", Boolean.toString(modBytecodeScanEnabled));
            props.setProperty("nativeExtractionGuardEnabled", Boolean.toString(nativeExtractionGuardEnabled));
            props.setProperty("serverThreatShieldEnabled", Boolean.toString(serverThreatShieldEnabled));
            props.setProperty("libraryCveAuditEnabled", Boolean.toString(libraryCveAuditEnabled));
            props.setProperty("strictAutoBlockAmsiDetections", Boolean.toString(strictAutoBlockAmsiDetections));
            props.setProperty("allowLocalhostServerPacks", Boolean.toString(allowLocalhostServerPacks));
            props.setProperty("maxServerPackUncompressedMb", Integer.toString(maxServerPackUncompressedMb));
            props.setProperty("maxCustomPayloadKb", Integer.toString(maxCustomPayloadKb));
            props.setProperty("maxNbtDepth", Integer.toString(maxNbtDepth));
            props.setProperty("maxNbtTotalNodes", Integer.toString(maxNbtTotalNodes));
            Set<String> sorted = new LinkedHashSet<>(whitelistedSha256);
            props.setProperty("whitelistedSha256", String.join(",", sorted));
            JZUnifiedXmlConfig.writeSection("security", JZUnifiedXmlConfig.fromProperties(props));
        } catch (RuntimeException e) {
            LOGGER.warn("[SecurityConfig] Failed saving <security> to {}: {}", JZUnifiedXmlConfig.getConfigPath(), e.getMessage());
        }
    }

    public boolean isAmsiEnabled() {
        return amsiEnabled;
    }

    public boolean isModBytecodeScanEnabled() {
        return modBytecodeScanEnabled;
    }

    public boolean isNativeExtractionGuardEnabled() {
        return nativeExtractionGuardEnabled;
    }

    public boolean isServerThreatShieldEnabled() {
        return serverThreatShieldEnabled;
    }

    public boolean isLibraryCveAuditEnabled() {
        return libraryCveAuditEnabled;
    }

    public boolean isStrictAutoBlockAmsiDetections() {
        return strictAutoBlockAmsiDetections;
    }

    public boolean isAllowLocalhostServerPacks() {
        return allowLocalhostServerPacks;
    }

    public int getMaxServerPackUncompressedMb() {
        return maxServerPackUncompressedMb;
    }

    public int getMaxCustomPayloadKb() {
        return maxCustomPayloadKb;
    }

    public int getMaxNbtDepth() {
        return maxNbtDepth;
    }

    public int getMaxNbtTotalNodes() {
        return maxNbtTotalNodes;
    }

    public boolean isSha256Whitelisted(String sha256) {
        if (sha256 == null || sha256.isBlank()) return false;
        return whitelistedSha256.contains(sha256.trim().toLowerCase(Locale.ROOT));
    }

    public void addWhitelistedSha256(String sha256) {
        if (sha256 != null && sha256.trim().length() == 64) {
            whitelistedSha256.add(sha256.trim().toLowerCase(Locale.ROOT));
            save();
        }
    }

    public Set<String> getWhitelistedSha256() {
        return Collections.unmodifiableSet(whitelistedSha256);
    }

    public void clearWhitelistedSha256() {
        whitelistedSha256.clear();
        save();
    }

    public void setAmsiEnabled(boolean v) {
        this.amsiEnabled = v;
    }

    public void setModBytecodeScanEnabled(boolean v) {
        this.modBytecodeScanEnabled = v;
    }

    public void setNativeExtractionGuardEnabled(boolean v) {
        this.nativeExtractionGuardEnabled = v;
    }

    public void setServerThreatShieldEnabled(boolean v) {
        this.serverThreatShieldEnabled = v;
    }

    public void setLibraryCveAuditEnabled(boolean v) {
        this.libraryCveAuditEnabled = v;
    }

    public void setStrictAutoBlockAmsiDetections(boolean v) {
        this.strictAutoBlockAmsiDetections = v;
    }

    public void setAllowLocalhostServerPacks(boolean v) {
        this.allowLocalhostServerPacks = v;
    }

    public void setMaxServerPackUncompressedMb(int v) {
        this.maxServerPackUncompressedMb = Math.max(16, Math.min(2048, v));
    }

    public void setMaxCustomPayloadKb(int v) {
        this.maxCustomPayloadKb = Math.max(256, Math.min(65536, v));
    }

    public void setMaxNbtDepth(int v) {
        this.maxNbtDepth = Math.max(64, Math.min(2048, v));
    }

    public void setMaxNbtTotalNodes(int v) {
        this.maxNbtTotalNodes = Math.max(50_000, Math.min(20_000_000, v));
    }

    public Snapshot snapshot() {
        return new Snapshot(
                amsiEnabled, modBytecodeScanEnabled, nativeExtractionGuardEnabled,
                serverThreatShieldEnabled, libraryCveAuditEnabled, strictAutoBlockAmsiDetections,
                allowLocalhostServerPacks, maxServerPackUncompressedMb, maxCustomPayloadKb,
                maxNbtDepth, maxNbtTotalNodes);
    }

    public void restoreSnapshot(Snapshot s) {
        if (s == null) return;
        this.amsiEnabled = s.amsiEnabled();
        this.modBytecodeScanEnabled = s.modBytecodeScanEnabled();
        this.nativeExtractionGuardEnabled = s.nativeExtractionGuardEnabled();
        this.serverThreatShieldEnabled = s.serverThreatShieldEnabled();
        this.libraryCveAuditEnabled = s.libraryCveAuditEnabled();
        this.strictAutoBlockAmsiDetections = s.strictAutoBlockAmsiDetections();
        this.allowLocalhostServerPacks = s.allowLocalhostServerPacks();
        this.maxServerPackUncompressedMb = s.maxServerPackUncompressedMb();
        this.maxCustomPayloadKb = s.maxCustomPayloadKb();
        this.maxNbtDepth = s.maxNbtDepth();
        this.maxNbtTotalNodes = s.maxNbtTotalNodes();
    }

    public record Snapshot(
            boolean amsiEnabled,
            boolean modBytecodeScanEnabled,
            boolean nativeExtractionGuardEnabled,
            boolean serverThreatShieldEnabled,
            boolean libraryCveAuditEnabled,
            boolean strictAutoBlockAmsiDetections,
            boolean allowLocalhostServerPacks,
            int maxServerPackUncompressedMb,
            int maxCustomPayloadKb,
            int maxNbtDepth,
            int maxNbtTotalNodes) {
    }
}
