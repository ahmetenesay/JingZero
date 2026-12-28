package net.chiretallyn.jing_zero.vulkan;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Locale;

/**
 * <h1>GpuFeatureLadder</h1>
 * Silicon-aware Hardware Feature Ladder that distinguishes genuine dedicated GPU hardware units
 * from driver-level software emulation.
 * <p>
 * Vulkan drivers routinely advertise extensions such as {@code VK_EXT_opacity_micromap} (OMM)
 * and {@code VK_NV_ray_tracing_invocation_reorder} (SER) on architectures that lack dedicated
 * hardware engines (e.g., NVIDIA Ampere RTX 30 series emulates both OMM and SER in software/shader
 * code, adding heavy traversal/register pressure instead of accelerating ray tracing).
 * <p>
 * This ladder evaluates each feature across three hardware tiers:
 * <ul>
 *   <li>{@link Tier#HARDWARE_NATIVE} — True dedicated silicon unit present AND Vulkan driver supports it.</li>
 *   <li>{@link Tier#DRIVER_EMULATED} — Vulkan driver exposes the extension, but the GPU silicon lacks
 *       the dedicated hardware unit (software/shader emulation).</li>
 *   <li>{@link Tier#UNSUPPORTED} — Neither silicon nor Vulkan driver supports the feature.</li>
 * </ul>
 * Each feature can be controlled by the user in Video Settings via a 3-mode policy:
 * <ul>
 *   <li>{@code 0 = AUTO_HARDWARE} — Enable ONLY on {@link Tier#HARDWARE_NATIVE}; automatically bypass
 *       slow software emulation on older silicon.</li>
 *   <li>{@code 1 = ALLOW_EMULATION} — Enable on {@link Tier#HARDWARE_NATIVE} OR {@link Tier#DRIVER_EMULATED}
 *       (explicit opt-in to driver emulation when hardware unit is absent).</li>
 *   <li>{@code 2 = FORCE_OFF} — Disabled unconditionally.</li>
 * </ul>
 */
public final class GpuFeatureLadder {

    public static final int POLICY_AUTO_HARDWARE = 0;
    public static final int POLICY_ALLOW_EMULATION = 1;
    public static final int POLICY_FORCE_OFF = 2;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-FeatureLadder");
    private static final GpuFeatureLadder INSTANCE = new GpuFeatureLadder();
    private volatile boolean probed = false;
    private volatile String deviceName = "Unknown GPU";
    private volatile int vendorId = 0;
    private volatile int deviceId = 0;
    private volatile GpuArchitecture architecture = GpuArchitecture.UNKNOWN;
    private volatile Tier ommTier = Tier.UNSUPPORTED;
    private volatile Tier serTier = Tier.UNSUPPORTED;
    private volatile Tier meshShaderTier = Tier.UNSUPPORTED;
    private volatile Tier hwrtTier = Tier.UNSUPPORTED;
    private volatile boolean ommActive = false;
    private volatile boolean serActive = false;
    private volatile boolean meshShaderActive = false;
    private volatile boolean hwrtActive = false;
    private GpuFeatureLadder() {
    }

    public static GpuFeatureLadder getInstance() {
        return INSTANCE;
    }

    /**
     * Classifies silicon architecture from Vulkan {@code vendorID}, {@code deviceID}, and {@code deviceName}.
     */
    public static GpuArchitecture detectArchitecture(int vendorId, int deviceId, String rawName) {
        String name = (rawName != null) ? rawName.toUpperCase(Locale.ROOT) : "";
        int dev = deviceId & 0xFFFF;

        if (vendorId == 0x10DE || name.contains("NVIDIA") || name.contains("GEFORCE") || name.contains("QUADRO")) {
            if (name.contains("RTX 50") || name.contains("RTX PRO 6000") || name.contains("B200")
                    || name.contains("BLACKWELL") || dev >= 0x2B00) {
                return GpuArchitecture.NVIDIA_BLACKWELL;
            }
            if (name.contains("RTX 40") || name.contains("L40") || name.contains("L4 ")
                    || name.contains("ADA") || (dev >= 0x2600 && dev < 0x2B00)) {
                return GpuArchitecture.NVIDIA_ADA;
            }
            if (name.contains("RTX 30") || name.contains("RTX A") || name.contains("A100")
                    || name.contains("A40") || name.contains("AMPERE") || (dev >= 0x2200 && dev < 0x2600)) {
                return GpuArchitecture.NVIDIA_AMPERE;
            }
            if (name.contains("RTX 20") || name.contains("GTX 16") || name.contains("TITAN RTX")
                    || name.contains("TURING") || (dev >= 0x1E00 && dev < 0x2200)) {
                return GpuArchitecture.NVIDIA_TURING;
            }
            return GpuArchitecture.NVIDIA_LEGACY;
        }

        if (vendorId == 0x1002 || name.contains("AMD") || name.contains("RADEON")) {
            if (name.contains("RX 90") || name.contains("NAVI 4") || name.contains("RDNA 4")
                    || (dev >= 0x7550 && dev <= 0x759F)) {
                return GpuArchitecture.AMD_RDNA4;
            }
            if (name.contains("RX 7") || name.contains("7900") || name.contains("7800") || name.contains("7700")
                    || name.contains("7600") || name.contains("RDNA 3") || (dev >= 0x7440 && dev < 0x7550)) {
                return GpuArchitecture.AMD_RDNA3;
            }
            if (name.contains("RX 6") || name.contains("6950") || name.contains("6900") || name.contains("6800")
                    || name.contains("6700") || name.contains("6600") || name.contains("RDNA 2")
                    || (dev >= 0x73A0 && dev < 0x7440)) {
                return GpuArchitecture.AMD_RDNA2;
            }
            return GpuArchitecture.AMD_LEGACY;
        }

        if (vendorId == 0x8086 || name.contains("INTEL") || name.contains("ARC")) {
            if (name.contains("B580") || name.contains("B570") || name.contains("BATTLEMAGE")
                    || name.contains("XE2") || name.contains("CELESTIAL") || (dev >= 0xE200 && dev <= 0xE2FF)) {
                return GpuArchitecture.INTEL_BATTLEMAGE;
            }
            if (name.contains("ARC") || name.contains("ALCHEMIST") || (dev >= 0x5690 && dev <= 0x56CF)) {
                return GpuArchitecture.INTEL_ALCHEMIST;
            }
            return GpuArchitecture.INTEL_LEGACY;
        }

        return GpuArchitecture.UNKNOWN;
    }

    public static Tier classifyTier(boolean driverExposed, boolean siliconNative) {
        if (!driverExposed) {
            return Tier.UNSUPPORTED;
        }
        return siliconNative ? Tier.HARDWARE_NATIVE : Tier.DRIVER_EMULATED;
    }

    public static boolean resolvePolicy(Tier tier, int policyMode) {
        if (tier == Tier.UNSUPPORTED || policyMode == POLICY_FORCE_OFF) {
            return false;
        }
        if (policyMode == POLICY_ALLOW_EMULATION) {
            return tier == Tier.HARDWARE_NATIVE || tier == Tier.DRIVER_EMULATED;
        }
        // Default: POLICY_AUTO_HARDWARE -> enable ONLY when dedicated silicon unit exists
        return tier == Tier.HARDWARE_NATIVE;
    }

    public static String policyLabel(int policy) {
        return switch (policy) {
            case POLICY_ALLOW_EMULATION -> "ALLOW_EMULATION";
            case POLICY_FORCE_OFF -> "FORCE_OFF";
            default -> "AUTO_HARDWARE";
        };
    }

    /**
     * Evaluates the full GPU Feature Ladder during Vulkan logical device creation, combining
     * physical silicon detection, Vulkan extension/feature query results, and user Video Settings policies.
     */
    public synchronized void evaluate(
            int vendorId,
            int deviceId,
            String deviceName,
            boolean driverHwrt,
            boolean driverMeshShader,
            boolean driverOmm,
            boolean driverSer,
            int ommPolicy,
            int serPolicy,
            int meshShaderPolicy) {
        this.vendorId = vendorId;
        this.deviceId = deviceId;
        this.deviceName = (deviceName != null) ? deviceName : "Unknown GPU";
        this.architecture = detectArchitecture(vendorId, deviceId, this.deviceName);

        this.hwrtTier = classifyTier(driverHwrt, architecture.nativeHwrt || driverHwrt);
        this.meshShaderTier = classifyTier(driverMeshShader, architecture.nativeMeshShader || driverMeshShader);
        this.ommTier = classifyTier(driverOmm, architecture.nativeOmm);
        this.serTier = classifyTier(driverSer, architecture.nativeSer);

        this.hwrtActive = (this.hwrtTier != Tier.UNSUPPORTED);
        this.meshShaderActive = resolvePolicy(this.meshShaderTier, meshShaderPolicy);
        this.ommActive = resolvePolicy(this.ommTier, ommPolicy);
        this.serActive = resolvePolicy(this.serTier, serPolicy);
        this.probed = true;

        LOGGER.info("======================================================================");
        LOGGER.info("[GpuFeatureLadder] GPU=\"{}\" (vendor=0x{}, device=0x{}) -> Arch={}",
                this.deviceName, Integer.toHexString(vendorId), Integer.toHexString(deviceId),
                architecture.displayName);
        LOGGER.info("[GpuFeatureLadder]   HWRT       : tier={} | active={}", hwrtTier, hwrtActive);
        LOGGER.info("[GpuFeatureLadder]   MeshShader : tier={} | policy={} | active={}",
                meshShaderTier, policyLabel(meshShaderPolicy), meshShaderActive);
        LOGGER.info("[GpuFeatureLadder]   OMM        : tier={} | policy={} | active={}",
                ommTier, policyLabel(ommPolicy), ommActive);
        LOGGER.info("[GpuFeatureLadder]   SER        : tier={} | policy={} | active={}",
                serTier, policyLabel(serPolicy), serActive);
        LOGGER.info("======================================================================");
    }

    public boolean isProbed() {
        return probed;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public int getVendorId() {
        return vendorId;
    }

    public int getDeviceId() {
        return deviceId;
    }

    public GpuArchitecture getArchitecture() {
        return architecture;
    }

    public Tier getOmmTier() {
        return ommTier;
    }

    public Tier getSerTier() {
        return serTier;
    }

    public Tier getMeshShaderTier() {
        return meshShaderTier;
    }

    public Tier getHwrtTier() {
        return hwrtTier;
    }

    public boolean isOmmActive() {
        return ommActive;
    }

    public boolean isSerActive() {
        return serActive;
    }

    public boolean isMeshShaderActive() {
        return meshShaderActive;
    }

    public boolean isHwrtActive() {
        return hwrtActive;
    }

    public enum Tier {
        HARDWARE_NATIVE("Donanım (Native)", "Hardware (Native)"),
        DRIVER_EMULATED("Sürücü Emülasyonu", "Driver Emulated"),
        UNSUPPORTED("Desteklenmiyor", "Unsupported");

        public final String labelTr;
        public final String labelEn;

        Tier(String labelTr, String labelEn) {
            this.labelTr = labelTr;
            this.labelEn = labelEn;
        }
    }

    public enum GpuArchitecture {
        NVIDIA_BLACKWELL("NVIDIA Blackwell (RTX 50)", true, true, true, true),
        NVIDIA_ADA("NVIDIA Ada Lovelace (RTX 40)", true, true, true, true),
        NVIDIA_AMPERE("NVIDIA Ampere (RTX 30)", true, true, false, false),
        NVIDIA_TURING("NVIDIA Turing (RTX 20 / GTX 16)", true, true, false, false),
        NVIDIA_LEGACY("NVIDIA Pre-Turing", false, false, false, false),
        AMD_RDNA4("AMD RDNA 4 (RX 9000)", true, true, true, false),
        AMD_RDNA3("AMD RDNA 3 (RX 7000)", true, true, false, false),
        AMD_RDNA2("AMD RDNA 2 (RX 6000)", true, true, false, false),
        AMD_LEGACY("AMD Pre-RDNA2", false, false, false, false),
        INTEL_BATTLEMAGE("Intel Arc Battlemage / Xe2+", true, true, true, true),
        INTEL_ALCHEMIST("Intel Arc Alchemist / Xe-HPG", true, true, false, true),
        INTEL_LEGACY("Intel Integrated / Pre-Arc", false, false, false, false),
        UNKNOWN("Generic Vulkan 1.4 GPU", false, false, false, false);

        public final String displayName;
        public final boolean nativeHwrt;
        public final boolean nativeMeshShader;
        public final boolean nativeOmm;
        public final boolean nativeSer;

        GpuArchitecture(String displayName, boolean nativeHwrt, boolean nativeMeshShader,
                        boolean nativeOmm, boolean nativeSer) {
            this.displayName = displayName;
            this.nativeHwrt = nativeHwrt;
            this.nativeMeshShader = nativeMeshShader;
            this.nativeOmm = nativeOmm;
            this.nativeSer = nativeSer;
        }
    }
}
