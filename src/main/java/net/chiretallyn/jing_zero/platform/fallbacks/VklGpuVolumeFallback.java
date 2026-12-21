package net.chiretallyn.jing_zero.platform.fallbacks;

import net.chiretallyn.jing_zero.platform.FallbackLadder;
import net.chiretallyn.jing_zero.platform.annotations.FallbackProvider;

/**
 * Cross-platform GPU 3D volume / analytic exponential fog fallback backing Intel OpenVKL 2.0 on platforms
 * without shipped OpenVKL binaries (e.g. {@code windows-arm64}).
 */
@FallbackProvider(
        capability = "vkl",
        tier = FallbackLadder.TIER_VECTOR_OR_SHADER,
        backendName = "GPU-3D-Volume",
        reason = "Fallback to GPU procedural 3D volumetric fog/clouds when OpenVKL 2.0 is unavailable"
)
public final class VklGpuVolumeFallback {
    private VklGpuVolumeFallback() {
    }
}
