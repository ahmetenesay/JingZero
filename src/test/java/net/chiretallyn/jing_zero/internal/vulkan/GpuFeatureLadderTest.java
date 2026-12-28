package net.chiretallyn.jing_zero.internal.vulkan;

import net.chiretallyn.jing_zero.vulkan.GpuFeatureLadder;
import net.chiretallyn.jing_zero.vulkan.GpuFeatureLadder.GpuArchitecture;
import net.chiretallyn.jing_zero.vulkan.GpuFeatureLadder.Tier;

/**
 * Standalone verification suite for {@link GpuFeatureLadder} silicon architecture classification
 * and 3-mode user policy resolution (AUTO_HARDWARE, ALLOW_EMULATION, FORCE_OFF).
 */
public final class GpuFeatureLadderTest {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAILED: " + msg);
        }
        passed++;
    }

    static void main(String[] args) {
        GpuFeatureLadder ladder = GpuFeatureLadder.getInstance();

        // 1. NVIDIA RTX 3060 (Ampere): driver advertises OMM + SER, but silicon lacks native units
        ladder.evaluate(
                0x10DE, 0x2504, "NVIDIA GeForce RTX 3060",
                true, true, true, true,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE
        );
        check(ladder.getArchitecture() == GpuArchitecture.NVIDIA_AMPERE, "RTX 3060 detected as NVIDIA_AMPERE");
        check(ladder.getOmmTier() == Tier.DRIVER_EMULATED, "RTX 3060 OMM tier is DRIVER_EMULATED");
        check(ladder.getSerTier() == Tier.DRIVER_EMULATED, "RTX 3060 SER tier is DRIVER_EMULATED");
        check(ladder.getMeshShaderTier() == Tier.HARDWARE_NATIVE, "RTX 3060 MeshShader tier is HARDWARE_NATIVE");
        check(!ladder.isOmmActive(), "RTX 3060 AUTO_HARDWARE skips slow OMM emulation");
        check(!ladder.isSerActive(), "RTX 3060 AUTO_HARDWARE skips slow SER emulation");
        check(ladder.isMeshShaderActive(), "RTX 3060 AUTO_HARDWARE enables native MeshShader");

        // 2. Explicit ALLOW_EMULATION opt-in on Ampere RTX 3060
        ladder.evaluate(
                0x10DE, 0x2504, "NVIDIA GeForce RTX 3060",
                true, true, true, true,
                GpuFeatureLadder.POLICY_ALLOW_EMULATION,
                GpuFeatureLadder.POLICY_ALLOW_EMULATION,
                GpuFeatureLadder.POLICY_FORCE_OFF
        );
        check(ladder.isOmmActive(), "RTX 3060 ALLOW_EMULATION enables OMM");
        check(ladder.isSerActive(), "RTX 3060 ALLOW_EMULATION enables SER");
        check(!ladder.isMeshShaderActive(), "RTX 3060 FORCE_OFF disables MeshShader");

        // 3. NVIDIA Ada (RTX 4090) & Blackwell (RTX 5090): native silicon for OMM, SER, MeshShader
        ladder.evaluate(
                0x10DE, 0x2684, "NVIDIA GeForce RTX 4090",
                true, true, true, true,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE
        );
        check(ladder.getArchitecture() == GpuArchitecture.NVIDIA_ADA, "RTX 4090 detected as NVIDIA_ADA");
        check(ladder.getOmmTier() == Tier.HARDWARE_NATIVE && ladder.isOmmActive(), "RTX 4090 OMM HARDWARE_NATIVE active");
        check(ladder.getSerTier() == Tier.HARDWARE_NATIVE && ladder.isSerActive(), "RTX 4090 SER HARDWARE_NATIVE active");

        ladder.evaluate(
                0x10DE, 0x2B85, "NVIDIA GeForce RTX 5090",
                true, true, true, true,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE,
                GpuFeatureLadder.POLICY_AUTO_HARDWARE
        );
        check(ladder.getArchitecture() == GpuArchitecture.NVIDIA_BLACKWELL, "RTX 5090 detected as NVIDIA_BLACKWELL");
        check(ladder.isOmmActive() && ladder.isSerActive() && ladder.isMeshShaderActive(), "RTX 5090 all native active");

        // 4. AMD RDNA 3 vs RDNA 4 & Intel Alchemist vs Battlemage
        check(GpuFeatureLadder.detectArchitecture(0x1002, 0x744C, "AMD Radeon RX 7900 XTX") == GpuArchitecture.AMD_RDNA3,
                "RX 7900 XTX -> AMD_RDNA3");
        check(!GpuArchitecture.AMD_RDNA3.nativeOmm && GpuArchitecture.AMD_RDNA4.nativeOmm,
                "RDNA4 has native OMM, RDNA3 does not");
        check(GpuFeatureLadder.detectArchitecture(0x8086, 0xE20B, "Intel Arc B580 Graphics") == GpuArchitecture.INTEL_BATTLEMAGE,
                "Arc B580 -> INTEL_BATTLEMAGE");
        check(GpuArchitecture.INTEL_BATTLEMAGE.nativeOmm && !GpuArchitecture.INTEL_ALCHEMIST.nativeOmm,
                "Battlemage has native OMM, Alchemist does not");

        // 5. Driver unsupported -> always inactive even under ALLOW_EMULATION
        check(!GpuFeatureLadder.resolvePolicy(Tier.UNSUPPORTED, GpuFeatureLadder.POLICY_ALLOW_EMULATION),
                "UNSUPPORTED never activates even with ALLOW_EMULATION");

        System.out.println("[GpuFeatureLadderTest] ALL " + passed + " CHECKS PASSED.");
    }
}
