package net.chiretallyn.jing_zero.platform.fallbacks;

import net.chiretallyn.jing_zero.platform.FallbackLadder;
import net.chiretallyn.jing_zero.platform.annotations.FallbackProvider;

/**
 * Cross-platform Vulkan SPIR-V upscaling fallback backing NVIDIA DLSS on non-Windows/non-RTX hosts.
 */
@FallbackProvider(
        capability = "dlss",
        tier = FallbackLadder.TIER_VECTOR_OR_SHADER,
        backendName = "SPIR-V-Upscale",
        reason = "NVIDIA Streamline/DLSS is Windows x64 RTX-only; degrades to cross-vendor Vulkan SPIR-V upscaler/CAS"
)
public final class DlssSpirvUpscaleFallback {
    private DlssSpirvUpscaleFallback() {
    }
}
