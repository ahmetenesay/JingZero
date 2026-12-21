package net.chiretallyn.jing_zero.platform.fallbacks;

import net.chiretallyn.jing_zero.platform.FallbackLadder;
import net.chiretallyn.jing_zero.platform.annotations.FallbackProvider;

/**
 * Cross-platform GPU A-SVGF compute denoiser fallback backing Intel OIDN on platforms lacking OIDN binaries
 * (e.g. {@code windows-arm64}) or unsupported GPU backends.
 */
@FallbackProvider(
        capability = "oidn",
        tier = FallbackLadder.TIER_VECTOR_OR_SHADER,
        backendName = "GPU-A-SVGF",
        reason = "Fallback to JingZero's built-in Vulkan SPIR-V A-SVGF denoiser"
)
public final class OidnGpuAsvgfFallback {
    private OidnGpuAsvgfFallback() {
    }
}
