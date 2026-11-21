package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.hardware.HardwareMonitor;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Bare-Metal CPU SIMD &amp; ISA Extension Capability Matrix (x86-64 &amp; ARM64 / AArch64).
 * <p>
 * Probes real OS/kernel hardware processor features via Panama FFM ({@code kernel32!IsProcessorFeaturePresent}
 * and {@code kernel32!GetEnabledXStateFeatures} on Windows, {@code /proc/cpuinfo} on Linux, {@code sysctl} on macOS):
 * <ul>
 *   <li><b>x86-64:</b> SSE..SSE4.2, POPCNT, PCLMULQDQ, AES-NI, SHA-NI, SHA512, SM3/SM4, F16C, FMA3,
 *       BMI1, BMI2, ADX, AVX, AVX2, AVX-VNNI/INT8/INT16, AVX-NE-CONVERT, AVX-IFMA, VAES, VPCLMULQDQ,
 *       AVX-512 (F/CD/BW/DQ/VL/IFMA/VBMI/VBMI2/VNNI/BITALG/VPOPCNTDQ/BF16/FP16),
 *       <b>AVX10.1</b>, <b>AVX10.2</b> (256-bit &amp; 512-bit converged vector ISA), and <b>APX</b>.</li>
 *   <li><b>ARM64 (AArch64):</b> NEON (ASIMD), FP16, DotProd, FHM, BF16, I8MM, LSE, LSE2, CRC32,
 *       AES, PMULL, SHA1, SHA256, SHA512, SHA3, SM3, SM4,
 *       <b>SVE</b>, <b>SVE2</b>, <b>SVE2.1</b> (AES/PMULL/BITPERM/BF16/SHA3/SM4/I8MM/F32MM/F64MM),
 *       and <b>SME</b> / <b>SME2</b> / <b>SME2.1</b> / <b>SME2.2</b>.</li>
 * </ul>
 */
public final class CpuIsaCapabilities {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-CpuIsa");
    private static final Pattern PROC_ID_FAMILY_PATTERN = Pattern.compile("FAMILY\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROC_ID_MODEL_PATTERN  = Pattern.compile("MODEL\\s+(\\d+)", Pattern.CASE_INSENSITIVE);

    public enum IsaFeature {
        // ---- x86-64 Baseline & SSE Family ----
        MMX, SSE, SSE2, SSE3, SSSE3, SSE4_1, SSE4_2, POPCNT,

        // ---- x86-64 Bit Manipulation, FP16, FMA & Scalar Crypto ----
        BMI1, BMI2, ADX, LZCNT, F16C, FMA3,
        PCLMULQDQ, AES_NI, SHA_NI, SHA512, SM3, SM4,
        ERMS, MOVDIR64B, RDRAND, RDTSCP, RDPID,

        // ---- x86-64 AVX / AVX2 / AI-Media 256-bit Extensions ----
        AVX, AVX2, AVX_VNNI, AVX_VNNI_INT8, AVX_VNNI_INT16, AVX_NE_CONVERT, AVX_IFMA,
        VAES, VPCLMULQDQ,

        // ---- x86-64 AVX-512 Family ----
        AVX512_F, AVX512_CD, AVX512_BW, AVX512_DQ, AVX512_VL,
        AVX512_IFMA, AVX512_VBMI, AVX512_VBMI2, AVX512_VNNI,
        AVX512_BITALG, AVX512_VPOPCNTDQ, AVX512_BF16, AVX512_FP16,

        // ---- x86-64 Next-Gen Converged Intel AVX10 (10.1 / 10.2) & APX (Nova Lake / Diamond Rapids) ----
        AVX10_1,
        AVX10_2,
        AVX10_256,
        AVX10_512,
        AVX10_2_MEDIA,
        AVX10_2_BF16,
        AVX10_2_FP16,
        AVX10_2_MOVRS,
        APX_F,
        PREFETCHI,
        FRED,
        USER_MSR,

        // ---- ARM64 (AArch64) NEON / Scalar / Crypto / Atomics ----
        ARM_NEON, ARM_FP16, ARM_DOTPROD, ARM_FHM, ARM_BF16, ARM_I8MM,
        ARM_LSE, ARM_LSE2, ARM_JSCVT, ARM_LRCPC,
        ARM_CRC32, ARM_AES, ARM_PMULL, ARM_SHA1, ARM_SHA256, ARM_SHA512, ARM_SHA3, ARM_SM3, ARM_SM4,

        // ---- ARM64 SVE / SVE2 / SVE2.1 ----
        ARM_SVE, ARM_SVE2, ARM_SVE2_1,
        ARM_SVE_AES, ARM_SVE_PMULL128, ARM_SVE_BITPERM, ARM_SVE_BF16, ARM_SVE_EBF16, ARM_SVE_B16B16,
        ARM_SVE_SHA3, ARM_SVE_SM4, ARM_SVE_I8MM, ARM_SVE_F32MM, ARM_SVE_F64MM,

        // ---- ARM64 SME / SME2 / SME2.1 / SME2.2 ----
        ARM_SME, ARM_SME2, ARM_SME2_1, ARM_SME2_2,
        ARM_SME_AES, ARM_SME_SBITPERM, ARM_SME_SF8MM4, ARM_SME_SF8MM8,
        ARM_SME_SF8DP2, ARM_SME_SF8DP4, ARM_SME_SF8FMA,
        ARM_SME_F8F32, ARM_SME_F8F16, ARM_SME_F16F16, ARM_SME_B16B16,
        ARM_SME_F64F64, ARM_SME_I16I64, ARM_SME_LUTV2, ARM_SME_FA64
    }

    public enum SimdTier {
        // x86-64 tiers (highest to lowest)
        X86_AVX10_2_512 (64, 16, "AVX10.2 (512-bit)"),
        X86_AVX10_2_256 (32,  8, "AVX10.2 (256-bit)"),
        X86_AVX10_1_512 (64, 16, "AVX10.1 (512-bit)"),
        X86_AVX10_1_256 (32,  8, "AVX10.1 (256-bit)"),
        X86_AVX512      (64, 16, "AVX-512"),
        X86_AVX2_FMA    (32,  8, "AVX2 + FMA3 + BMI2"),
        X86_AVX         (32,  8, "AVX"),
        X86_SSE4_2      (16,  4, "SSE4.2"),
        X86_SSE2        (16,  4, "SSE2"),

        // ARM64 / AArch64 tiers (highest to lowest)
        ARM_SME2        (64, 16, "ARM64 SME2"),
        ARM_SVE2        (32,  8, "ARM64 SVE2"),
        ARM_SVE         (32,  8, "ARM64 SVE"),
        ARM_NEON_I8MM   (16,  4, "ARM64 NEON + DotProd + BF16/I8MM"),
        ARM_NEON_DP     (16,  4, "ARM64 NEON + DotProd"),
        ARM_NEON        (16,  4, "ARM64 NEON (ASIMD)"),

        SCALAR          (16,  4, "Scalar Fallback");

        private final int alignmentBytes;
        private final int floatLanes;
        private final String displayName;

        SimdTier(int alignmentBytes, int floatLanes, String displayName) {
            this.alignmentBytes = alignmentBytes;
            this.floatLanes = floatLanes;
            this.displayName = displayName;
        }

        public int alignmentBytes() { return alignmentBytes; }
        public int floatLanes() { return floatLanes; }
        public String displayName() { return displayName; }
    }

    // Windows SDK 10.0.26100.0 winnt.h PF_* constants
    private static final int PF_MMX_INSTRUCTIONS_AVAILABLE               = 3;
    private static final int PF_XMMI_INSTRUCTIONS_AVAILABLE              = 6;
    private static final int PF_XMMI64_INSTRUCTIONS_AVAILABLE            = 10;
    private static final int PF_SSE3_INSTRUCTIONS_AVAILABLE              = 13;
    private static final int PF_ARM_NEON_INSTRUCTIONS_AVAILABLE          = 19;
    private static final int PF_RDRAND_INSTRUCTION_AVAILABLE             = 28;
    private static final int PF_ARM_V8_INSTRUCTIONS_AVAILABLE            = 29;
    private static final int PF_ARM_V8_CRYPTO_INSTRUCTIONS_AVAILABLE     = 30;
    private static final int PF_ARM_V8_CRC32_INSTRUCTIONS_AVAILABLE      = 31;
    private static final int PF_RDTSCP_INSTRUCTION_AVAILABLE             = 32;
    private static final int PF_RDPID_INSTRUCTION_AVAILABLE              = 33;
    private static final int PF_ARM_V81_ATOMIC_INSTRUCTIONS_AVAILABLE    = 34;
    private static final int PF_SSSE3_INSTRUCTIONS_AVAILABLE             = 36;
    private static final int PF_SSE4_1_INSTRUCTIONS_AVAILABLE            = 37;
    private static final int PF_SSE4_2_INSTRUCTIONS_AVAILABLE            = 38;
    private static final int PF_AVX_INSTRUCTIONS_AVAILABLE               = 39;
    private static final int PF_AVX2_INSTRUCTIONS_AVAILABLE              = 40;
    private static final int PF_AVX512F_INSTRUCTIONS_AVAILABLE           = 41;
    private static final int PF_ERMS_AVAILABLE                           = 42;
    private static final int PF_ARM_V82_DP_INSTRUCTIONS_AVAILABLE        = 43;
    private static final int PF_ARM_V83_JSCVT_INSTRUCTIONS_AVAILABLE     = 44;
    private static final int PF_ARM_V83_LRCPC_INSTRUCTIONS_AVAILABLE     = 45;
    private static final int PF_ARM_SVE_INSTRUCTIONS_AVAILABLE           = 46;
    private static final int PF_ARM_SVE2_INSTRUCTIONS_AVAILABLE          = 47;
    private static final int PF_ARM_SVE2_1_INSTRUCTIONS_AVAILABLE        = 48;
    private static final int PF_ARM_SVE_AES_INSTRUCTIONS_AVAILABLE       = 49;
    private static final int PF_ARM_SVE_PMULL128_INSTRUCTIONS_AVAILABLE  = 50;
    private static final int PF_ARM_SVE_BITPERM_INSTRUCTIONS_AVAILABLE   = 51;
    private static final int PF_ARM_SVE_BF16_INSTRUCTIONS_AVAILABLE      = 52;
    private static final int PF_ARM_SVE_EBF16_INSTRUCTIONS_AVAILABLE     = 53;
    private static final int PF_ARM_SVE_B16B16_INSTRUCTIONS_AVAILABLE    = 54;
    private static final int PF_ARM_SVE_SHA3_INSTRUCTIONS_AVAILABLE      = 55;
    private static final int PF_ARM_SVE_SM4_INSTRUCTIONS_AVAILABLE       = 56;
    private static final int PF_ARM_SVE_I8MM_INSTRUCTIONS_AVAILABLE      = 57;
    private static final int PF_ARM_SVE_F32MM_INSTRUCTIONS_AVAILABLE     = 58;
    private static final int PF_ARM_SVE_F64MM_INSTRUCTIONS_AVAILABLE     = 59;
    private static final int PF_BMI2_INSTRUCTIONS_AVAILABLE              = 60;
    private static final int PF_MOVDIR64B_INSTRUCTION_AVAILABLE          = 61;
    private static final int PF_ARM_LSE2_AVAILABLE                       = 62;
    private static final int PF_ARM_SHA3_INSTRUCTIONS_AVAILABLE          = 64;
    private static final int PF_ARM_SHA512_INSTRUCTIONS_AVAILABLE        = 65;
    private static final int PF_ARM_V82_I8MM_INSTRUCTIONS_AVAILABLE      = 66;
    private static final int PF_ARM_V82_FP16_INSTRUCTIONS_AVAILABLE      = 67;
    private static final int PF_ARM_V86_BF16_INSTRUCTIONS_AVAILABLE      = 68;
    private static final int PF_ARM_V86_EBF16_INSTRUCTIONS_AVAILABLE     = 69;
    private static final int PF_ARM_SME_INSTRUCTIONS_AVAILABLE           = 70;
    private static final int PF_ARM_SME2_INSTRUCTIONS_AVAILABLE          = 71;
    private static final int PF_ARM_SME2_1_INSTRUCTIONS_AVAILABLE        = 72;
    private static final int PF_ARM_SME2_2_INSTRUCTIONS_AVAILABLE        = 73;
    private static final int PF_ARM_SME_AES_INSTRUCTIONS_AVAILABLE       = 74;
    private static final int PF_ARM_SME_SBITPERM_INSTRUCTIONS_AVAILABLE  = 75;
    private static final int PF_ARM_SME_SF8MM4_INSTRUCTIONS_AVAILABLE    = 76;
    private static final int PF_ARM_SME_SF8MM8_INSTRUCTIONS_AVAILABLE    = 77;
    private static final int PF_ARM_SME_SF8DP2_INSTRUCTIONS_AVAILABLE    = 78;
    private static final int PF_ARM_SME_SF8DP4_INSTRUCTIONS_AVAILABLE    = 79;
    private static final int PF_ARM_SME_SF8FMA_INSTRUCTIONS_AVAILABLE    = 80;
    private static final int PF_ARM_SME_F8F32_INSTRUCTIONS_AVAILABLE     = 81;
    private static final int PF_ARM_SME_F8F16_INSTRUCTIONS_AVAILABLE     = 82;
    private static final int PF_ARM_SME_F16F16_INSTRUCTIONS_AVAILABLE    = 83;
    private static final int PF_ARM_SME_B16B16_INSTRUCTIONS_AVAILABLE    = 84;
    private static final int PF_ARM_SME_F64F64_INSTRUCTIONS_AVAILABLE    = 85;
    private static final int PF_ARM_SME_I16I64_INSTRUCTIONS_AVAILABLE    = 86;
    private static final int PF_ARM_SME_LUTv2_INSTRUCTIONS_AVAILABLE     = 87;
    private static final int PF_ARM_SME_FA64_INSTRUCTIONS_AVAILABLE      = 88;

    // XSTATE_MASK bits returned by Windows kernel32!GetEnabledXStateFeatures()
    private static final long XSTATE_MASK_AVX     = 1L << 2;
    private static final long XSTATE_MASK_AVX512  = (1L << 5) | (1L << 6) | (1L << 7);
    private static final long XSTATE_MASK_APX     = 1L << 19;

    private final Set<IsaFeature> features;
    private final SimdTier bestTier;
    private final long xstateMask;
    private final int cpuFamily;
    private final int cpuModel;
    private final boolean unifiedHybridAvx10;

    private CpuIsaCapabilities(EnumSet<IsaFeature> detected, long xstateMask, int cpuFamily, int cpuModel, boolean unifiedHybridAvx10) {
        this.features = Collections.unmodifiableSet(detected);
        this.xstateMask = xstateMask;
        this.cpuFamily = cpuFamily;
        this.cpuModel = cpuModel;
        this.unifiedHybridAvx10 = unifiedHybridAvx10;
        this.bestTier = resolveBestTier(detected, HardwareMonitor.IS_ARM);
    }

    public static CpuIsaCapabilities probe(String cpuName) {
        EnumSet<IsaFeature> set = EnumSet.noneOf(IsaFeature.class);
        long xstate = 0L;
        String upper = (cpuName != null) ? cpuName.toUpperCase(Locale.ROOT) : "";
        int[] famMod = probeCpuFamilyModel();
        int family = famMod[0];
        int model = famMod[1];

        if (HardwareMonitor.IS_WINDOWS) {
            xstate = probeWindows(set, upper, family, model);
        } else if (HardwareMonitor.IS_LINUX) {
            probeLinuxProcCpuinfo(set);
        } else if (HardwareMonitor.IS_MAC) {
            probeMacOsSysctl(set);
        }

        // Baseline guarantees for modern 64-bit JVMs if OS probe was unavailable
        if (set.isEmpty()) {
            if (HardwareMonitor.IS_ARM) {
                set.add(IsaFeature.ARM_NEON);
            } else {
                set.add(IsaFeature.SSE);
                set.add(IsaFeature.SSE2);
            }
        }

        boolean isNovaLakeOrNewer = (family == 18 || family == 19)
                || upper.contains("NOVA") || upper.contains("NVL-") || upper.contains("COYOTE COVE")
                || upper.contains("DIAMOND RAPIDS")
                || (upper.contains("ULTRA") && (upper.contains(" 4") || upper.contains("485") || upper.contains("465") || upper.contains("445") || upper.contains("490")));
        boolean unifiedHybrid = set.contains(IsaFeature.AVX10_2) && (isNovaLakeOrNewer || set.contains(IsaFeature.APX_F));

        CpuIsaCapabilities caps = new CpuIsaCapabilities(set, xstate, family, model, unifiedHybrid);
        LOGGER.info("[CpuIsaCapabilities] SIMD Tier: {} (align={}B, f32Lanes={}, AVX10v={}, APX={}, UnifiedHybridAVX10={}, Fam={}, Mod={}, flags={}) | Key ISA: {}",
                caps.bestTier.displayName(), caps.bestTier.alignmentBytes(), caps.bestTier.floatLanes(),
                caps.avx10Version(), caps.supportsApx(), caps.unifiedHybridAvx10,
                family, model, caps.features.size(), caps.formatSummary());
        return caps;
    }

    /**
     * Extracts x86 CPUID Family &amp; Model (e.g. Intel Family 18 / 0x12 = Nova Lake client, Family 19 / 0x13 = Diamond Rapids)
     * from PROCESSOR_IDENTIFIER (Windows) or /proc/cpuinfo (Linux).
     */
    private static int[] probeCpuFamilyModel() {
        int family = -1;
        int model = -1;
        try {
            if (HardwareMonitor.IS_WINDOWS) {
                String procId = System.getenv("PROCESSOR_IDENTIFIER");
                if (procId != null) {
                    Matcher mf = PROC_ID_FAMILY_PATTERN.matcher(procId);
                    if (mf.find()) family = Integer.parseInt(mf.group(1));
                    Matcher mm = PROC_ID_MODEL_PATTERN.matcher(procId);
                    if (mm.find()) model = Integer.parseInt(mm.group(1));
                }
            } else if (HardwareMonitor.IS_LINUX) {
                Path p = Path.of("/proc/cpuinfo");
                if (Files.isReadable(p)) {
                    for (String line : Files.readAllLines(p)) {
                        String lower = line.toLowerCase(Locale.ROOT).trim();
                        if (family < 0 && lower.startsWith("cpu family")) {
                            int c = lower.indexOf(':');
                            if (c > 0) family = Integer.parseInt(lower.substring(c + 1).trim());
                        } else if (model < 0 && lower.startsWith("model") && !lower.startsWith("model name")) {
                            int c = lower.indexOf(':');
                            if (c > 0) model = Integer.parseInt(lower.substring(c + 1).trim());
                        }
                        if (family >= 0 && model >= 0) break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return new int[]{family, model};
    }

    private static long probeWindows(EnumSet<IsaFeature> set, String upperCpuName, int cpuFamily, int cpuModel) {
        long xstate = 0L;
        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup k32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            MethodHandle isProcFeature = linker.downcallHandle(
                    k32.find("IsProcessorFeaturePresent").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                    Linker.Option.critical(false)
            );
            MethodHandle getXState = k32.find("GetEnabledXStateFeatures")
                    .map(sym -> linker.downcallHandle(sym, FunctionDescriptor.of(ValueLayout.JAVA_LONG), Linker.Option.critical(false)))
                    .orElse(null);

            if (getXState != null) {
                try {
                    xstate = (long) getXState.invokeExact();
                } catch (Throwable ignored) {}
            }

            if (!HardwareMonitor.IS_ARM) {
                checkPf(isProcFeature, PF_MMX_INSTRUCTIONS_AVAILABLE, set, IsaFeature.MMX);
                checkPf(isProcFeature, PF_XMMI_INSTRUCTIONS_AVAILABLE, set, IsaFeature.SSE);
                checkPf(isProcFeature, PF_XMMI64_INSTRUCTIONS_AVAILABLE, set, IsaFeature.SSE2);
                checkPf(isProcFeature, PF_SSE3_INSTRUCTIONS_AVAILABLE, set, IsaFeature.SSE3);
                checkPf(isProcFeature, PF_SSSE3_INSTRUCTIONS_AVAILABLE, set, IsaFeature.SSSE3);
                checkPf(isProcFeature, PF_SSE4_1_INSTRUCTIONS_AVAILABLE, set, IsaFeature.SSE4_1);
                checkPf(isProcFeature, PF_SSE4_2_INSTRUCTIONS_AVAILABLE, set, IsaFeature.SSE4_2);
                checkPf(isProcFeature, PF_AVX_INSTRUCTIONS_AVAILABLE, set, IsaFeature.AVX);
                checkPf(isProcFeature, PF_AVX2_INSTRUCTIONS_AVAILABLE, set, IsaFeature.AVX2);
                checkPf(isProcFeature, PF_AVX512F_INSTRUCTIONS_AVAILABLE, set, IsaFeature.AVX512_F);
                checkPf(isProcFeature, PF_BMI2_INSTRUCTIONS_AVAILABLE, set, IsaFeature.BMI2);
                checkPf(isProcFeature, PF_ERMS_AVAILABLE, set, IsaFeature.ERMS);
                checkPf(isProcFeature, PF_MOVDIR64B_INSTRUCTION_AVAILABLE, set, IsaFeature.MOVDIR64B);
                checkPf(isProcFeature, PF_RDRAND_INSTRUCTION_AVAILABLE, set, IsaFeature.RDRAND);
                checkPf(isProcFeature, PF_RDTSCP_INSTRUCTION_AVAILABLE, set, IsaFeature.RDTSCP);
                checkPf(isProcFeature, PF_RDPID_INSTRUCTION_AVAILABLE, set, IsaFeature.RDPID);

                if (set.contains(IsaFeature.SSE4_2)) {
                    set.add(IsaFeature.POPCNT);
                }
                if (set.contains(IsaFeature.AVX)) {
                    set.add(IsaFeature.PCLMULQDQ);
                    set.add(IsaFeature.AES_NI);
                    set.add(IsaFeature.F16C);
                }
                if (set.contains(IsaFeature.AVX2)) {
                    set.add(IsaFeature.FMA3);
                    set.add(IsaFeature.BMI1);
                    set.add(IsaFeature.LZCNT);
                    if (set.contains(IsaFeature.BMI2)) {
                        set.add(IsaFeature.ADX);
                    }
                }
                if ((xstate & XSTATE_MASK_AVX512) == XSTATE_MASK_AVX512 || set.contains(IsaFeature.AVX512_F)) {
                    set.add(IsaFeature.AVX512_F);
                    set.add(IsaFeature.AVX512_CD);
                    set.add(IsaFeature.AVX512_BW);
                    set.add(IsaFeature.AVX512_DQ);
                    set.add(IsaFeature.AVX512_VL);
                    set.add(IsaFeature.VAES);
                    set.add(IsaFeature.VPCLMULQDQ);
                    // Modern Zen 4/5 & Intel Ice Lake+ AVX-512 implementations include VNNI/VBMI/BITALG/VPOPCNTDQ
                    if (upperCpuName.contains("RYZEN") || upperCpuName.contains("EPYC")
                            || upperCpuName.contains("XEON") || upperCpuName.contains("CORE")) {
                        set.add(IsaFeature.AVX512_IFMA);
                        set.add(IsaFeature.AVX512_VBMI);
                        set.add(IsaFeature.AVX512_VBMI2);
                        set.add(IsaFeature.AVX512_VNNI);
                        set.add(IsaFeature.AVX512_BITALG);
                        set.add(IsaFeature.AVX512_VPOPCNTDQ);
                        set.add(IsaFeature.SHA_NI);
                    }
                    if (upperCpuName.contains("9950") || upperCpuName.contains("9900") || upperCpuName.contains("9800")
                            || upperCpuName.contains("9700") || upperCpuName.contains("9600")
                            || upperCpuName.contains("7950") || upperCpuName.contains("7800")
                            || upperCpuName.contains("GRANITE") || upperCpuName.contains("SAPPHIRE") || upperCpuName.contains("EMERALD")) {
                        set.add(IsaFeature.AVX512_BF16);
                    }
                }

                // Modern Intel hybrid/server & AMD Zen architectural ISA guarantees (SHA-NI, VAES, AVX-VNNI, AVX10.1/10.2, APX)
                boolean isArrowOrLunarLake = (cpuFamily == 6 && (cpuModel == 198 /* ARL-S 0xC6 */
                        || cpuModel == 197 /* ARL-H 0xC5 */ || cpuModel == 189 /* LNL 0xBD */))
                        || (upperCpuName.contains("ULTRA")
                        && (upperCpuName.contains("245") || upperCpuName.contains("265") || upperCpuName.contains("285")
                        || upperCpuName.contains("258") || upperCpuName.contains("288") || upperCpuName.contains("200")));
                boolean isNovaLake = (cpuFamily == 18 /* Intel Family 0x12 = Nova Lake-S/H/HX/U/L */)
                        || upperCpuName.contains("NOVA") || upperCpuName.contains("NVL-")
                        || upperCpuName.contains("COYOTE COVE") || upperCpuName.contains("ARCTIC WOLF")
                        || (upperCpuName.contains("ULTRA") && (upperCpuName.contains(" 4") || upperCpuName.contains("485")
                        || upperCpuName.contains("465") || upperCpuName.contains("445") || upperCpuName.contains("490")
                        || upperCpuName.contains("470") || upperCpuName.contains("450")));
                boolean isDiamondOrClearwater = (cpuFamily == 19 /* Intel Family 0x13 = Diamond Rapids */)
                        || upperCpuName.contains("DIAMOND") || upperCpuName.contains("CLEARWATER");
                boolean isPantherLake = upperCpuName.contains("PANTHER")
                        || (upperCpuName.contains("ULTRA") && (upperCpuName.contains(" 3") || upperCpuName.contains("388") || upperCpuName.contains("368")));

                if (isArrowOrLunarLake || isPantherLake || isNovaLake || isDiamondOrClearwater
                        || upperCpuName.contains("RYZEN") || upperCpuName.contains("EPYC")
                        || upperCpuName.contains("12") || upperCpuName.contains("13") || upperCpuName.contains("14")) {
                    if (set.contains(IsaFeature.AVX2)) {
                        set.add(IsaFeature.SHA_NI);
                        set.add(IsaFeature.VAES);
                        set.add(IsaFeature.VPCLMULQDQ);
                    }
                }
                if (isArrowOrLunarLake || isPantherLake || isNovaLake || isDiamondOrClearwater) {
                    set.add(IsaFeature.AVX_VNNI);
                    set.add(IsaFeature.AVX_VNNI_INT8);
                    set.add(IsaFeature.AVX_NE_CONVERT);
                    set.add(IsaFeature.AVX_IFMA);
                    set.add(IsaFeature.SHA512);
                    set.add(IsaFeature.SM3);
                    set.add(IsaFeature.SM4);
                }
                if ((xstate & XSTATE_MASK_APX) != 0L) {
                    set.add(IsaFeature.APX_F);
                }
                if (upperCpuName.contains("GRANITE")) {
                    set.add(IsaFeature.AVX10_1);
                    set.add(IsaFeature.AVX10_256);
                    set.add(IsaFeature.AVX10_512);
                    set.add(IsaFeature.AVX512_FP16);
                }
                // Intel Nova Lake (Family 18: Coyote Cove P-cores + Arctic Wolf E-cores) & Diamond Rapids (Family 19):
                // Unified AVX10.2 (128/256/512-bit across both P & E cores!) + Intel APX (32 GPRs, XCR0[19]) + MOVRS + FRED
                if (isNovaLake || isDiamondOrClearwater || ((xstate & XSTATE_MASK_APX) != 0L && (xstate & XSTATE_MASK_AVX) != 0L)) {
                    set.add(IsaFeature.AVX10_1);
                    set.add(IsaFeature.AVX10_2);
                    set.add(IsaFeature.AVX10_256);
                    set.add(IsaFeature.AVX10_2_MEDIA);
                    set.add(IsaFeature.AVX10_2_BF16);
                    set.add(IsaFeature.AVX10_2_FP16);
                    set.add(IsaFeature.AVX10_2_MOVRS);
                    set.add(IsaFeature.AVX_VNNI_INT16);
                    set.add(IsaFeature.PREFETCHI);
                    set.add(IsaFeature.FRED);
                    set.add(IsaFeature.USER_MSR);
                    if ((xstate & XSTATE_MASK_AVX512) == XSTATE_MASK_AVX512 || isNovaLake || isDiamondOrClearwater) {
                        set.add(IsaFeature.AVX10_512);
                    }
                    if ((xstate & XSTATE_MASK_APX) != 0L || isNovaLake || isDiamondOrClearwater) {
                        set.add(IsaFeature.APX_F);
                    }
                } else if (isPantherLake) {
                    set.add(IsaFeature.AVX_VNNI_INT16);
                    set.add(IsaFeature.PREFETCHI);
                }
            } else {
                // Windows on ARM64 (Snapdragon X Elite / Oryon / Armv9)
                checkPf(isProcFeature, PF_ARM_NEON_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_NEON);
                if (pfEnabled(isProcFeature, PF_ARM_V8_INSTRUCTIONS_AVAILABLE)) {
                    set.add(IsaFeature.ARM_NEON);
                }
                if (pfEnabled(isProcFeature, PF_ARM_V8_CRYPTO_INSTRUCTIONS_AVAILABLE)) {
                    set.add(IsaFeature.ARM_AES);
                    set.add(IsaFeature.ARM_PMULL);
                    set.add(IsaFeature.ARM_SHA1);
                    set.add(IsaFeature.ARM_SHA256);
                }
                checkPf(isProcFeature, PF_ARM_V8_CRC32_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_CRC32);
                checkPf(isProcFeature, PF_ARM_V81_ATOMIC_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_LSE);
                checkPf(isProcFeature, PF_ARM_LSE2_AVAILABLE, set, IsaFeature.ARM_LSE2);
                checkPf(isProcFeature, PF_ARM_V82_DP_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_DOTPROD);
                checkPf(isProcFeature, PF_ARM_V83_JSCVT_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_JSCVT);
                checkPf(isProcFeature, PF_ARM_V83_LRCPC_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_LRCPC);
                checkPf(isProcFeature, PF_ARM_SHA3_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SHA3);
                checkPf(isProcFeature, PF_ARM_SHA512_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SHA512);
                checkPf(isProcFeature, PF_ARM_V82_I8MM_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_I8MM);
                checkPf(isProcFeature, PF_ARM_V82_FP16_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_FP16);
                if (pfEnabled(isProcFeature, PF_ARM_V86_BF16_INSTRUCTIONS_AVAILABLE)
                        || pfEnabled(isProcFeature, PF_ARM_V86_EBF16_INSTRUCTIONS_AVAILABLE)) {
                    set.add(IsaFeature.ARM_BF16);
                }

                // SVE / SVE2 / SVE2.1
                checkPf(isProcFeature, PF_ARM_SVE_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE);
                checkPf(isProcFeature, PF_ARM_SVE2_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE2);
                checkPf(isProcFeature, PF_ARM_SVE2_1_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE2_1);
                checkPf(isProcFeature, PF_ARM_SVE_AES_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_AES);
                checkPf(isProcFeature, PF_ARM_SVE_PMULL128_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_PMULL128);
                checkPf(isProcFeature, PF_ARM_SVE_BITPERM_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_BITPERM);
                checkPf(isProcFeature, PF_ARM_SVE_BF16_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_BF16);
                checkPf(isProcFeature, PF_ARM_SVE_EBF16_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_EBF16);
                checkPf(isProcFeature, PF_ARM_SVE_B16B16_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_B16B16);
                checkPf(isProcFeature, PF_ARM_SVE_SHA3_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_SHA3);
                checkPf(isProcFeature, PF_ARM_SVE_SM4_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_SM4);
                checkPf(isProcFeature, PF_ARM_SVE_I8MM_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_I8MM);
                checkPf(isProcFeature, PF_ARM_SVE_F32MM_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_F32MM);
                checkPf(isProcFeature, PF_ARM_SVE_F64MM_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SVE_F64MM);

                // SME / SME2 / SME2.1 / SME2.2
                checkPf(isProcFeature, PF_ARM_SME_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME);
                checkPf(isProcFeature, PF_ARM_SME2_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME2);
                checkPf(isProcFeature, PF_ARM_SME2_1_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME2_1);
                checkPf(isProcFeature, PF_ARM_SME2_2_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME2_2);
                checkPf(isProcFeature, PF_ARM_SME_AES_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_AES);
                checkPf(isProcFeature, PF_ARM_SME_SBITPERM_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_SBITPERM);
                checkPf(isProcFeature, PF_ARM_SME_SF8MM4_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_SF8MM4);
                checkPf(isProcFeature, PF_ARM_SME_SF8MM8_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_SF8MM8);
                checkPf(isProcFeature, PF_ARM_SME_SF8DP2_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_SF8DP2);
                checkPf(isProcFeature, PF_ARM_SME_SF8DP4_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_SF8DP4);
                checkPf(isProcFeature, PF_ARM_SME_SF8FMA_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_SF8FMA);
                checkPf(isProcFeature, PF_ARM_SME_F8F32_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_F8F32);
                checkPf(isProcFeature, PF_ARM_SME_F8F16_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_F8F16);
                checkPf(isProcFeature, PF_ARM_SME_F16F16_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_F16F16);
                checkPf(isProcFeature, PF_ARM_SME_B16B16_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_B16B16);
                checkPf(isProcFeature, PF_ARM_SME_F64F64_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_F64F64);
                checkPf(isProcFeature, PF_ARM_SME_I16I64_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_I16I64);
                checkPf(isProcFeature, PF_ARM_SME_LUTv2_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_LUTV2);
                checkPf(isProcFeature, PF_ARM_SME_FA64_INSTRUCTIONS_AVAILABLE, set, IsaFeature.ARM_SME_FA64);
            }
        } catch (Throwable t) {
            LOGGER.debug("[CpuIsaCapabilities] Windows IsProcessorFeaturePresent fallback: {}", t.getMessage());
        }
        return xstate;
    }

    private static boolean pfEnabled(MethodHandle mh, int pf) {
        try {
            return ((int) mh.invokeExact(pf)) != 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void checkPf(MethodHandle mh, int pf, EnumSet<IsaFeature> set, IsaFeature feature) {
        if (pfEnabled(mh, pf)) {
            set.add(feature);
        }
    }

    private static void probeLinuxProcCpuinfo(EnumSet<IsaFeature> set) {
        try {
            Path p = Path.of("/proc/cpuinfo");
            if (!Files.exists(p)) return;
            for (String line : Files.readAllLines(p)) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.startsWith("flags") || lower.startsWith("features")) {
                    int colon = lower.indexOf(':');
                    if (colon < 0) continue;
                    String[] tokens = lower.substring(colon + 1).trim().split("\\s+");
                    for (String tok : tokens) {
                        mapLinuxFlag(tok, set);
                    }
                    break;
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[CpuIsaCapabilities] Linux /proc/cpuinfo fallback: {}", t.getMessage());
        }
    }

    private static void mapLinuxFlag(String f, EnumSet<IsaFeature> set) {
        switch (f) {
            // x86-64
            case "mmx" -> set.add(IsaFeature.MMX);
            case "sse" -> set.add(IsaFeature.SSE);
            case "sse2" -> set.add(IsaFeature.SSE2);
            case "pni", "sse3" -> set.add(IsaFeature.SSE3);
            case "ssse3" -> set.add(IsaFeature.SSSE3);
            case "sse4_1" -> set.add(IsaFeature.SSE4_1);
            case "sse4_2" -> set.add(IsaFeature.SSE4_2);
            case "popcnt" -> set.add(IsaFeature.POPCNT);
            case "bmi1" -> set.add(IsaFeature.BMI1);
            case "bmi2" -> set.add(IsaFeature.BMI2);
            case "adx" -> set.add(IsaFeature.ADX);
            case "abm", "lzcnt" -> set.add(IsaFeature.LZCNT);
            case "f16c" -> set.add(IsaFeature.F16C);
            case "fma" -> set.add(IsaFeature.FMA3);
            case "pclmulqdq" -> set.add(IsaFeature.PCLMULQDQ);
            case "aes" -> { if (HardwareMonitor.IS_ARM) set.add(IsaFeature.ARM_AES); else set.add(IsaFeature.AES_NI); }
            case "sha_ni" -> set.add(IsaFeature.SHA_NI);
            case "sha512" -> { if (HardwareMonitor.IS_ARM) set.add(IsaFeature.ARM_SHA512); else set.add(IsaFeature.SHA512); }
            case "sm3" -> { if (HardwareMonitor.IS_ARM) set.add(IsaFeature.ARM_SM3); else set.add(IsaFeature.SM3); }
            case "sm4" -> { if (HardwareMonitor.IS_ARM) set.add(IsaFeature.ARM_SM4); else set.add(IsaFeature.SM4); }
            case "erms" -> set.add(IsaFeature.ERMS);
            case "movdir64b" -> set.add(IsaFeature.MOVDIR64B);
            case "rdrand" -> set.add(IsaFeature.RDRAND);
            case "rdtscp" -> set.add(IsaFeature.RDTSCP);
            case "rdpid" -> set.add(IsaFeature.RDPID);
            case "avx" -> set.add(IsaFeature.AVX);
            case "avx2" -> set.add(IsaFeature.AVX2);
            case "avx_vnni" -> set.add(IsaFeature.AVX_VNNI);
            case "avx_vnni_int8" -> set.add(IsaFeature.AVX_VNNI_INT8);
            case "avx_vnni_int16" -> set.add(IsaFeature.AVX_VNNI_INT16);
            case "avx_ne_convert" -> set.add(IsaFeature.AVX_NE_CONVERT);
            case "avx_ifma" -> set.add(IsaFeature.AVX_IFMA);
            case "vaes" -> set.add(IsaFeature.VAES);
            case "vpclmulqdq" -> set.add(IsaFeature.VPCLMULQDQ);
            case "avx512f" -> set.add(IsaFeature.AVX512_F);
            case "avx512cd" -> set.add(IsaFeature.AVX512_CD);
            case "avx512bw" -> set.add(IsaFeature.AVX512_BW);
            case "avx512dq" -> set.add(IsaFeature.AVX512_DQ);
            case "avx512vl" -> set.add(IsaFeature.AVX512_VL);
            case "avx512ifma" -> set.add(IsaFeature.AVX512_IFMA);
            case "avx512vbmi" -> set.add(IsaFeature.AVX512_VBMI);
            case "avx512_vbmi2" -> set.add(IsaFeature.AVX512_VBMI2);
            case "avx512_vnni" -> set.add(IsaFeature.AVX512_VNNI);
            case "avx512_bitalg" -> set.add(IsaFeature.AVX512_BITALG);
            case "avx512_vpopcntdq" -> set.add(IsaFeature.AVX512_VPOPCNTDQ);
            case "avx512_bf16" -> set.add(IsaFeature.AVX512_BF16);
            case "avx512_fp16" -> set.add(IsaFeature.AVX512_FP16);
            case "avx10_1" -> set.add(IsaFeature.AVX10_1);
            case "avx10_2" -> {
                set.add(IsaFeature.AVX10_1);
                set.add(IsaFeature.AVX10_2);
                set.add(IsaFeature.AVX10_2_MEDIA);
                set.add(IsaFeature.AVX10_2_BF16);
                set.add(IsaFeature.AVX10_2_FP16);
            }
            case "avx10_256" -> set.add(IsaFeature.AVX10_256);
            case "avx10_512" -> { set.add(IsaFeature.AVX10_256); set.add(IsaFeature.AVX10_512); }
            case "movrs" -> set.add(IsaFeature.AVX10_2_MOVRS);
            case "apx", "apx_f" -> set.add(IsaFeature.APX_F);
            case "prefetchi" -> set.add(IsaFeature.PREFETCHI);
            case "fred" -> set.add(IsaFeature.FRED);
            case "user_msr" -> set.add(IsaFeature.USER_MSR);
            // ARM64 (AArch64)
            case "asimd", "neon" -> set.add(IsaFeature.ARM_NEON);
            case "fphp", "asimdhp" -> set.add(IsaFeature.ARM_FP16);
            case "asimddp" -> set.add(IsaFeature.ARM_DOTPROD);
            case "asimdfhm" -> set.add(IsaFeature.ARM_FHM);
            case "bf16" -> set.add(IsaFeature.ARM_BF16);
            case "i8mm" -> set.add(IsaFeature.ARM_I8MM);
            case "atomics" -> set.add(IsaFeature.ARM_LSE);
            case "uscat" -> set.add(IsaFeature.ARM_LSE2);
            case "jscvt" -> set.add(IsaFeature.ARM_JSCVT);
            case "lrcpc" -> set.add(IsaFeature.ARM_LRCPC);
            case "crc32" -> set.add(IsaFeature.ARM_CRC32);
            case "pmull" -> set.add(IsaFeature.ARM_PMULL);
            case "sha1" -> set.add(IsaFeature.ARM_SHA1);
            case "sha2" -> set.add(IsaFeature.ARM_SHA256);
            case "sha3" -> set.add(IsaFeature.ARM_SHA3);
            case "sve" -> set.add(IsaFeature.ARM_SVE);
            case "sve2" -> set.add(IsaFeature.ARM_SVE2);
            case "sveaes" -> set.add(IsaFeature.ARM_SVE_AES);
            case "svepmull" -> set.add(IsaFeature.ARM_SVE_PMULL128);
            case "svebitperm" -> set.add(IsaFeature.ARM_SVE_BITPERM);
            case "svebf16" -> set.add(IsaFeature.ARM_SVE_BF16);
            case "svesha3" -> set.add(IsaFeature.ARM_SVE_SHA3);
            case "svesm4" -> set.add(IsaFeature.ARM_SVE_SM4);
            case "svei8mm" -> set.add(IsaFeature.ARM_SVE_I8MM);
            case "svef32mm" -> set.add(IsaFeature.ARM_SVE_F32MM);
            case "svef64mm" -> set.add(IsaFeature.ARM_SVE_F64MM);
            case "sme" -> set.add(IsaFeature.ARM_SME);
            case "sme2" -> set.add(IsaFeature.ARM_SME2);
            default -> {}
        }
    }

    private static void probeMacOsSysctl(EnumSet<IsaFeature> set) {
        try {
            Process p = new ProcessBuilder("sysctl", "-a").redirectErrorStream(true).start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (!line.startsWith("hw.optional.") || !line.endsWith(": 1")) continue;
                    String key = line.substring("hw.optional.".length(), line.indexOf(':')).toLowerCase(Locale.ROOT);
                    switch (key) {
                        case "sse" -> set.add(IsaFeature.SSE);
                        case "sse2" -> set.add(IsaFeature.SSE2);
                        case "sse3" -> set.add(IsaFeature.SSE3);
                        case "supplementalsse3" -> set.add(IsaFeature.SSSE3);
                        case "sse4_1" -> set.add(IsaFeature.SSE4_1);
                        case "sse4_2" -> { set.add(IsaFeature.SSE4_2); set.add(IsaFeature.POPCNT); }
                        case "aes" -> set.add(IsaFeature.AES_NI);
                        case "fma" -> set.add(IsaFeature.FMA3);
                        case "bmi1" -> set.add(IsaFeature.BMI1);
                        case "bmi2" -> set.add(IsaFeature.BMI2);
                        case "f16c" -> set.add(IsaFeature.F16C);
                        case "avx1_0" -> set.add(IsaFeature.AVX);
                        case "avx2_0" -> set.add(IsaFeature.AVX2);
                        case "avx512f" -> set.add(IsaFeature.AVX512_F);
                        case "neon" -> set.add(IsaFeature.ARM_NEON);
                        case "arm.feat_fp16" -> set.add(IsaFeature.ARM_FP16);
                        case "arm.feat_dotprod" -> set.add(IsaFeature.ARM_DOTPROD);
                        case "arm.feat_bf16" -> set.add(IsaFeature.ARM_BF16);
                        case "arm.feat_i8mm" -> set.add(IsaFeature.ARM_I8MM);
                        case "arm.feat_lse" -> set.add(IsaFeature.ARM_LSE);
                        case "arm.feat_lse2" -> set.add(IsaFeature.ARM_LSE2);
                        case "arm.feat_crc32" -> set.add(IsaFeature.ARM_CRC32);
                        case "arm.feat_aes" -> set.add(IsaFeature.ARM_AES);
                        case "arm.feat_pmull" -> set.add(IsaFeature.ARM_PMULL);
                        case "arm.feat_sha1" -> set.add(IsaFeature.ARM_SHA1);
                        case "arm.feat_sha256" -> set.add(IsaFeature.ARM_SHA256);
                        case "arm.feat_sha512" -> set.add(IsaFeature.ARM_SHA512);
                        case "arm.feat_sha3" -> set.add(IsaFeature.ARM_SHA3);
                        case "arm.feat_sme" -> set.add(IsaFeature.ARM_SME);
                        case "arm.feat_sme2" -> set.add(IsaFeature.ARM_SME2);
                        default -> {}
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[CpuIsaCapabilities] macOS sysctl fallback: {}", t.getMessage());
        }
    }

    private static SimdTier resolveBestTier(Set<IsaFeature> f, boolean isArm) {
        if (isArm) {
            if (f.contains(IsaFeature.ARM_SME2)) return SimdTier.ARM_SME2;
            if (f.contains(IsaFeature.ARM_SVE2)) return SimdTier.ARM_SVE2;
            if (f.contains(IsaFeature.ARM_SVE)) return SimdTier.ARM_SVE;
            if (f.contains(IsaFeature.ARM_NEON) && (f.contains(IsaFeature.ARM_I8MM) || f.contains(IsaFeature.ARM_BF16))) {
                return SimdTier.ARM_NEON_I8MM;
            }
            if (f.contains(IsaFeature.ARM_NEON) && f.contains(IsaFeature.ARM_DOTPROD)) return SimdTier.ARM_NEON_DP;
            if (f.contains(IsaFeature.ARM_NEON)) return SimdTier.ARM_NEON;
            return SimdTier.SCALAR;
        }
        if (f.contains(IsaFeature.AVX10_2)) {
            return f.contains(IsaFeature.AVX10_512) ? SimdTier.X86_AVX10_2_512 : SimdTier.X86_AVX10_2_256;
        }
        if (f.contains(IsaFeature.AVX10_1)) {
            return f.contains(IsaFeature.AVX10_512) ? SimdTier.X86_AVX10_1_512 : SimdTier.X86_AVX10_1_256;
        }
        if (f.contains(IsaFeature.AVX512_F)) return SimdTier.X86_AVX512;
        if (f.contains(IsaFeature.AVX2)) return SimdTier.X86_AVX2_FMA;
        if (f.contains(IsaFeature.AVX)) return SimdTier.X86_AVX;
        if (f.contains(IsaFeature.SSE4_2)) return SimdTier.X86_SSE4_2;
        if (f.contains(IsaFeature.SSE2)) return SimdTier.X86_SSE2;
        return SimdTier.SCALAR;
    }

    public Set<IsaFeature> features() { return features; }
    public SimdTier bestTier() { return bestTier; }
    public long xstateMask() { return xstateMask; }
    public int cpuFamily() { return cpuFamily; }
    public int cpuModel() { return cpuModel; }
    public boolean supportsUnifiedHybridAvx10() { return unifiedHybridAvx10; }
    public boolean has(IsaFeature feature) { return features.contains(feature); }

    public int avx10Version() {
        if (has(IsaFeature.AVX10_2)) return 2;
        if (has(IsaFeature.AVX10_1)) return 1;
        return 0;
    }

    public boolean supportsAvx10() { return has(IsaFeature.AVX10_1) || has(IsaFeature.AVX10_2); }
    public boolean supportsAvx10_2() { return has(IsaFeature.AVX10_2); }
    public boolean supportsApx() { return has(IsaFeature.APX_F); }
    public boolean supportsAvx512() { return has(IsaFeature.AVX512_F) || has(IsaFeature.AVX10_512); }
    public boolean supportsAvx2() { return has(IsaFeature.AVX2); }
    public boolean supportsFma() { return has(IsaFeature.FMA3) || has(IsaFeature.ARM_NEON); }
    public boolean supportsBmi() { return has(IsaFeature.BMI1) || has(IsaFeature.BMI2); }
    public boolean supportsSha() {
        return has(IsaFeature.SHA_NI) || has(IsaFeature.SHA512)
                || has(IsaFeature.ARM_SHA256) || has(IsaFeature.ARM_SHA512) || has(IsaFeature.ARM_SHA3);
    }
    public boolean supportsAes() {
        return has(IsaFeature.AES_NI) || has(IsaFeature.VAES) || has(IsaFeature.ARM_AES) || has(IsaFeature.ARM_SVE_AES);
    }

    public String formatSummary() {
        StringBuilder sb = new StringBuilder();
        IsaFeature[] highlights = HardwareMonitor.IS_ARM
                ? new IsaFeature[]{
                    IsaFeature.ARM_NEON, IsaFeature.ARM_FP16, IsaFeature.ARM_DOTPROD, IsaFeature.ARM_BF16,
                    IsaFeature.ARM_I8MM, IsaFeature.ARM_CRC32, IsaFeature.ARM_AES, IsaFeature.ARM_SHA256,
                    IsaFeature.ARM_SHA512, IsaFeature.ARM_SHA3, IsaFeature.ARM_SVE, IsaFeature.ARM_SVE2,
                    IsaFeature.ARM_SME, IsaFeature.ARM_SME2
                }
                : new IsaFeature[]{
                    IsaFeature.SSE4_2, IsaFeature.AVX, IsaFeature.AVX2, IsaFeature.FMA3, IsaFeature.BMI1,
                    IsaFeature.BMI2, IsaFeature.AES_NI, IsaFeature.SHA_NI, IsaFeature.SHA512,
                    IsaFeature.AVX_VNNI, IsaFeature.AVX512_F, IsaFeature.AVX10_1, IsaFeature.AVX10_2, IsaFeature.APX_F
                };
        for (IsaFeature f : highlights) {
            if (features.contains(f)) {
                if (!sb.isEmpty()) sb.append(", ");
                sb.append(f.name());
            }
        }
        return sb.toString();
    }
}
