package net.chiretallyn.jing_zero.platform;

import net.chiretallyn.jing_zero.NativeLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * <h1>FallbackLadder</h1>
 * Centralized, crash-free Cross-Platform Capability Resolution Ladder (Tier 0 &rarr; Tier 3).
 * <p>
 * Evaluates ordered candidate backends from fastest native accelerator (Tier 0) down to universal
 * JDK 25 Vector API / SPIR-V compute (Tier 2) and safe scalar/no-op (Tier 3), recording the exact
 * active tier and reason for F3 diagnostics and startup capability matrix logs.
 */
public final class FallbackLadder {

    public static final int TIER_NATIVE_OPTIMAL = 0;
    public static final int TIER_NATIVE_ALT = 1;
    public static final int TIER_VECTOR_OR_SHADER = 2;
    public static final int TIER_SAFE_SCALAR_OR_NOOP = 3;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-FallbackLadder");
    private static final Map<String, Resolution> REGISTRY = new ConcurrentHashMap<>();

    private FallbackLadder() {
    }

    /**
     * Resolves the highest-priority (lowest tier number) working candidate for {@code capabilityId}.
     * Never throws on unsupported OS/Arch/driver failures; always degrades deterministically.
     */
    public static Resolution resolve(String capabilityId, List<Candidate> candidates) {
        String id = capabilityId.trim().toLowerCase(Locale.ROOT);
        boolean forcedFallback = PlatformConstants.isForcedFallback(id);

        List<Candidate> ordered = candidates.stream()
                .sorted(Comparator.comparingInt(Candidate::tier))
                .toList();

        StringBuilder skipReasons = new StringBuilder();
        for (Candidate c : ordered) {
            if (forcedFallback && c.tier() == TIER_NATIVE_OPTIMAL) {
                appendReason(skipReasons, c.backendName() + ": forced fallback");
                continue;
            }
            if (!c.platformAllowed()) {
                appendReason(skipReasons, c.backendName() + ": unsupported on " + PlatformConstants.HOST_PLATFORM.getId());
                continue;
            }
            try {
                if (c.initializer() != null && c.initializer().getAsBoolean()) {
                    boolean fallback = (c.tier() > TIER_NATIVE_OPTIMAL);
                    String detail = fallback && !skipReasons.isEmpty()
                            ? c.description() + " (after: " + skipReasons + ")"
                            : c.description();
                    Resolution res = new Resolution(id, c.tier(), c.backendName(), fallback, detail);
                    REGISTRY.put(id, res);
                    return res;
                }
                appendReason(skipReasons, c.backendName() + ": init returned false");
            } catch (Throwable t) {
                appendReason(skipReasons, c.backendName() + ": " + t.getClass().getSimpleName()
                        + (t.getMessage() != null ? "(" + t.getMessage() + ")" : ""));
            }
        }

        Resolution failSafe = new Resolution(
                id, TIER_SAFE_SCALAR_OR_NOOP, "No-Op", true,
                "All tiers unavailable (" + skipReasons + ")");
        REGISTRY.put(id, failSafe);
        return failSafe;
    }

    public static Resolution resolveSingle(String capabilityId,
                                           String optimalName,
                                           boolean platformAllowed,
                                           BooleanSupplier optimalInit,
                                           String optimalDesc,
                                           int fallbackTier,
                                           String fallbackName,
                                           String fallbackDesc) {
        return resolve(capabilityId, List.of(
                Candidate.of(TIER_NATIVE_OPTIMAL, optimalName, platformAllowed, optimalInit, optimalDesc),
                Candidate.fallback(fallbackTier, fallbackName, fallbackDesc)
        ));
    }

    /**
     * Pure deterministic tier selector for headless cross-platform matrix tests.
     */
    public static String selectExpectedBackend(String capabilityId, NativeLoader.Platform platform) {
        if (capabilityId == null || platform == null) return "No-Op";
        return switch (capabilityId.trim().toLowerCase(Locale.ROOT)) {
            case "mkl" -> (platform.getArch() == NativeLoader.Arch.X64) ? "oneMKL" : "JDK25-VectorAPI";
            case "dlss" -> (platform == NativeLoader.Platform.WINDOWS_X64) ? "NVIDIA-DLSS" : "SPIR-V-Upscale";
            case "xess" -> (platform == NativeLoader.Platform.WINDOWS_X64) ? "Intel-XeSS" : "SPIR-V-Upscale";
            case "oidn" -> (platform == NativeLoader.Platform.WINDOWS_ARM64) ? "GPU-A-SVGF" : "OIDN";
            case "embree" -> (platform == NativeLoader.Platform.WINDOWS_ARM64) ? "Java-BVH-VectorAPI" : "Embree4";
            case "vkl" -> (platform == NativeLoader.Platform.WINDOWS_ARM64) ? "GPU-3D-Volume" : "OpenVKL2";
            default -> "Native";
        };
    }

    public static Resolution getResolution(String capabilityId) {
        if (capabilityId == null) return null;
        return REGISTRY.get(capabilityId.trim().toLowerCase(Locale.ROOT));
    }

    public static Collection<Resolution> getAllResolutions() {
        return List.copyOf(REGISTRY.values());
    }

    public static void logCapabilityMatrix() {
        LOGGER.info("[FallbackLadder] ==================== PLATFORM CAPABILITY MATRIX ({}) ====================",
                PlatformConstants.HOST_PLATFORM.getId());
        REGISTRY.values().stream()
                .sorted(Comparator.comparing(Resolution::capabilityId))
                .forEach(r -> LOGGER.info("[FallbackLadder]   {} => {} {}",
                        String.format(Locale.ROOT, "%-10s", r.capabilityId().toUpperCase(Locale.ROOT)),
                        r.badge(),
                        r.detail()));
        LOGGER.info("[FallbackLadder] =================================================================================");
    }

    private static void appendReason(StringBuilder sb, String part) {
        if (!sb.isEmpty()) sb.append("; ");
        sb.append(part);
    }

    public record Candidate(
            int tier,
            String backendName,
            boolean platformAllowed,
            BooleanSupplier initializer,
            String description
    ) {
        public static Candidate of(int tier, String backendName, boolean platformAllowed,
                                   BooleanSupplier initializer, String description) {
            return new Candidate(tier, backendName, platformAllowed, initializer, description);
        }

        public static Candidate fallback(int tier, String backendName, String description) {
            return new Candidate(tier, backendName, true, () -> true, description);
        }
    }

    public record Resolution(
            String capabilityId,
            int activeTier,
            String backendName,
            boolean isFallback,
            String detail
    ) {
        public String badge() {
            return "[T" + activeTier + ": " + backendName + "]";
        }
    }
}
