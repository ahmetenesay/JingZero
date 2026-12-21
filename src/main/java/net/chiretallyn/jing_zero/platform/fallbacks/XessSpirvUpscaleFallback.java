package net.chiretallyn.jing_zero.platform.fallbacks;

import net.chiretallyn.jing_zero.platform.FallbackLadder;
import net.chiretallyn.jing_zero.platform.annotations.FallbackProvider;

/**
 * Cross-platform Vulkan SPIR-V upscaling fallback backing Intel XeSS on non-Windows x64 hosts.
 */
@FallbackProvider(
        capability = "xess",
        tier = FallbackLadder.TIER_VECTOR_OR_SHADER,
        backendName = "SPIR-V-Upscale",
        reason = "Shipped Intel XeSS SDK binaries are Windows x64-only; degrades to cross-vendor Vulkan SPIR-V upscaler/CAS"
)
public final class XessSpirvUpscaleFallback {
    private XessSpirvUpscaleFallback() {
    }
}
