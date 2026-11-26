package net.chiretallyn.advisor;

import net.chiretallyn.jing_zero.NativeLoader;

import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;
import java.util.Locale;

/**
 * High-performance, cross-platform native library loader for Intel Advisor (Annotations &amp; ITT API) bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 * <p>
 * Controlled by JVM system properties with zero runtime overhead when disabled ({@link #ENABLED} is a static final constant):
 * <ul>
 *   <li>Module-specific overrides: {@code -Djingzero.advisor.enabled=true|false}, {@code -Djingzero.advisor=true|false}, {@code -Djz.advisor.enabled=true|false}, {@code -Djz.advisor=true|false}</li>
 *   <li>Global profiling toggle: {@code -Djz.profile=true|all|advisor,...|all,-advisor} or {@code -Djingzero.profile=...}</li>
 * </ul>
 * Disabled by default when no profiling JVM flag is set.
 */
public final class AdvisorLoader {

    public static final String MODULE_ID = "advisor";
    public static final String PROP_MODULE_ENABLED = "jingzero.advisor.enabled";
    public static final String PROP_MODULE_SHORT = "jingzero.advisor";
    public static final String PROP_MODULE_JZ_ENABLED = "jz.advisor.enabled";
    public static final String PROP_MODULE_JZ = "jz.advisor";
    public static final String PROP_PROFILE_JZ = "jz.profile";
    public static final String PROP_PROFILE_JZ_ENABLED = "jz.profile.enabled";
    public static final String PROP_PROFILE_JINGZERO = "jingzero.profile";
    public static final String PROP_PROFILE_JINGZERO_ENABLED = "jingzero.profile.enabled";

    /**
     * Compile/JIT-foldable activation flag resolved once at class initialization.
     */
    public static final boolean ENABLED = resolveEnabled();

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec(MODULE_ID)
            .primary("windows-x64", "advisor.dll", "ittnotify.dll")
            .primary("windows-arm64", "advisor.dll", "ittnotify.dll")
            .primary("linux-x64", "libadvisor.so", "libittnotify.so")
            .primary("linux-arm64", "libadvisor.so", "libittnotify.so")
            .primary("macos-x64", "libadvisor.dylib", "libittnotify.dylib")
            .primary("macos-arm64", "libadvisor.dylib", "libittnotify.dylib")
            .systemFallbacks("advisor", "ittnotify", "libittnotify");

    private static volatile boolean loaded = false;
    private static volatile NativeLoader.LoadResult loadResult = null;

    private AdvisorLoader() {
    }

    /**
     * Loads the Intel Advisor native runtime if enabled by JVM profiling flags.
     * Immediately returns with near-zero overhead when {@link #ENABLED} is {@code false}.
     */
    public static void load() {
        if (!ENABLED) return;
        forceLoad();
    }

    /**
     * Unconditionally loads the Intel Advisor native runtime via {@link NativeLoader}, bypassing {@link #ENABLED}.
     */
    public static synchronized void forceLoad() {
        if (loaded) return;
        loadResult = NativeLoader.load(SPEC);
        if (!loadResult.isSuccess()) {
            throw new UnsatisfiedLinkError(loadResult.getDetail());
        }
        loaded = true;
    }

    public static void ensureLoaded() {
        if (!ENABLED || loaded) return;
        load();
    }

    public static void initialize() {
        ensureLoaded();
    }

    public static boolean isEnabled() {
        return ENABLED;
    }

    public static boolean isActive() {
        return ENABLED && loaded;
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static boolean isAvailable() {
        if (!ENABLED) return false;
        try {
            ensureLoaded();
            return loaded;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Path getLoadedPath() {
        return loadResult != null ? loadResult.getLoadedPath() : null;
    }

    public static SymbolLookup getLookup() {
        return loadResult != null ? loadResult.getLookup() : SymbolLookup.loaderLookup();
    }

    public static NativeLoader.Platform getPlatform() {
        return NativeLoader.getCurrentPlatform();
    }

    public static boolean resolveEnabled() {
        String modProp = firstNonNullProperty(PROP_MODULE_ENABLED, PROP_MODULE_SHORT, PROP_MODULE_JZ_ENABLED, PROP_MODULE_JZ);
        String profileProp = firstNonNullProperty(PROP_PROFILE_JZ, PROP_PROFILE_JZ_ENABLED, PROP_PROFILE_JINGZERO, PROP_PROFILE_JINGZERO_ENABLED);
        return evaluateFlag(modProp, profileProp);
    }

    public static boolean evaluateFlag(String moduleOverride, String masterProfile) {
        if (moduleOverride != null) {
            return parseModuleToggle(moduleOverride);
        }
        if (masterProfile != null) {
            return parseMasterProfile(masterProfile, MODULE_ID);
        }
        return false;
    }

    private static String firstNonNullProperty(String... keys) {
        for (String key : keys) {
            String val = System.getProperty(key);
            if (val != null) return val;
        }
        return null;
    }

    private static boolean parseModuleToggle(String raw) {
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty()) return true;
        return switch (norm) {
            case "true", "1", "yes", "on", "enable", "enabled", "all" -> true;
            case "false", "0", "no", "off", "disable", "disabled", "none" -> false;
            default -> false;
        };
    }

    private static boolean parseMasterProfile(String raw, String moduleId) {
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.isEmpty()) return true;
        boolean matched = false;
        for (String token : norm.split("[,;|\\s]+")) {
            if (token.isEmpty()) continue;
            switch (token) {
                case "true", "1", "yes", "on", "all", "enable", "enabled", "*" -> matched = true;
                case "false", "0", "no", "off", "none", "disable", "disabled" -> matched = false;
                default -> {
                    if (token.equals(moduleId)) {
                        matched = true;
                    } else if (token.equals("-" + moduleId) || token.equals("!" + moduleId)) {
                        matched = false;
                    }
                }
            }
        }
        return matched;
    }
}
