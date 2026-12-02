package net.chiretallyn.jing_zero.world.math;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * <h1>MklWorldGenAccelerator</h1>
 * Batched Intel oneMKL VML/BLAS world-creation &amp; terrain computation engine bridging
 * Minecraft's {@code NoiseBasedChunkGenerator}, {@code DensityFunctions}, and {@code SurfaceSystem}
 * directly to {@link MklWorldMath} with 100% seed-identical FP64 precision.
 * <p>
 * Eliminates the scalar per-point noise evaluation bottleneck during initial 441-chunk world creation
 * and live chunk exploration by compiling {@link NormalNoise} octave tables once and evaluating
 * entire density-function arrays and 256-column surface chunks in vectorized MKL batches.
 */
public final class MklWorldGenAccelerator {

    private static final double NORMAL_NOISE_INPUT_FACTOR = 1.0181268882175227D;

    // Pre-resolved VarHandles with verified 1.20.1 SRG + MCP field fallbacks
    private static final VarHandle VH_NN_VALUE_FACTOR;
    private static final VarHandle VH_NN_FIRST;
    private static final VarHandle VH_NN_SECOND;

    private static final VarHandle VH_PN_NOISE_LEVELS;
    private static final VarHandle VH_PN_AMPLITUDES;
    private static final VarHandle VH_PN_LOWEST_VAL;
    private static final VarHandle VH_PN_LOWEST_IN;

    private static final VarHandle VH_IN_XO;
    private static final VarHandle VH_IN_YO;
    private static final VarHandle VH_IN_ZO;
    private static final VarHandle VH_IN_P;
    private static final VarHandle VH_AP2_TYPE;
    private static final Object AP2_ENUM_ADD;
    private static final Object AP2_ENUM_MUL;

    private static final boolean REFLECTION_READY;

    static {
        VarHandle nnVal = null, nnFirst = null, nnSecond = null;
        VarHandle pnLevels = null, pnAmps = null, pnLowV = null, pnLowI = null;
        VarHandle inXo = null, inYo = null, inZo = null, inP = null;
        VarHandle ap2Type = null;
        Object ap2Add = null, ap2Mul = null;
        boolean ok = false;
        try {
            MethodHandles.Lookup nnL = MethodHandles.privateLookupIn(NormalNoise.class, MethodHandles.lookup());
            nnVal = findVh(nnL, NormalNoise.class, double.class, "valueFactor", "f_75373_");
            nnFirst = findVh(nnL, NormalNoise.class, PerlinNoise.class, "first", "f_75374_");
            nnSecond = findVh(nnL, NormalNoise.class, PerlinNoise.class, "second", "f_75375_");

            MethodHandles.Lookup pnL = MethodHandles.privateLookupIn(PerlinNoise.class, MethodHandles.lookup());
            pnLevels = findVh(pnL, PerlinNoise.class, ImprovedNoise[].class, "noiseLevels", "f_75390_");
            pnAmps = findVh(pnL, PerlinNoise.class, DoubleList.class, "amplitudes", "f_75391_");
            pnLowV = findVh(pnL, PerlinNoise.class, double.class, "lowestFreqValueFactor", "f_75392_");
            pnLowI = findVh(pnL, PerlinNoise.class, double.class, "lowestFreqInputFactor", "f_75393_");

            MethodHandles.Lookup inL = MethodHandles.privateLookupIn(ImprovedNoise.class, MethodHandles.lookup());
            inXo = findVh(inL, ImprovedNoise.class, double.class, "xo", "f_75321_");
            inYo = findVh(inL, ImprovedNoise.class, double.class, "yo", "f_75322_");
            inZo = findVh(inL, ImprovedNoise.class, double.class, "zo", "f_75323_");
            inP = findVh(inL, ImprovedNoise.class, byte[].class, "p", "f_75324_");

            ok = (nnVal != null && nnFirst != null && nnSecond != null
                    && pnLevels != null && pnAmps != null && pnLowV != null && pnLowI != null
                    && inXo != null && inYo != null && inZo != null && inP != null);
        } catch (Throwable ignored) {
            ok = false;
        }
        try {
            Class<?> ap2Cls = Class.forName("net.minecraft.world.level.levelgen.DensityFunctions$Ap2");
            Class<?> typeCls = Class.forName("net.minecraft.world.level.levelgen.DensityFunctions$TwoArgumentSimpleFunction$Type");
            MethodHandles.Lookup ap2L = MethodHandles.privateLookupIn(ap2Cls, MethodHandles.lookup());
            ap2Type = findVh(ap2L, ap2Cls, typeCls, "type", "f_208397_");
            Object[] constants = typeCls.getEnumConstants();
            if (constants != null) {
                for (Object c : constants) {
                    String name = ((Enum<?>) c).name();
                    if ("ADD".equals(name)) ap2Add = c;
                    else if ("MUL".equals(name)) ap2Mul = c;
                }
            }
        } catch (Throwable ignored) {
            ap2Type = null;
        }
        VH_NN_VALUE_FACTOR = nnVal;
        VH_NN_FIRST = nnFirst;
        VH_NN_SECOND = nnSecond;
        VH_PN_NOISE_LEVELS = pnLevels;
        VH_PN_AMPLITUDES = pnAmps;
        VH_PN_LOWEST_VAL = pnLowV;
        VH_PN_LOWEST_IN = pnLowI;
        VH_IN_XO = inXo;
        VH_IN_YO = inYo;
        VH_IN_ZO = inZo;
        VH_IN_P = inP;
        VH_AP2_TYPE = ap2Type;
        AP2_ENUM_ADD = ap2Add;
        AP2_ENUM_MUL = ap2Mul;
        REFLECTION_READY = ok;
    }

    private static VarHandle findVh(MethodHandles.Lookup lookup, Class<?> cls, Class<?> type, String mcp, String srg) {
        try {
            return lookup.findVarHandle(cls, mcp, type);
        } catch (Throwable ignored) {
            try {
                return lookup.findVarHandle(cls, srg, type);
            } catch (Throwable ignored2) {
                return null;
            }
        }
    }

    private record CompiledPerlin(
            byte[][] perms,
            double[] xos,
            double[] yos,
            double[] zos,
            double[] frequencies,
            double[] effAmplitudes
    ) {
    }

    private record CompiledNormalNoise(
            CompiledPerlin first,
            CompiledPerlin second,
            double valueFactor
    ) {
    }

    private static final Map<NormalNoise, CompiledNormalNoise> COMPILED_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final class BatchBuffers {
        double[] xs = new double[256];
        double[] ys = new double[256];
        double[] zs = new double[256];
        double[] xs2 = new double[256];
        double[] ys2 = new double[256];
        double[] zs2 = new double[256];
        double[] tmp1 = new double[256];
        double[] tmp2 = new double[256];
        double[] sx = new double[256];
        double[] sy = new double[256];
        double[] sz = new double[256];

        void ensure(int n) {
            if (xs.length < n) {
                int cap = Math.max(n, xs.length * 2);
                xs = new double[cap];
                ys = new double[cap];
                zs = new double[cap];
                xs2 = new double[cap];
                ys2 = new double[cap];
                zs2 = new double[cap];
                tmp1 = new double[cap];
                tmp2 = new double[cap];
                sx = new double[cap];
                sy = new double[cap];
                sz = new double[cap];
            }
        }
    }

    private static final ThreadLocal<BatchBuffers> TL_BUFFERS = ThreadLocal.withInitial(BatchBuffers::new);

    // Per-thread 16x16 surface chunk cache pre-evaluated in ONE MKL batch at SurfaceSystem.buildSurface HEAD
    private static final class SurfaceChunkCache {
        Object activeSystem;
        int minX;
        int minZ;
        boolean valid;
        final int[] surfaceDepths = new int[256];
        final double[] surfaceSecondaries = new double[256];
    }

    private static final ThreadLocal<SurfaceChunkCache> TL_SURFACE = ThreadLocal.withInitial(SurfaceChunkCache::new);

    private MklWorldGenAccelerator() {
    }

    public static boolean isAvailable() {
        return REFLECTION_READY && MklWorldMath.isNativeAvailable();
    }

    private static CompiledPerlin compilePerlin(PerlinNoise pn) {
        if (pn == null) return null;
        ImprovedNoise[] levels = (ImprovedNoise[]) VH_PN_NOISE_LEVELS.get(pn);
        DoubleList amps = (DoubleList) VH_PN_AMPLITUDES.get(pn);
        double lowIn = (double) VH_PN_LOWEST_IN.get(pn);
        double lowVal = (double) VH_PN_LOWEST_VAL.get(pn);
        if (levels == null || amps == null) return null;

        int nonNull = 0;
        for (int i = 0; i < levels.length; i++) {
            if (levels[i] != null && amps.getDouble(i) != 0.0D) {
                nonNull++;
            }
        }
        byte[][] perms = new byte[nonNull][];
        double[] xos = new double[nonNull];
        double[] yos = new double[nonNull];
        double[] zos = new double[nonNull];
        double[] freqs = new double[nonNull];
        double[] effAmps = new double[nonNull];

        double d1 = lowIn;
        double d2 = lowVal;
        int k = 0;
        for (int i = 0; i < levels.length; i++) {
            ImprovedNoise in = levels[i];
            double amp = amps.getDouble(i);
            if (in != null && amp != 0.0D) {
                perms[k] = (byte[]) VH_IN_P.get(in);
                xos[k] = (double) VH_IN_XO.get(in);
                yos[k] = (double) VH_IN_YO.get(in);
                zos[k] = (double) VH_IN_ZO.get(in);
                freqs[k] = d1;
                effAmps[k] = amp * d2;
                k++;
            }
            d1 *= 2.0D;
            d2 /= 2.0D;
        }
        return new CompiledPerlin(perms, xos, yos, zos, freqs, effAmps);
    }

    private static CompiledNormalNoise getOrCompile(NormalNoise noise) {
        if (!REFLECTION_READY || noise == null) return null;
        CompiledNormalNoise cached = COMPILED_CACHE.get(noise);
        if (cached != null) return cached;
        PerlinNoise first = (PerlinNoise) VH_NN_FIRST.get(noise);
        PerlinNoise second = (PerlinNoise) VH_NN_SECOND.get(noise);
        double vf = (double) VH_NN_VALUE_FACTOR.get(noise);
        CompiledPerlin c1 = compilePerlin(first);
        CompiledPerlin c2 = compilePerlin(second);
        if (c1 == null || c2 == null) return null;
        CompiledNormalNoise compiled = new CompiledNormalNoise(c1, c2, vf);
        COMPILED_CACHE.put(noise, compiled);
        return compiled;
    }

    /**
     * Evaluates a {@link NormalNoise} across {@code count} points using Intel oneMKL VML/BLAS
     * with 100% seed-identical FP64 math.
     */
    public static boolean evalNormalNoiseBatch(
            NormalNoise noise,
            double[] xs, double[] ys, double[] zs,
            double[] out, int count) {
        if (!REFLECTION_READY || noise == null || count <= 0) return false;
        CompiledNormalNoise compiled = getOrCompile(noise);
        if (compiled == null) return false;

        BatchBuffers buf = TL_BUFFERS.get();
        buf.ensure(count);
        MklWorldMath.evalPerlinOctavesBatch(
                compiled.first.perms, compiled.first.xos, compiled.first.yos, compiled.first.zos,
                compiled.first.frequencies, compiled.first.effAmplitudes, 1.0D,
                xs, ys, zs, buf.tmp1, count);

        for (int i = 0; i < count; i++) {
            buf.xs2[i] = xs[i] * NORMAL_NOISE_INPUT_FACTOR;
            buf.ys2[i] = ys[i] * NORMAL_NOISE_INPUT_FACTOR;
            buf.zs2[i] = zs[i] * NORMAL_NOISE_INPUT_FACTOR;
        }
        MklWorldMath.evalPerlinOctavesBatch(
                compiled.second.perms, compiled.second.xos, compiled.second.yos, compiled.second.zos,
                compiled.second.frequencies, compiled.second.effAmplitudes, 1.0D,
                buf.xs2, buf.ys2, buf.zs2, buf.tmp2, count);

        MklWorldMath.vdAddBatch(buf.tmp1, buf.tmp2, out, count);
        MklWorldMath.dscalBatch(out, compiled.valueFactor, count);
        WorldEngineCoordinator.recordMklBlasOps(1);
        return true;
    }

    /**
     * Accelerates {@code DensityFunctions$Noise.fillArray} in ONE batched MKL VML/BLAS pass.
     */
    public static boolean fillNormalNoiseArray(
            NormalNoise noise,
            double xzScale, double yScale,
            double[] array,
            DensityFunction.ContextProvider ctx) {
        if (!REFLECTION_READY || noise == null || array == null || array.length < 8 || ctx == null) {
            return false;
        }
        int n = array.length;
        BatchBuffers buf = TL_BUFFERS.get();
        buf.ensure(n);
        for (int i = 0; i < n; i++) {
            DensityFunction.FunctionContext fc = ctx.forIndex(i);
            buf.xs[i] = fc.blockX() * xzScale;
            buf.ys[i] = fc.blockY() * yScale;
            buf.zs[i] = fc.blockZ() * xzScale;
        }
        return evalNormalNoiseBatch(noise, buf.xs, buf.ys, buf.zs, array, n);
    }

    /**
     * Accelerates {@code DensityFunctions$ShiftedNoise.fillArray} using batched shift fills + MKL NormalNoise.
     */
    public static boolean fillShiftedNoiseArray(
            NormalNoise noise,
            DensityFunction shiftX, DensityFunction shiftY, DensityFunction shiftZ,
            double xzScale, double yScale,
            double[] array,
            DensityFunction.ContextProvider ctx) {
        if (!REFLECTION_READY || noise == null || array == null || array.length < 8 || ctx == null) {
            return false;
        }
        int n = array.length;
        double[] sx = new double[n];
        double[] sy = new double[n];
        double[] sz = new double[n];
        shiftX.fillArray(sx, ctx);
        shiftY.fillArray(sy, ctx);
        shiftZ.fillArray(sz, ctx);

        BatchBuffers buf = TL_BUFFERS.get();
        buf.ensure(n);
        for (int i = 0; i < n; i++) {
            DensityFunction.FunctionContext fc = ctx.forIndex(i);
            buf.xs[i] = fc.blockX() * xzScale + sx[i];
            buf.ys[i] = fc.blockY() * yScale + sy[i];
            buf.zs[i] = fc.blockZ() * xzScale + sz[i];
        }
        return evalNormalNoiseBatch(noise, buf.xs, buf.ys, buf.zs, array, n);
    }

    /**
     * Accelerates {@code DensityFunctions$Ap2.fillArray} for ADD and non-short-circuiting MUL using MKL VML.
     * Uses VarHandle lookup on the package-private {@code TwoArgumentSimpleFunction.Type} enum for zero reflection overhead.
     */
    public static boolean tryFillAp2Array(
            Object ap2Instance,
            double[] array,
            DensityFunction arg1,
            DensityFunction arg2,
            DensityFunction.ContextProvider ctx) {
        if (VH_AP2_TYPE == null || ap2Instance == null || array == null || array.length < 16) {
            return false;
        }
        Object opType = VH_AP2_TYPE.get(ap2Instance);
        if (opType == AP2_ENUM_ADD) {
            fillAp2BinaryArray(array, arg1, arg2, true, ctx);
            return true;
        }
        if (opType == AP2_ENUM_MUL && (arg1.minValue() > 0.0D || arg1.maxValue() < 0.0D)) {
            fillAp2BinaryArray(array, arg1, arg2, false, ctx);
            return true;
        }
        return false;
    }

    public static void fillAp2BinaryArray(
            double[] array,
            DensityFunction arg1,
            DensityFunction arg2,
            boolean isAdd,
            DensityFunction.ContextProvider ctx) {
        int n = array.length;
        arg1.fillArray(array, ctx);
        double[] rhs = new double[n];
        arg2.fillArray(rhs, ctx);
        if (isAdd) {
            MklWorldMath.vdAddBatch(array, rhs, array, n);
        } else {
            MklWorldMath.vdMulBatch(array, rhs, array, n);
        }
    }

    /**
     * Pre-evaluates all 256 (16x16) columns of {@code surfaceNoise} and {@code surfaceSecondaryNoise}
     * at the start of {@code SurfaceSystem.buildSurface} in TWO vectorized MKL VML/BLAS batches.
     */
    public static void beginSurfaceChunk(
            Object surfaceSystem,
            NormalNoise surfaceNoise,
            NormalNoise secondaryNoise,
            PositionalRandomFactory noiseRandom,
            int chunkMinX,
            int chunkMinZ) {
        if (!REFLECTION_READY || surfaceNoise == null || secondaryNoise == null || noiseRandom == null) {
            return;
        }
        BatchBuffers buf = TL_BUFFERS.get();
        buf.ensure(256);
        for (int lz = 0; lz < 16; lz++) {
            double wz = chunkMinZ + lz;
            int row = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int idx = row | lx;
                buf.xs[idx] = chunkMinX + lx;
                buf.ys[idx] = 0.0D;
                buf.zs[idx] = wz;
            }
        }

        double[] depthNoise = new double[256];
        SurfaceChunkCache cache = TL_SURFACE.get();
        boolean ok1 = evalNormalNoiseBatch(surfaceNoise, buf.xs, buf.ys, buf.zs, depthNoise, 256);
        boolean ok2 = evalNormalNoiseBatch(secondaryNoise, buf.xs, buf.ys, buf.zs, cache.surfaceSecondaries, 256);
        if (!ok1 || !ok2) {
            cache.valid = false;
            return;
        }
        for (int lz = 0; lz < 16; lz++) {
            int wz = chunkMinZ + lz;
            int row = lz << 4;
            for (int lx = 0; lx < 16; lx++) {
                int idx = row | lx;
                int wx = chunkMinX + lx;
                cache.surfaceDepths[idx] = (int) (depthNoise[idx] * 2.75D + 3.0D + noiseRandom.at(wx, 0, wz).nextDouble() * 0.25D);
            }
        }
        cache.activeSystem = surfaceSystem;
        cache.minX = chunkMinX;
        cache.minZ = chunkMinZ;
        cache.valid = true;
    }

    public static void endSurfaceChunk() {
        SurfaceChunkCache cache = TL_SURFACE.get();
        cache.valid = false;
        cache.activeSystem = null;
    }

    public static Integer lookupPrecomputedSurfaceDepth(Object surfaceSystem, int wx, int wz) {
        SurfaceChunkCache cache = TL_SURFACE.get();
        if (!cache.valid || cache.activeSystem != surfaceSystem) return null;
        int lx = wx - cache.minX;
        int lz = wz - cache.minZ;
        if ((lx | lz) < 0 || lx >= 16 || lz >= 16) return null;
        return cache.surfaceDepths[(lz << 4) | lx];
    }

    public static Double lookupPrecomputedSurfaceSecondary(Object surfaceSystem, int wx, int wz) {
        SurfaceChunkCache cache = TL_SURFACE.get();
        if (!cache.valid || cache.activeSystem != surfaceSystem) return null;
        int lx = wx - cache.minX;
        int lz = wz - cache.minZ;
        if ((lx | lz) < 0 || lx >= 16 || lz >= 16) return null;
        return cache.surfaceSecondaries[(lz << 4) | lx];
    }
}
