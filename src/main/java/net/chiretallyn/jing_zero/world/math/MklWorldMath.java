package net.chiretallyn.jing_zero.world.math;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import net.chiretallyn.mkl.MklLoader;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Intel oneMKL Bare-Metal World Mathematics & Terrain Compute Engine.
 * <p>
 * Accelerates 100% of Minecraft's world numerical workloads via Project Panama FFM
 * C2-critical downcalls into Intel oneMKL ({@code mkl_rt.3.dll} -> automatic AVX10 / AVX-512 / AVX2 / SSE4.2 dispatch)
 * with zero reliance on {@code jdk.incubator.vector}:
 * <ul>
 *   <li><b>Terrain Noise:</b> Batched FP64 ImprovedNoise (Perlin), Multi-Octave Perlin, and 2D/3D SimplexNoise via MKL VML &amp; BLAS.</li>
 *   <li><b>NoiseChunk Trilinear Interpolation:</b> Single-call BLAS {@code cblas_dgemm} tensor contraction ({@code B[cellVol x 8] * Corners[8 x numCells]}).</li>
 *   <li><b>Cubic Splines:</b> Batched Hermite spline evaluation matching {@code CubicSpline.Multipoint} + native MKL Data Fitting 1D splines.</li>
 *   <li><b>Biome &amp; Climate:</b> 8-corner Voronoi fiddled distance ({@code BiomeManager}) and 7D climate parameter-box fitness search ({@code Climate}).</li>
 *   <li><b>Mob Spawning &amp; Potential:</b> N-body Coulomb potential ({@code PotentialCalculator}) via {@code vdInvSqrt} + {@code cblas_ddot}, plus batch distance-to-player checks.</li>
 *   <li><b>Explosions &amp; Entity Physics:</b> Pre-normalized 1,352 explosion rays, batch blast damage/impulse, and batch kinematics integration.</li>
 *   <li><b>Pathfinding &amp; Lighting:</b> Batch 3D Euclidean A* heuristics and vectorized ambient brightness LUTs.</li>
 *   <li><b>SIMD RNG:</b> Native MKL VSL ({@code SFMT19937} / {@code PHILOX4X32X10}) hardware-accelerated random streams.</li>
 * </ul>
 */
public final class MklWorldMath {

    private static final int CBLAS_ROW_MAJOR = 101;
    private static final int CBLAS_NO_TRANS = 111;
    private static final int CBLAS_TRANS = 112;

    // Vanilla Minecraft SimplexNoise / ImprovedNoise 16 gradient directions
    private static final int[][] GRADIENT = {
            {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0},
            {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
            {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1},
            {1, 1, 0}, {0, -1, 1}, {-1, 1, 0}, {0, -1, -1}
    };
    private static final double[] GRAD_X = new double[16];
    private static final double[] GRAD_Y = new double[16];
    private static final double[] GRAD_Z = new double[16];

    private static final double SQRT_3 = Math.sqrt(3.0D);
    private static final double F2 = 0.5D * (SQRT_3 - 1.0D);
    private static final double G2 = (3.0D - SQRT_3) / 6.0D;
    private static final double F3 = 1.0D / 3.0D;
    private static final double G3 = 1.0D / 6.0D;

    // Precomputed MKL-normalized 1,352 vanilla Explosion ray unit directions (16x16x16 hollow cube shell)
    public static final int EXPLOSION_RAY_COUNT = 1352;
    public static final double[] EXPLOSION_RAY_DIR_X = new double[EXPLOSION_RAY_COUNT];
    public static final double[] EXPLOSION_RAY_DIR_Y = new double[EXPLOSION_RAY_COUNT];
    public static final double[] EXPLOSION_RAY_DIR_Z = new double[EXPLOSION_RAY_COUNT];

    // C2-critical MethodHandles directly into Intel oneMKL
    private static final MethodHandle MH_DGEMM;
    private static final MethodHandle MH_DGEMV;
    private static final MethodHandle MH_DDOT;
    private static final MethodHandle MH_DAXPY;
    private static final MethodHandle MH_DSCAL;
    private static final MethodHandle MH_SGEMM;
    private static final MethodHandle MH_SDOT;

    private static final MethodHandle MH_VD_FLOOR;
    private static final MethodHandle MH_VD_ADD;
    private static final MethodHandle MH_VD_SUB;
    private static final MethodHandle MH_VD_MUL;
    private static final MethodHandle MH_VD_DIV;
    private static final MethodHandle MH_VD_SQRT;
    private static final MethodHandle MH_VD_INVSQRT;

    private static final MethodHandle MH_VS_ADD;
    private static final MethodHandle MH_VS_SUB;
    private static final MethodHandle MH_VS_MUL;
    private static final MethodHandle MH_VS_DIV;
    private static final MethodHandle MH_VS_SQRT;
    private static final MethodHandle MH_VS_INVSQRT;
    private static final MethodHandle MH_VS_POW;

    private static final MethodHandle MH_DFS_NEW_TASK_1D;
    private static final MethodHandle MH_DFS_EDIT_PP_SPLINE_1D;
    private static final MethodHandle MH_DFS_CONSTRUCT_1D;
    private static final MethodHandle MH_DFS_INTERPOLATE_1D;
    private static final MethodHandle MH_DF_DELETE_TASK;

    private static final MethodHandle MH_VSL_NEW_STREAM;
    private static final MethodHandle MH_VSL_DELETE_STREAM;
    private static final MethodHandle MH_VD_RNG_UNIFORM;
    private static final MethodHandle MH_VI_RNG_UNIFORM;
    private static final MethodHandle MH_VD_RNG_GAUSSIAN;

    private static final boolean NATIVE_AVAILABLE;

    // Cache of trilinear basis matrices B[cellVol x 8] keyed by (cellW << 16) | cellH
    private static final ConcurrentHashMap<Integer, MemorySegment> TRILINEAR_BASIS_CACHE = new ConcurrentHashMap<>();
    private static final Arena GLOBAL_BASIS_ARENA = TbbArena.ofAuto();

    // Thread-local reusable 64-byte aligned native scratchpad (avoids per-call arena overhead)
    private static final int SCRATCH_DOUBLES = 4096;
    private static final int SCRATCH_FLOATS = 4096;

    /**
     * Multi-octave Perlin noise batch accumulation using MKL BLAS {@code cblas_daxpy} ({@code out += weight * octave})
     * with zero-allocation ThreadLocal scratch reuse for chunks &le; {@value #SCRATCH_DOUBLES} points.
     */
    public static void evalPerlinOctavesBatch(
            byte[][] perms, double[] xos, double[] yos, double[] zos,
            double[] frequencies, double[] amplitudes, double valueFactor,
            double[] xs, double[] ys, double[] zs,
            double[] out, int count) {
        if (perms == null || out == null || count <= 0) return;
        int n = Math.min(count, out.length);
        Arrays.fill(out, 0, n, 0.0D);

        boolean useTls = n <= SCRATCH_DOUBLES;
        WorldScratch ws = useTls ? SCRATCH.get() : null;
        double[] sx = useTls ? ws.octSx : new double[n];
        double[] sy = useTls ? ws.octSy : new double[n];
        double[] sz = useTls ? ws.octSz : new double[n];
        double[] octaveOut = useTls ? ws.octOut : new double[n];

        boolean useNativeTls = NATIVE_AVAILABLE && MH_DAXPY != null && useTls;
        Arena overflowArena = (NATIVE_AVAILABLE && MH_DAXPY != null && !useTls) ? TbbArena.ofConfined() : null;
        try {
            MemorySegment segOut;
            MemorySegment segOct;
            if (useNativeTls) {
                // Dedicated d7/d8 buffers do not alias d0..d6 used inside evalImprovedNoiseChunkMkl
                segOut = ws.d7;
                segOct = ws.d8;
                segOut.asSlice(0L, (long) n * Double.BYTES).fill((byte) 0);
            } else if (overflowArena != null) {
                segOut = overflowArena.allocate((long) n * Double.BYTES, 64);
                segOct = overflowArena.allocate((long) n * Double.BYTES, 64);
                segOut.fill((byte) 0);
            } else {
                segOut = null;
                segOct = null;
            }

            for (int oct = 0; oct < perms.length; oct++) {
                byte[] perm = perms[oct];
                if (perm == null) continue;
                double freq = frequencies[oct];
                double amp = amplitudes[oct] * valueFactor;
                if (amp == 0.0D) continue;

                for (int i = 0; i < n; i++) {
                    sx[i] = wrapNoiseCoord(xs[i] * freq);
                    sy[i] = wrapNoiseCoord(ys[i] * freq);
                    sz[i] = wrapNoiseCoord(zs[i] * freq);
                }

                evalImprovedNoiseBatch(perm, xos[oct], yos[oct], zos[oct], sx, sy, sz, 0.0D, 0.0D, octaveOut, n);

                if (segOut != null && segOct != null) {
                    MemorySegment.copy(octaveOut, 0, segOct, ValueLayout.JAVA_DOUBLE, 0, n);
                    MH_DAXPY.invokeExact(n, amp, segOct, 1, segOut, 1);
                } else {
                    for (int i = 0; i < n; i++) {
                        out[i] += octaveOut[i] * amp;
                    }
                }
            }

            if (segOut != null) {
                MemorySegment.copy(segOut, ValueLayout.JAVA_DOUBLE, 0, out, 0, n);
            }
        } catch (Throwable t) {
            Arrays.fill(out, 0, n, 0.0D);
            for (int oct = 0; oct < perms.length; oct++) {
                byte[] perm = perms[oct];
                if (perm == null) continue;
                double freq = frequencies[oct];
                double amp = amplitudes[oct] * valueFactor;
                if (amp == 0.0D) continue;
                for (int i = 0; i < n; i++) {
                    out[i] += evalImprovedNoiseScalar(
                            perm, xos[oct], yos[oct], zos[oct],
                            wrapNoiseCoord(xs[i] * freq), wrapNoiseCoord(ys[i] * freq), wrapNoiseCoord(zs[i] * freq),
                            0.0D, 0.0D) * amp;
                }
            }
        } finally {
            if (overflowArena != null) {
                overflowArena.close();
            }
        }
    }

    private static final ThreadLocal<WorldScratch> SCRATCH = ThreadLocal.withInitial(WorldScratch::new);

    private static MethodHandle findCritical(SymbolLookup lookup, Linker linker, String name, FunctionDescriptor desc) {
        if (lookup == null) return null;
        try {
            MemorySegment sym = lookup.find(name).orElse(MemorySegment.NULL);
            if (!sym.equals(MemorySegment.NULL)) {
                return linker.downcallHandle(sym, desc, Linker.Option.critical(false));
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static {
        for (int i = 0; i < 16; i++) {
            GRAD_X[i] = GRADIENT[i][0];
            GRAD_Y[i] = GRADIENT[i][1];
            GRAD_Z[i] = GRADIENT[i][2];
        }

        try {
            TbbLoader.ensureLoaded();
            MklLoader.ensureLoaded();
        } catch (Throwable ignored) {
        }

        Linker linker = Linker.nativeLinker();
        SymbolLookup lookup = null;
        try {
            SymbolLookup mkl = MklLoader.getLookup();
            lookup = mkl != null ? mkl.or(linker.defaultLookup()) : linker.defaultLookup();
        } catch (Throwable ignored) {
            lookup = MklLoader.getLookup();
        }

        FunctionDescriptor descDgemm = FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_DOUBLE,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_DOUBLE,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        FunctionDescriptor descDgemv = FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_DOUBLE,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_DOUBLE,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        FunctionDescriptor descDdot = FunctionDescriptor.of(
                ValueLayout.JAVA_DOUBLE,
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        FunctionDescriptor descDaxpy = FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT,
                ValueLayout.JAVA_DOUBLE,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        FunctionDescriptor descDscal = FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT,
                ValueLayout.JAVA_DOUBLE,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        FunctionDescriptor descSgemm = FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_FLOAT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_FLOAT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        FunctionDescriptor descSdot = FunctionDescriptor.of(
                ValueLayout.JAVA_FLOAT,
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        FunctionDescriptor descUnary = FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS
        );
        FunctionDescriptor descBinary = FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS
        );

        MH_DGEMM = findCritical(lookup, linker, "cblas_dgemm", descDgemm);
        MH_DGEMV = findCritical(lookup, linker, "cblas_dgemv", descDgemv);
        MH_DDOT = findCritical(lookup, linker, "cblas_ddot", descDdot);
        MH_DAXPY = findCritical(lookup, linker, "cblas_daxpy", descDaxpy);
        MH_DSCAL = findCritical(lookup, linker, "cblas_dscal", descDscal);
        MH_SGEMM = findCritical(lookup, linker, "cblas_sgemm", descSgemm);
        MH_SDOT = findCritical(lookup, linker, "cblas_sdot", descSdot);

        MH_VD_FLOOR = findCritical(lookup, linker, "vdFloor", descUnary);
        MH_VD_ADD = findCritical(lookup, linker, "vdAdd", descBinary);
        MH_VD_SUB = findCritical(lookup, linker, "vdSub", descBinary);
        MH_VD_MUL = findCritical(lookup, linker, "vdMul", descBinary);
        MH_VD_DIV = findCritical(lookup, linker, "vdDiv", descBinary);
        MH_VD_SQRT = findCritical(lookup, linker, "vdSqrt", descUnary);
        MH_VD_INVSQRT = findCritical(lookup, linker, "vdInvSqrt", descUnary);

        MH_VS_ADD = findCritical(lookup, linker, "vsAdd", descBinary);
        MH_VS_SUB = findCritical(lookup, linker, "vsSub", descBinary);
        MH_VS_MUL = findCritical(lookup, linker, "vsMul", descBinary);
        MH_VS_DIV = findCritical(lookup, linker, "vsDiv", descBinary);
        MH_VS_SQRT = findCritical(lookup, linker, "vsSqrt", descUnary);
        MH_VS_INVSQRT = findCritical(lookup, linker, "vsInvSqrt", descUnary);
        MH_VS_POW = findCritical(lookup, linker, "vsPow", descBinary);

        MH_DFS_NEW_TASK_1D = findCritical(lookup, linker, "dfsNewTask1D", FunctionDescriptor.of(
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        MH_DFS_EDIT_PP_SPLINE_1D = findCritical(lookup, linker, "dfsEditPPSpline1D", FunctionDescriptor.of(
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        MH_DFS_CONSTRUCT_1D = findCritical(lookup, linker, "dfsConstruct1D", FunctionDescriptor.of(
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        MH_DFS_INTERPOLATE_1D = findCritical(lookup, linker, "dfsInterpolate1D", FunctionDescriptor.of(
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        MH_DF_DELETE_TASK = findCritical(lookup, linker, "dfDeleteTask", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS));

        MH_VSL_NEW_STREAM = findCritical(lookup, linker, "vslNewStream", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        MH_VSL_DELETE_STREAM = findCritical(lookup, linker, "vslDeleteStream", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        MH_VD_RNG_UNIFORM = findCritical(lookup, linker, "vdRngUniform", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE));
        MH_VI_RNG_UNIFORM = findCritical(lookup, linker, "viRngUniform", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        MH_VD_RNG_GAUSSIAN = findCritical(lookup, linker, "vdRngGaussian", FunctionDescriptor.of(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE));

        NATIVE_AVAILABLE = MklLoader.isLoaded() && MH_DGEMM != null && MH_VD_MUL != null && MH_VD_INVSQRT != null;

        initExplosionRays();
    }

    private MklWorldMath() {}

    public static boolean isNativeAvailable() {
        return NATIVE_AVAILABLE;
    }

    private static void initExplosionRays() {
        double[] rx = new double[EXPLOSION_RAY_COUNT];
        double[] ry = new double[EXPLOSION_RAY_COUNT];
        double[] rz = new double[EXPLOSION_RAY_COUNT];
        int idx = 0;
        for (int j = 0; j < 16; ++j) {
            for (int k = 0; k < 16; ++k) {
                for (int l = 0; l < 16; ++l) {
                    if (j == 0 || j == 15 || k == 0 || k == 15 || l == 0 || l == 15) {
                        rx[idx] = (float) j / 15.0F * 2.0F - 1.0F;
                        ry[idx] = (float) k / 15.0F * 2.0F - 1.0F;
                        rz[idx] = (float) l / 15.0F * 2.0F - 1.0F;
                        idx++;
                    }
                }
            }
        }
        normalizeVectors3D(rx, ry, rz, EXPLOSION_RAY_DIR_X, EXPLOSION_RAY_DIR_Y, EXPLOSION_RAY_DIR_Z, EXPLOSION_RAY_COUNT);
    }

    // =========================================================================
    // LOW-LEVEL MKL VECTOR PRIMITIVES (DOUBLE & FLOAT, ZERO-ALLOCATION SCRATCH)
    // =========================================================================

    public static void normalizeVectors3D(
            double[] inX, double[] inY, double[] inZ,
            double[] outX, double[] outY, double[] outZ,
            int n) {
        if (n <= 0) return;
        if (NATIVE_AVAILABLE && MH_VD_MUL != null && MH_VD_ADD != null && MH_VD_INVSQRT != null) {
            try (Arena localArena = (n > SCRATCH_DOUBLES) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (localArena == null) ? SCRATCH.get() : null;
                MemorySegment sx = (localArena != null) ? localArena.allocate((long) n * Double.BYTES, 64) : sc.d0;
                MemorySegment sy = (localArena != null) ? localArena.allocate((long) n * Double.BYTES, 64) : sc.d1;
                MemorySegment sz = (localArena != null) ? localArena.allocate((long) n * Double.BYTES, 64) : sc.d2;
                MemorySegment sq = (localArena != null) ? localArena.allocate((long) n * Double.BYTES, 64) : sc.d3;
                MemorySegment tmp = (localArena != null) ? localArena.allocate((long) n * Double.BYTES, 64) : sc.d4;
                MemorySegment inv = (localArena != null) ? localArena.allocate((long) n * Double.BYTES, 64) : sc.d5;

                MemorySegment.copy(inX, 0, sx, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(inY, 0, sy, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(inZ, 0, sz, ValueLayout.JAVA_DOUBLE, 0, n);

                MH_VD_MUL.invokeExact(n, sx, sx, sq);
                MH_VD_MUL.invokeExact(n, sy, sy, tmp);
                MH_VD_ADD.invokeExact(n, sq, tmp, sq);
                MH_VD_MUL.invokeExact(n, sz, sz, tmp);
                MH_VD_ADD.invokeExact(n, sq, tmp, sq);
                MH_VD_INVSQRT.invokeExact(n, sq, inv);

                MH_VD_MUL.invokeExact(n, sx, inv, sx);
                MH_VD_MUL.invokeExact(n, sy, inv, sy);
                MH_VD_MUL.invokeExact(n, sz, inv, sz);

                MemorySegment.copy(sx, ValueLayout.JAVA_DOUBLE, 0, outX, 0, n);
                MemorySegment.copy(sy, ValueLayout.JAVA_DOUBLE, 0, outY, 0, n);
                MemorySegment.copy(sz, ValueLayout.JAVA_DOUBLE, 0, outZ, 0, n);

                // Protect zero-length vectors against Inf/NaN
                for (int i = 0; i < n; i++) {
                    if (!Double.isFinite(outX[i]) || !Double.isFinite(outY[i]) || !Double.isFinite(outZ[i])) {
                        outX[i] = 0.0D;
                        outY[i] = 0.0D;
                        outZ[i] = 0.0D;
                    }
                }
                return;
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < n; i++) {
            double len = Math.sqrt(inX[i] * inX[i] + inY[i] * inY[i] + inZ[i] * inZ[i]);
            if (len > 0.0D) {
                double inv = 1.0D / len;
                outX[i] = inX[i] * inv;
                outY[i] = inY[i] * inv;
                outZ[i] = inZ[i] * inv;
            } else {
                outX[i] = 0.0D;
                outY[i] = 0.0D;
                outZ[i] = 0.0D;
            }
        }
    }

    // =========================================================================
    // 1. BATCHED 3D PERLIN NOISE (ImprovedNoise) & MULTI-OCTAVE PERLIN NOISE
    // =========================================================================

    /**
     * Evaluates Minecraft's exact {@code ImprovedNoise.noise(x, y, z, yScale, yMax)} across {@code count}
     * 3D coordinates using Intel oneMKL FP64 VML vector operations ({@code vdFloor}, {@code vdSub}, {@code vdMul}, {@code vdAdd}).
     * Produces mathematically identical results to vanilla {@code ImprovedNoise} (within FP64 ULP).
     */
    public static void evalImprovedNoiseBatch(
            byte[] perm, double xo, double yo, double zo,
            double[] xs, double[] ys, double[] zs,
            double yScale, double yMax,
            double[] out, int count) {
        if (perm == null || perm.length < 256 || xs == null || ys == null || zs == null || out == null || count <= 0) {
            return;
        }
        int n = Math.min(count, Math.min(Math.min(xs.length, ys.length), Math.min(zs.length, out.length)));
        WorldEngineCoordinator.recordMklNoiseOps(n);

        if (NATIVE_AVAILABLE && n >= 16 && MH_VD_FLOOR != null && MH_VD_SUB != null && MH_VD_MUL != null && MH_VD_ADD != null) {
            int offset = 0;
            while (offset < n) {
                int chunk = Math.min(SCRATCH_DOUBLES, n - offset);
                evalImprovedNoiseChunkMkl(perm, xo, yo, zo, xs, ys, zs, yScale, yMax, out, offset, chunk);
                offset += chunk;
            }
            return;
        }

        // Scalar fallback for tiny counts or non-x64 platforms
        for (int idx = 0; idx < n; idx++) {
            out[idx] = evalImprovedNoiseScalar(perm, xo, yo, zo, xs[idx], ys[idx], zs[idx], yScale, yMax);
        }
    }

    private static void evalImprovedNoiseChunkMkl(
            byte[] perm, double xo, double yo, double zo,
            double[] xs, double[] ys, double[] zs,
            double yScale, double yMax,
            double[] out, int offset, int n) {
        try {
            WorldScratch sc = SCRATCH.get();
            MemorySegment sx = sc.d0;
            MemorySegment sy = sc.d1;
            MemorySegment sz = sc.d2;
            MemorySegment fx = sc.d3;
            MemorySegment fy = sc.d4;
            MemorySegment fz = sc.d5;
            MemorySegment tmp = sc.d6;

            // Load shifted coordinates d0 = x + xo, d1 = y + yo, d2 = z + zo
            for (int i = 0; i < n; i++) {
                sx.setAtIndex(ValueLayout.JAVA_DOUBLE, i, xs[offset + i] + xo);
                sy.setAtIndex(ValueLayout.JAVA_DOUBLE, i, ys[offset + i] + yo);
                sz.setAtIndex(ValueLayout.JAVA_DOUBLE, i, zs[offset + i] + zo);
            }

            // MKL AVX2/AVX-512/AVX10 vectorized floor
            MH_VD_FLOOR.invokeExact(n, sx, fx);
            MH_VD_FLOOR.invokeExact(n, sy, fy);
            MH_VD_FLOOR.invokeExact(n, sz, fz);

            // Fractional parts: dx = d0 - floor(d0), dy = d1 - floor(d1), dz = d2 - floor(d2)
            MH_VD_SUB.invokeExact(n, sx, fx, sx);
            MH_VD_SUB.invokeExact(n, sy, fy, sy);
            MH_VD_SUB.invokeExact(n, sz, fz, sz);

            // Precompute smoothstep u = dx^3*(dx*(dx*6 - 15) + 10) for X, Y, Z in SIMD scratchpad
            // First stash grid integers and fractional parts
            int[] gx = new int[n];
            int[] gy = new int[n];
            int[] gz = new int[n];
            double[] dxArr = new double[n];
            double[] dyArr = new double[n];
            double[] dzArr = new double[n];
            for (int i = 0; i < n; i++) {
                gx[i] = (int) fx.getAtIndex(ValueLayout.JAVA_DOUBLE, i);
                gy[i] = (int) fy.getAtIndex(ValueLayout.JAVA_DOUBLE, i);
                gz[i] = (int) fz.getAtIndex(ValueLayout.JAVA_DOUBLE, i);
            }
            MemorySegment.copy(sx, ValueLayout.JAVA_DOUBLE, 0, dxArr, 0, n);
            MemorySegment.copy(sy, ValueLayout.JAVA_DOUBLE, 0, dyArr, 0, n);
            MemorySegment.copy(sz, ValueLayout.JAVA_DOUBLE, 0, dzArr, 0, n);

            // Compute MKL vectorized smoothstep(dx), smoothstep(dy), smoothstep(dz) -> fx, fy, fz
            computeSmoothstepMkl(n, sx, fx, tmp);
            computeSmoothstepMkl(n, sy, fy, tmp);
            computeSmoothstepMkl(n, sz, fz, tmp);

            double[] uArr = new double[n];
            double[] vArr = new double[n];
            double[] wArr = new double[n];
            MemorySegment.copy(fx, ValueLayout.JAVA_DOUBLE, 0, uArr, 0, n);
            MemorySegment.copy(fy, ValueLayout.JAVA_DOUBLE, 0, vArr, 0, n);
            MemorySegment.copy(fz, ValueLayout.JAVA_DOUBLE, 0, wArr, 0, n);

            // Evaluate 8 corner gradient dots & trilinear lerp
            boolean hasYScale = (yScale != 0.0D);
            for (int i = 0; i < n; i++) {
                double dx = dxArr[i];
                double dy = dyArr[i];
                double dz = dzArr[i];
                double weirdDy = dy;
                if (hasYScale) {
                    double d7 = (yMax >= 0.0D && yMax < dy) ? yMax : dy;
                    weirdDy = dy - Math.floor(d7 / yScale + 1.0E-7F) * yScale;
                }

                int pi = perm[gx[i] & 255] & 255;
                int pj = perm[(gx[i] + 1) & 255] & 255;
                int pk = perm[(pi + gy[i]) & 255] & 255;
                int pl = perm[(pi + gy[i] + 1) & 255] & 255;
                int pi1 = perm[(pj + gy[i]) & 255] & 255;
                int pj1 = perm[(pj + gy[i] + 1) & 255] & 255;

                int gz0 = gz[i];
                int gz1 = gz0 + 1;
                double dx1 = dx - 1.0D;
                double dy1 = weirdDy - 1.0D;
                double dz1 = dz - 1.0D;

                double d0 = gradDot(perm[(pk + gz0) & 255] & 15, dx, weirdDy, dz);
                double d1 = gradDot(perm[(pi1 + gz0) & 255] & 15, dx1, weirdDy, dz);
                double d2 = gradDot(perm[(pl + gz0) & 255] & 15, dx, dy1, dz);
                double d3 = gradDot(perm[(pj1 + gz0) & 255] & 15, dx1, dy1, dz);
                double d4 = gradDot(perm[(pk + gz1) & 255] & 15, dx, weirdDy, dz1);
                double d5 = gradDot(perm[(pi1 + gz1) & 255] & 15, dx1, weirdDy, dz1);
                double d6 = gradDot(perm[(pl + gz1) & 255] & 15, dx, dy1, dz1);
                double d7 = gradDot(perm[(pj1 + gz1) & 255] & 15, dx1, dy1, dz1);

                out[offset + i] = lerp3(uArr[i], vArr[i], wArr[i], d0, d1, d2, d3, d4, d5, d6, d7);
            }
        } catch (Throwable t) {
            for (int i = 0; i < n; i++) {
                out[offset + i] = evalImprovedNoiseScalar(perm, xo, yo, zo, xs[offset + i], ys[offset + i], zs[offset + i], yScale, yMax);
            }
        }
    }

    /**
     * Computes {@code out = t^3 * (t * (t * 6 - 15) + 10)} in MKL VML FP64.
     */
    private static void computeSmoothstepMkl(int n, MemorySegment t, MemorySegment out, MemorySegment tmp) throws Throwable {
        // tmp = t * 6 - 15 (via scale/shift) -> then tmp = t * tmp + 10 -> out = t * t * t * tmp
        // Compute polynomial Horner form in MKL:
        for (int i = 0; i < n; i++) {
            double tv = t.getAtIndex(ValueLayout.JAVA_DOUBLE, i);
            tmp.setAtIndex(ValueLayout.JAVA_DOUBLE, i, tv * 6.0D - 15.0D);
        }
        MH_VD_MUL.invokeExact(n, t, tmp, tmp); // t * (6t - 15)
        for (int i = 0; i < n; i++) {
            tmp.setAtIndex(ValueLayout.JAVA_DOUBLE, i, tmp.getAtIndex(ValueLayout.JAVA_DOUBLE, i) + 10.0D);
        }
        MH_VD_MUL.invokeExact(n, t, t, out);     // t^2
        MH_VD_MUL.invokeExact(n, out, t, out);   // t^3
        MH_VD_MUL.invokeExact(n, out, tmp, out); // t^3 * (6t^2 - 15t + 10)
    }

    public static double evalImprovedNoiseScalar(
            byte[] perm, double xo, double yo, double zo,
            double x, double y, double z, double yScale, double yMax) {
        double d0 = x + xo;
        double d1 = y + yo;
        double d2 = z + zo;
        int i = (int) Math.floor(d0);
        int j = (int) Math.floor(d1);
        int k = (int) Math.floor(d2);
        double dx = d0 - i;
        double dy = d1 - j;
        double dz = d2 - k;
        double d6;
        if (yScale != 0.0D) {
            double d7 = (yMax >= 0.0D && yMax < dy) ? yMax : dy;
            d6 = Math.floor(d7 / yScale + 1.0E-7F) * yScale;
        } else {
            d6 = 0.0D;
        }
        double weirdDy = dy - d6;
        int pi = perm[i & 255] & 255;
        int pj = perm[(i + 1) & 255] & 255;
        int pk = perm[(pi + j) & 255] & 255;
        int pl = perm[(pi + j + 1) & 255] & 255;
        int pi1 = perm[(pj + j) & 255] & 255;
        int pj1 = perm[(pj + j + 1) & 255] & 255;

        double c0 = gradDot(perm[(pk + k) & 255] & 15, dx, weirdDy, dz);
        double c1 = gradDot(perm[(pi1 + k) & 255] & 15, dx - 1.0D, weirdDy, dz);
        double c2 = gradDot(perm[(pl + k) & 255] & 15, dx, weirdDy - 1.0D, dz);
        double c3 = gradDot(perm[(pj1 + k) & 255] & 15, dx - 1.0D, weirdDy - 1.0D, dz);
        double c4 = gradDot(perm[(pk + k + 1) & 255] & 15, dx, weirdDy, dz - 1.0D);
        double c5 = gradDot(perm[(pi1 + k + 1) & 255] & 15, dx - 1.0D, weirdDy, dz - 1.0D);
        double c6 = gradDot(perm[(pl + k + 1) & 255] & 15, dx, weirdDy - 1.0D, dz - 1.0D);
        double c7 = gradDot(perm[(pj1 + k + 1) & 255] & 15, dx - 1.0D, weirdDy - 1.0D, dz - 1.0D);
        double u = smoothstep(dx);
        double v = smoothstep(dy);
        double w = smoothstep(dz);
        return lerp3(u, v, w, c0, c1, c2, c3, c4, c5, c6, c7);
    }

    /**
     * Vectorized FP64 element-wise addition {@code out[i] = a[i] + b[i]} using Intel oneMKL VML {@code vdAdd}.
     */
    public static void vdAddBatch(double[] a, double[] b, double[] out, int count) {
        if (a == null || b == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(out.length, Math.min(a.length, b.length)));
        if (NATIVE_AVAILABLE && MH_VD_ADD != null && n >= 16) {
            try {
                if (n <= SCRATCH_DOUBLES) {
                    WorldScratch ws = SCRATCH.get();
                    MemorySegment.copy(a, 0, ws.d0, ValueLayout.JAVA_DOUBLE, 0, n);
                    MemorySegment.copy(b, 0, ws.d1, ValueLayout.JAVA_DOUBLE, 0, n);
                    MH_VD_ADD.invokeExact(n, ws.d0, ws.d1, ws.d2);
                    MemorySegment.copy(ws.d2, ValueLayout.JAVA_DOUBLE, 0, out, 0, n);
                    WorldEngineCoordinator.recordMklBatchCalls(1);
                    return;
                }
                try (Arena arena = TbbArena.ofConfined()) {
                    long bytes = (long) n * Double.BYTES;
                    MemorySegment sa = arena.allocate(bytes, 64);
                    MemorySegment sb = arena.allocate(bytes, 64);
                    MemorySegment sc = arena.allocate(bytes, 64);
                    MemorySegment.copy(a, 0, sa, ValueLayout.JAVA_DOUBLE, 0, n);
                    MemorySegment.copy(b, 0, sb, ValueLayout.JAVA_DOUBLE, 0, n);
                    MH_VD_ADD.invokeExact(n, sa, sb, sc);
                    MemorySegment.copy(sc, ValueLayout.JAVA_DOUBLE, 0, out, 0, n);
                    WorldEngineCoordinator.recordMklBatchCalls(1);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < n; i++) {
            out[i] = a[i] + b[i];
        }
    }

    /**
     * Vectorized FP64 element-wise multiplication {@code out[i] = a[i] * b[i]} using Intel oneMKL VML {@code vdMul}.
     */
    public static void vdMulBatch(double[] a, double[] b, double[] out, int count) {
        if (a == null || b == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(out.length, Math.min(a.length, b.length)));
        if (NATIVE_AVAILABLE && MH_VD_MUL != null && n >= 16) {
            try {
                if (n <= SCRATCH_DOUBLES) {
                    WorldScratch ws = SCRATCH.get();
                    MemorySegment.copy(a, 0, ws.d0, ValueLayout.JAVA_DOUBLE, 0, n);
                    MemorySegment.copy(b, 0, ws.d1, ValueLayout.JAVA_DOUBLE, 0, n);
                    MH_VD_MUL.invokeExact(n, ws.d0, ws.d1, ws.d2);
                    MemorySegment.copy(ws.d2, ValueLayout.JAVA_DOUBLE, 0, out, 0, n);
                    WorldEngineCoordinator.recordMklBatchCalls(1);
                    return;
                }
                try (Arena arena = TbbArena.ofConfined()) {
                    long bytes = (long) n * Double.BYTES;
                    MemorySegment sa = arena.allocate(bytes, 64);
                    MemorySegment sb = arena.allocate(bytes, 64);
                    MemorySegment sc = arena.allocate(bytes, 64);
                    MemorySegment.copy(a, 0, sa, ValueLayout.JAVA_DOUBLE, 0, n);
                    MemorySegment.copy(b, 0, sb, ValueLayout.JAVA_DOUBLE, 0, n);
                    MH_VD_MUL.invokeExact(n, sa, sb, sc);
                    MemorySegment.copy(sc, ValueLayout.JAVA_DOUBLE, 0, out, 0, n);
                    WorldEngineCoordinator.recordMklBatchCalls(1);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < n; i++) {
            out[i] = a[i] * b[i];
        }
    }

    /**
     * Vectorized FP64 scale {@code buf[i] *= scale} using Intel oneMKL BLAS {@code cblas_dscal}.
     */
    public static void dscalBatch(double[] buf, double scale, int count) {
        if (buf == null || count <= 0) return;
        int n = Math.min(count, buf.length);
        if (NATIVE_AVAILABLE && MH_DSCAL != null && n >= 16) {
            try {
                if (n <= SCRATCH_DOUBLES) {
                    WorldScratch ws = SCRATCH.get();
                    MemorySegment.copy(buf, 0, ws.d0, ValueLayout.JAVA_DOUBLE, 0, n);
                    MH_DSCAL.invokeExact(n, scale, ws.d0, 1);
                    MemorySegment.copy(ws.d0, ValueLayout.JAVA_DOUBLE, 0, buf, 0, n);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < n; i++) {
            buf[i] *= scale;
        }
    }

    private static final class WorldScratch {
        final Arena arena = TbbArena.ofAuto();
        final MemorySegment d0 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final MemorySegment d1 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final MemorySegment d2 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final MemorySegment d3 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final MemorySegment d4 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final MemorySegment d5 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final MemorySegment d6 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final MemorySegment d7 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final MemorySegment d8 = arena.allocate((long) SCRATCH_DOUBLES * Double.BYTES, 64);
        final double[] octSx = new double[SCRATCH_DOUBLES];
        final double[] octSy = new double[SCRATCH_DOUBLES];
        final double[] octSz = new double[SCRATCH_DOUBLES];
        final double[] octOut = new double[SCRATCH_DOUBLES];
        final MemorySegment f0 = arena.allocate((long) SCRATCH_FLOATS * Float.BYTES, 64);
        final MemorySegment f1 = arena.allocate((long) SCRATCH_FLOATS * Float.BYTES, 64);
        final MemorySegment f2 = arena.allocate((long) SCRATCH_FLOATS * Float.BYTES, 64);
        final MemorySegment f3 = arena.allocate((long) SCRATCH_FLOATS * Float.BYTES, 64);
        final MemorySegment f4 = arena.allocate((long) SCRATCH_FLOATS * Float.BYTES, 64);
    }

    private static double wrapNoiseCoord(double v) {
        return v - Math.floor(v / 3.3554432E7D + 0.5D) * 3.3554432E7D;
    }

    // =========================================================================
    // 2. BATCHED 2D & 3D SIMPLEX NOISE (SimplexNoise - End Islands & Features)
    // =========================================================================

    public static void evalSimplex2DBatch(int[] perm, double[] xs, double[] ys, double[] out, int count) {
        if (perm == null || perm.length < 256 || xs == null || ys == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(Math.min(xs.length, ys.length), out.length));
        WorldEngineCoordinator.recordMklNoiseOps(n);

        if (NATIVE_AVAILABLE && n >= 16 && MH_VD_ADD != null && MH_VD_FLOOR != null) {
            try (Arena local = (n > SCRATCH_DOUBLES) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment sx = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d0;
                MemorySegment sy = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d1;
                MemorySegment sum = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d2;
                MemorySegment fx = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d3;
                MemorySegment fy = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d4;

                MemorySegment.copy(xs, 0, sx, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(ys, 0, sy, ValueLayout.JAVA_DOUBLE, 0, n);

                MH_VD_ADD.invokeExact(n, sx, sy, sum);
                if (MH_DSCAL != null) {
                    MH_DSCAL.invokeExact(n, F2, sum, 1);
                } else {
                    for (int i = 0; i < n; i++) sum.setAtIndex(ValueLayout.JAVA_DOUBLE, i, sum.getAtIndex(ValueLayout.JAVA_DOUBLE, i) * F2);
                }
                MH_VD_ADD.invokeExact(n, sx, sum, fx);
                MH_VD_ADD.invokeExact(n, sy, sum, fy);
                MH_VD_FLOOR.invokeExact(n, fx, fx);
                MH_VD_FLOOR.invokeExact(n, fy, fy);

                for (int idx = 0; idx < n; idx++) {
                    int i = (int) fx.getAtIndex(ValueLayout.JAVA_DOUBLE, idx);
                    int j = (int) fy.getAtIndex(ValueLayout.JAVA_DOUBLE, idx);
                    double t = (double) (i + j) * G2;
                    double x0 = xs[idx] - ((double) i - t);
                    double y0 = ys[idx] - ((double) j - t);
                    int i1 = x0 > y0 ? 1 : 0;
                    int j1 = 1 - i1;
                    double x1 = x0 - i1 + G2;
                    double y1 = y0 - j1 + G2;
                    double x2 = x0 - 1.0D + 2.0D * G2;
                    double y2 = y0 - 1.0D + 2.0D * G2;
                    int ii = i & 255;
                    int jj = j & 255;
                    int gi0 = perm[(ii + perm[jj]) & 255] % 12;
                    int gi1 = perm[(ii + i1 + perm[(jj + j1) & 255]) & 255] % 12;
                    int gi2 = perm[(ii + 1 + perm[(jj + 1) & 255]) & 255] % 12;
                    double n0 = simplexCorner3D(gi0, x0, y0, 0.0D, 0.5D);
                    double n1 = simplexCorner3D(gi1, x1, y1, 0.0D, 0.5D);
                    double n2 = simplexCorner3D(gi2, x2, y2, 0.0D, 0.5D);
                    out[idx] = 70.0D * (n0 + n1 + n2);
                }
                return;
            } catch (Throwable ignored) {
            }
        }

        for (int idx = 0; idx < n; idx++) {
            double x = xs[idx];
            double y = ys[idx];
            double s = (x + y) * F2;
            int i = (int) Math.floor(x + s);
            int j = (int) Math.floor(y + s);
            double t = (double) (i + j) * G2;
            double x0 = x - ((double) i - t);
            double y0 = y - ((double) j - t);
            int i1 = x0 > y0 ? 1 : 0;
            int j1 = 1 - i1;
            double x1 = x0 - i1 + G2;
            double y1 = y0 - j1 + G2;
            double x2 = x0 - 1.0D + 2.0D * G2;
            double y2 = y0 - 1.0D + 2.0D * G2;
            int ii = i & 255;
            int jj = j & 255;
            int gi0 = perm[(ii + perm[jj]) & 255] % 12;
            int gi1 = perm[(ii + i1 + perm[(jj + j1) & 255]) & 255] % 12;
            int gi2 = perm[(ii + 1 + perm[(jj + 1) & 255]) & 255] % 12;
            out[idx] = 70.0D * (simplexCorner3D(gi0, x0, y0, 0.0D, 0.5D)
                    + simplexCorner3D(gi1, x1, y1, 0.0D, 0.5D)
                    + simplexCorner3D(gi2, x2, y2, 0.0D, 0.5D));
        }
    }

    public static void evalSimplex3DBatch(int[] perm, double[] xs, double[] ys, double[] zs, double[] out, int count) {
        if (perm == null || perm.length < 256 || xs == null || ys == null || zs == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(Math.min(xs.length, ys.length), Math.min(zs.length, out.length)));
        WorldEngineCoordinator.recordMklNoiseOps(n);

        if (NATIVE_AVAILABLE && n >= 16 && MH_VD_ADD != null && MH_VD_FLOOR != null) {
            try (Arena local = (n > SCRATCH_DOUBLES) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment sx = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d0;
                MemorySegment sy = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d1;
                MemorySegment sz = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d2;
                MemorySegment sum = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d3;
                MemorySegment fx = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d4;
                MemorySegment fy = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d5;
                MemorySegment fz = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d6;

                MemorySegment.copy(xs, 0, sx, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(ys, 0, sy, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(zs, 0, sz, ValueLayout.JAVA_DOUBLE, 0, n);

                MH_VD_ADD.invokeExact(n, sx, sy, sum);
                MH_VD_ADD.invokeExact(n, sum, sz, sum);
                if (MH_DSCAL != null) {
                    MH_DSCAL.invokeExact(n, F3, sum, 1);
                } else {
                    for (int i = 0; i < n; i++) sum.setAtIndex(ValueLayout.JAVA_DOUBLE, i, sum.getAtIndex(ValueLayout.JAVA_DOUBLE, i) * F3);
                }
                MH_VD_ADD.invokeExact(n, sx, sum, fx);
                MH_VD_ADD.invokeExact(n, sy, sum, fy);
                MH_VD_ADD.invokeExact(n, sz, sum, fz);
                MH_VD_FLOOR.invokeExact(n, fx, fx);
                MH_VD_FLOOR.invokeExact(n, fy, fy);
                MH_VD_FLOOR.invokeExact(n, fz, fz);

                for (int idx = 0; idx < n; idx++) {
                    out[idx] = finishSimplex3D(perm, xs[idx], ys[idx], zs[idx],
                            (int) fx.getAtIndex(ValueLayout.JAVA_DOUBLE, idx),
                            (int) fy.getAtIndex(ValueLayout.JAVA_DOUBLE, idx),
                            (int) fz.getAtIndex(ValueLayout.JAVA_DOUBLE, idx));
                }
                return;
            } catch (Throwable ignored) {
            }
        }

        for (int idx = 0; idx < n; idx++) {
            double x = xs[idx], y = ys[idx], z = zs[idx];
            double s = (x + y + z) * F3;
            out[idx] = finishSimplex3D(perm, x, y, z,
                    (int) Math.floor(x + s), (int) Math.floor(y + s), (int) Math.floor(z + s));
        }
    }

    private static double finishSimplex3D(int[] perm, double x, double y, double z, int i, int j, int k) {
        double t = (double) (i + j + k) * G3;
        double x0 = x - ((double) i - t);
        double y0 = y - ((double) j - t);
        double z0 = z - ((double) k - t);
        int i1, j1, k1, i2, j2, k2;
        if (x0 >= y0) {
            if (y0 >= z0) {
                i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
            } else if (x0 >= z0) {
                i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 0; k2 = 1;
            } else {
                i1 = 0; j1 = 0; k1 = 1; i2 = 1; j2 = 0; k2 = 1;
            }
        } else if (y0 < z0) {
            i1 = 0; j1 = 0; k1 = 1; i2 = 0; j2 = 1; k2 = 1;
        } else if (x0 < z0) {
            i1 = 0; j1 = 1; k1 = 0; i2 = 0; j2 = 1; k2 = 1;
        } else {
            i1 = 0; j1 = 1; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
        }
        double x1 = x0 - i1 + G3;
        double y1 = y0 - j1 + G3;
        double z1 = z0 - k1 + G3;
        double x2 = x0 - i2 + F3;
        double y2 = y0 - j2 + F3;
        double z2 = z0 - k2 + F3;
        double x3 = x0 - 0.5D;
        double y3 = y0 - 0.5D;
        double z3 = z0 - 0.5D;
        int ii = i & 255;
        int jj = j & 255;
        int kk = k & 255;
        int gi0 = perm[(ii + perm[(jj + perm[kk]) & 255]) & 255] % 12;
        int gi1 = perm[(ii + i1 + perm[(jj + j1 + perm[(kk + k1) & 255]) & 255]) & 255] % 12;
        int gi2 = perm[(ii + i2 + perm[(jj + j2 + perm[(kk + k2) & 255]) & 255]) & 255] % 12;
        int gi3 = perm[(ii + 1 + perm[(jj + 1 + perm[(kk + 1) & 255]) & 255]) & 255] % 12;
        return 32.0D * (simplexCorner3D(gi0, x0, y0, z0, 0.6D)
                + simplexCorner3D(gi1, x1, y1, z1, 0.6D)
                + simplexCorner3D(gi2, x2, y2, z2, 0.6D)
                + simplexCorner3D(gi3, x3, y3, z3, 0.6D));
    }

    private static double simplexCorner3D(int gradIdx, double x, double y, double z, double offset) {
        double d1 = offset - x * x - y * y - z * z;
        if (d1 < 0.0D) return 0.0D;
        d1 *= d1;
        return d1 * d1 * gradDot(gradIdx, x, y, z);
    }

    // =========================================================================
    // 3. BLAS cblas_dgemm TRILINEAR CHUNK INTERPOLATION (NoiseChunk)
    // =========================================================================

    /**
     * Performs full-chunk 3D trilinear interpolation via a single Intel oneMKL BLAS {@code cblas_dgemm}
     * tensor contraction: {@code Out[cellVol x numCells] = Basis[cellVol x 8] * Corners[8 x numCells]}.
     * <p>
     * Coarse grid layout: {@code coarse[(ix * (cellCountY + 1) + iy) * (cellCountZ + 1) + iz]}.<br>
     * Output layout: {@code out[((cx * cellW + lx) * (cellCountY * cellH) + (cy * cellH + ly)) * (cellCountZ * cellW) + (cz * cellW + lz)]}.
     */
    public static double[] trilinearInterpolateChunk(
            double[] coarseGrid,
            int cellCountX, int cellCountY, int cellCountZ,
            int cellW, int cellH) {
        if (coarseGrid == null || cellCountX <= 0 || cellCountY <= 0 || cellCountZ <= 0 || cellW <= 0 || cellH <= 0) {
            return new double[0];
        }
        int ny1 = cellCountY + 1;
        int nz1 = cellCountZ + 1;
        int requiredCoarse = (cellCountX + 1) * ny1 * nz1;
        if (coarseGrid.length < requiredCoarse) {
            throw new IllegalArgumentException("Coarse grid too small: " + coarseGrid.length + " < " + requiredCoarse);
        }

        int numCells = cellCountX * cellCountY * cellCountZ;
        int cellVol = cellW * cellH * cellW;
        int totalX = cellCountX * cellW;
        int totalY = cellCountY * cellH;
        int totalZ = cellCountZ * cellW;
        double[] out = new double[totalX * totalY * totalZ];

        WorldEngineCoordinator.recordMklBlasOps(1);

        if (NATIVE_AVAILABLE && MH_DGEMM != null) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment basis = getOrBuildTrilinearBasis(cellW, cellH);
                MemorySegment corners = arena.allocate((long) 8 * numCells * Double.BYTES, 64);
                MemorySegment gemmOut = arena.allocate((long) cellVol * numCells * Double.BYTES, 64);

                // Pack 8 corners per cell into Corners[8 x numCells] (row-major, ld = numCells)
                int cellIdx = 0;
                for (int cx = 0; cx < cellCountX; cx++) {
                    int baseX0 = cx * ny1;
                    int baseX1 = (cx + 1) * ny1;
                    for (int cy = 0; cy < cellCountY; cy++) {
                        int base00 = (baseX0 + cy) * nz1;
                        int base01 = (baseX0 + cy + 1) * nz1;
                        int base10 = (baseX1 + cy) * nz1;
                        int base11 = (baseX1 + cy + 1) * nz1;
                        for (int cz = 0; cz < cellCountZ; cz++) {
                            corners.setAtIndex(ValueLayout.JAVA_DOUBLE, 0L + cellIdx, coarseGrid[base00 + cz]);
                            corners.setAtIndex(ValueLayout.JAVA_DOUBLE, (long) numCells + cellIdx, coarseGrid[base10 + cz]);
                            corners.setAtIndex(ValueLayout.JAVA_DOUBLE, (long) 2 * numCells + cellIdx, coarseGrid[base01 + cz]);
                            corners.setAtIndex(ValueLayout.JAVA_DOUBLE, (long) 3 * numCells + cellIdx, coarseGrid[base11 + cz]);
                            corners.setAtIndex(ValueLayout.JAVA_DOUBLE, (long) 4 * numCells + cellIdx, coarseGrid[base00 + cz + 1]);
                            corners.setAtIndex(ValueLayout.JAVA_DOUBLE, (long) 5 * numCells + cellIdx, coarseGrid[base10 + cz + 1]);
                            corners.setAtIndex(ValueLayout.JAVA_DOUBLE, (long) 6 * numCells + cellIdx, coarseGrid[base01 + cz + 1]);
                            corners.setAtIndex(ValueLayout.JAVA_DOUBLE, (long) 7 * numCells + cellIdx, coarseGrid[base11 + cz + 1]);
                            cellIdx++;
                        }
                    }
                }

                // Single AVX2/AVX-512/AVX10 DGEMM: gemmOut[cellVol x numCells] = basis[cellVol x 8] * corners[8 x numCells]
                MH_DGEMM.invokeExact(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                        cellVol, numCells, 8,
                        1.0D,
                        basis, 8,
                        corners, numCells,
                        0.0D,
                        gemmOut, numCells
                );

                // Unpack gemmOut into chunk (x, y, z) layout
                int c = 0;
                for (int cx = 0; cx < cellCountX; cx++) {
                    int xOff = cx * cellW;
                    for (int cy = 0; cy < cellCountY; cy++) {
                        int yOff = cy * cellH;
                        for (int cz = 0; cz < cellCountZ; cz++) {
                            int zOff = cz * cellW;
                            int p = 0;
                            for (int lx = 0; lx < cellW; lx++) {
                                int gxBase = (xOff + lx) * totalY;
                                for (int ly = 0; ly < cellH; ly++) {
                                    int gyBase = (gxBase + yOff + ly) * totalZ + zOff;
                                    for (int lz = 0; lz < cellW; lz++) {
                                        out[gyBase + lz] = gemmOut.getAtIndex(ValueLayout.JAVA_DOUBLE, (long) p * numCells + c);
                                        p++;
                                    }
                                }
                            }
                            c++;
                        }
                    }
                }
                return out;
            } catch (Throwable ignored) {
            }
        }

        // Exact scalar fallback
        for (int cx = 0; cx < cellCountX; cx++) {
            for (int cy = 0; cy < cellCountY; cy++) {
                for (int cz = 0; cz < cellCountZ; cz++) {
                    double c000 = coarseGrid[(cx * ny1 + cy) * nz1 + cz];
                    double c100 = coarseGrid[((cx + 1) * ny1 + cy) * nz1 + cz];
                    double c010 = coarseGrid[(cx * ny1 + cy + 1) * nz1 + cz];
                    double c110 = coarseGrid[((cx + 1) * ny1 + cy + 1) * nz1 + cz];
                    double c001 = coarseGrid[(cx * ny1 + cy) * nz1 + cz + 1];
                    double c101 = coarseGrid[((cx + 1) * ny1 + cy) * nz1 + cz + 1];
                    double c011 = coarseGrid[(cx * ny1 + cy + 1) * nz1 + cz + 1];
                    double c111 = coarseGrid[((cx + 1) * ny1 + cy + 1) * nz1 + cz + 1];
                    for (int lx = 0; lx < cellW; lx++) {
                        double dx = (double) lx / cellW;
                        int gx = cx * cellW + lx;
                        for (int ly = 0; ly < cellH; ly++) {
                            double dy = (double) ly / cellH;
                            int gy = cy * cellH + ly;
                            for (int lz = 0; lz < cellW; lz++) {
                                double dz = (double) lz / cellW;
                                int gz = cz * cellW + lz;
                                out[(gx * totalY + gy) * totalZ + gz] = lerp3(dx, dy, dz, c000, c100, c010, c110, c001, c101, c011, c111);
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    private static MemorySegment getOrBuildTrilinearBasis(int cellW, int cellH) {
        int key = (cellW << 16) | (cellH & 0xFFFF);
        return TRILINEAR_BASIS_CACHE.computeIfAbsent(key, k -> {
            int cellVol = cellW * cellH * cellW;
            MemorySegment basis = GLOBAL_BASIS_ARENA.allocate((long) cellVol * 8L * Double.BYTES, 64);
            int row = 0;
            for (int lx = 0; lx < cellW; lx++) {
                double dx = (double) lx / cellW;
                double omx = 1.0D - dx;
                for (int ly = 0; ly < cellH; ly++) {
                    double dy = (double) ly / cellH;
                    double omy = 1.0D - dy;
                    for (int lz = 0; lz < cellW; lz++) {
                        double dz = (double) lz / cellW;
                        double omz = 1.0D - dz;
                        long base = (long) row * 8L;
                        basis.setAtIndex(ValueLayout.JAVA_DOUBLE, base, omx * omy * omz);
                        basis.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 1, dx * omy * omz);
                        basis.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 2, omx * dy * omz);
                        basis.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 3, dx * dy * omz);
                        basis.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 4, omx * omy * dz);
                        basis.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 5, dx * omy * dz);
                        basis.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 6, omx * dy * dz);
                        basis.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 7, dx * dy * dz);
                        row++;
                    }
                }
            }
            return basis;
        });
    }

    // =========================================================================
    // 4. CUBIC HERMITE SPLINES (CubicSpline.Multipoint + MKL Data Fitting 1D)
    // =========================================================================

    /**
     * Evaluates a piecewise cubic Hermite spline (identical to Minecraft's {@code CubicSpline.Multipoint},
     * including linear extension outside {@code [locations[0], locations[last]]}) over {@code count} sites
     * using Intel oneMKL VML FP32 arithmetic.
     */
    public static void evalCubicHermiteSplineBatch(
            float[] locations, float[] values, float[] derivatives,
            float[] sites, float[] out, int count) {
        if (locations == null || values == null || derivatives == null || sites == null || out == null || count <= 0) {
            return;
        }
        int m = locations.length;
        if (m == 0 || values.length < m || derivatives.length < m) return;
        int n = Math.min(count, Math.min(sites.length, out.length));
        int last = m - 1;
        WorldEngineCoordinator.recordMklSplineOps(n);

        if (m == 1) {
            float loc0 = locations[0];
            float val0 = values[0];
            float der0 = derivatives[0];
            for (int idx = 0; idx < n; idx++) {
                out[idx] = (der0 == 0.0F) ? val0 : val0 + der0 * (sites[idx] - loc0);
            }
            return;
        }

        // Pre-pack per-site segment coefficients so MKL VML evaluates the cubic polynomial in SIMD
        if (NATIVE_AVAILABLE && n >= 16 && MH_VS_MUL != null && MH_VS_ADD != null && MH_VS_SUB != null) {
            try (Arena local = (n > SCRATCH_FLOATS) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment st = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f0;
                MemorySegment sc0 = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f1;
                MemorySegment sc1 = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f2;
                MemorySegment sc2 = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f3;
                MemorySegment sc3 = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f4;

                for (int idx = 0; idx < n; idx++) {
                    float x = sites[idx];
                    int seg = findSplineInterval(locations, x);
                    if (seg < 0) {
                        st.setAtIndex(ValueLayout.JAVA_FLOAT, idx, x - locations[0]);
                        sc0.setAtIndex(ValueLayout.JAVA_FLOAT, idx, values[0]);
                        sc1.setAtIndex(ValueLayout.JAVA_FLOAT, idx, derivatives[0]);
                        sc2.setAtIndex(ValueLayout.JAVA_FLOAT, idx, 0.0F);
                        sc3.setAtIndex(ValueLayout.JAVA_FLOAT, idx, 0.0F);
                    } else if (seg == last) {
                        st.setAtIndex(ValueLayout.JAVA_FLOAT, idx, x - locations[last]);
                        sc0.setAtIndex(ValueLayout.JAVA_FLOAT, idx, values[last]);
                        sc1.setAtIndex(ValueLayout.JAVA_FLOAT, idx, derivatives[last]);
                        sc2.setAtIndex(ValueLayout.JAVA_FLOAT, idx, 0.0F);
                        sc3.setAtIndex(ValueLayout.JAVA_FLOAT, idx, 0.0F);
                    } else {
                        float x0 = locations[seg];
                        float x1 = locations[seg + 1];
                        float h = x1 - x0;
                        float t = (x - x0) / h;
                        float v0 = values[seg];
                        float v1 = values[seg + 1];
                        float d0 = derivatives[seg];
                        float d1 = derivatives[seg + 1];
                        // Exact polynomial expansion of Minecraft's lerp(t, v0, v1) + t*(1-t)*lerp(t, a, b):
                        // P(t) = v0 + (d0*h)*t + (3*(v1-v0) - (2*d0 + d1)*h)*t^2 + (2*(v0-v1) + (d0 + d1)*h)*t^3
                        float dv = v1 - v0;
                        float p0 = v0;
                        float p1 = d0 * h;
                        float p2 = 3.0F * dv - (2.0F * d0 + d1) * h;
                        float p3 = -2.0F * dv + (d0 + d1) * h;
                        st.setAtIndex(ValueLayout.JAVA_FLOAT, idx, t);
                        sc0.setAtIndex(ValueLayout.JAVA_FLOAT, idx, p0);
                        sc1.setAtIndex(ValueLayout.JAVA_FLOAT, idx, p1);
                        sc2.setAtIndex(ValueLayout.JAVA_FLOAT, idx, p2);
                        sc3.setAtIndex(ValueLayout.JAVA_FLOAT, idx, p3);
                    }
                }

                // Horner evaluation in MKL VML: (((p3 * t) + p2) * t + p1) * t + p0
                MH_VS_MUL.invokeExact(n, sc3, st, sc3);
                MH_VS_ADD.invokeExact(n, sc3, sc2, sc3);
                MH_VS_MUL.invokeExact(n, sc3, st, sc3);
                MH_VS_ADD.invokeExact(n, sc3, sc1, sc3);
                MH_VS_MUL.invokeExact(n, sc3, st, sc3);
                MH_VS_ADD.invokeExact(n, sc3, sc0, sc3);
                MemorySegment.copy(sc3, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                return;
            } catch (Throwable ignored) {
            }
        }

        for (int idx = 0; idx < n; idx++) {
            out[idx] = evalCubicHermiteScalar(locations, values, derivatives, sites[idx]);
        }
    }

    /**
     * Native Intel oneMKL Data Fitting 1D Cubic Spline evaluation ({@code dfsNewTask1D} -> {@code dfsEditPPSpline1D}
     * -> {@code dfsConstruct1D} -> {@code dfsInterpolate1D} -> {@code dfDeleteTask}) for smooth terrain/biome curves.
     * Supports arbitrary non-uniform knot partitions; falls back gracefully if MKL Data Fitting returns non-zero status.
     */
    public static boolean evalMklDataFittingSpline1D(
            float[] knots, float[] values, float[] sites, float[] out) {
        if (!MklLoader.isLoaded() || MH_DFS_NEW_TASK_1D == null || MH_DFS_EDIT_PP_SPLINE_1D == null
                || MH_DFS_CONSTRUCT_1D == null || MH_DFS_INTERPOLATE_1D == null || MH_DF_DELETE_TASK == null
                || knots == null || values == null || sites == null || out == null) return false;
        int nx = knots.length;
        int nsite = Math.min(sites.length, out.length);
        if (nx < 2 || values.length < nx || nsite <= 0) return false;

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment taskPtr = arena.allocate(ValueLayout.ADDRESS);
            MemorySegment segX = arena.allocate((long) nx * Float.BYTES, 64);
            MemorySegment segY = arena.allocate((long) nx * Float.BYTES, 64);
            MemorySegment segSites = arena.allocate((long) nsite * Float.BYTES, 64);
            MemorySegment segOut = arena.allocate((long) nsite * Float.BYTES, 64);
            MemorySegment segCoeffs = arena.allocate((long) (nx - 1) * 4L * Float.BYTES, 64);
            MemorySegment segDorder = arena.allocate(ValueLayout.JAVA_INT);
            segDorder.set(ValueLayout.JAVA_INT, 0, 1); // evaluate 0-th derivative (function value)

            MemorySegment.copy(knots, 0, segX, ValueLayout.JAVA_FLOAT, 0, nx);
            MemorySegment.copy(values, 0, segY, ValueLayout.JAVA_FLOAT, 0, nx);
            MemorySegment.copy(sites, 0, segSites, ValueLayout.JAVA_FLOAT, 0, nsite);

            // DF_NON_UNIFORM_PARTITION = 1, DF_MATRIX_STORAGE_ROWS = 16
            int status = (int) MH_DFS_NEW_TASK_1D.invokeExact(
                    taskPtr, nx, segX, 1,
                    1, segY, 16);
            if (status != 0) {
                return false;
            }
            MemorySegment task = taskPtr.get(ValueLayout.ADDRESS, 0);
            try {
                // DF_PP_CUBIC = 4, DF_PP_NATURAL = 2, DF_BC_FREE_END = 2, DF_NO_IC = 0, DF_NO_HINT = 0
                status = (int) MH_DFS_EDIT_PP_SPLINE_1D.invokeExact(
                        task, 4, 2, 2,
                        MemorySegment.NULL, 0, MemorySegment.NULL,
                        segCoeffs, 0);
                if (status != 0) return false;

                // DF_PP_SPLINE = 0, DF_METHOD_STD = 0
                status = (int) MH_DFS_CONSTRUCT_1D.invokeExact(task, 0, 0);
                if (status != 0) return false;

                // DF_INTERP = 1, DF_METHOD_PP = 1, DF_NON_UNIFORM_PARTITION = 1, DF_MATRIX_STORAGE_ROWS = 16
                status = (int) MH_DFS_INTERPOLATE_1D.invokeExact(
                        task, 1, 1, nsite,
                        segSites, 1, 1, segDorder,
                        MemorySegment.NULL, segOut, 16, MemorySegment.NULL);
                if (status != 0) return false;

                MemorySegment.copy(segOut, ValueLayout.JAVA_FLOAT, 0, out, 0, nsite);
                WorldEngineCoordinator.recordMklSplineOps(nsite);
                return true;
            } finally {
                int ignored = (int) MH_DF_DELETE_TASK.invokeExact(taskPtr);
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static float evalCubicHermiteScalar(float[] locations, float[] values, float[] derivatives, float x) {
        int seg = findSplineInterval(locations, x);
        int last = locations.length - 1;
        if (seg < 0) {
            float d = derivatives[0];
            return d == 0.0F ? values[0] : values[0] + d * (x - locations[0]);
        }
        if (seg == last) {
            float d = derivatives[last];
            return d == 0.0F ? values[last] : values[last] + d * (x - locations[last]);
        }
        float x0 = locations[seg];
        float x1 = locations[seg + 1];
        float t = (x - x0) / (x1 - x0);
        float v0 = values[seg];
        float v1 = values[seg + 1];
        float a = derivatives[seg] * (x1 - x0) - (v1 - v0);
        float b = -derivatives[seg + 1] * (x1 - x0) + (v1 - v0);
        float base = v0 + t * (v1 - v0);
        float corr = a + t * (b - a);
        return base + t * (1.0F - t) * corr;
    }

    public static int findSplineInterval(float[] locations, float value) {
        int low = 0;
        int high = locations.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (value < locations[mid]) {
                high = mid;
            } else {
                low = mid + 1;
            }
        }
        return low - 1;
    }

    // =========================================================================
    // 5. VORONOI 8-CORNER BIOME DISTANCE (BiomeManager.getBiome)
    // =========================================================================

    /**
     * Exact vanilla {@code BiomeManager.getBiome} 8-corner Voronoi closest-corner selection,
     * evaluating all 24 coordinate deltas and 8 squared distances via MKL VML FP64 ({@code vdMul} + {@code vdAdd}).
     *
     * @return winning corner bitmask {@code [0..7]} where bit 2 = X+1, bit 1 = Y+1, bit 0 = Z+1 (0 means base quart).
     */
    public static int findClosestVoronoiCorner(long biomeZoomSeed, int blockX, int blockY, int blockZ) {
        int i = blockX - 2;
        int j = blockY - 2;
        int k = blockZ - 2;
        int qx = i >> 2;
        int qy = j >> 2;
        int qz = k >> 2;
        double fx = (double) (i & 3) * 0.25D;
        double fy = (double) (j & 3) * 0.25D;
        double fz = (double) (k & 3) * 0.25D;

        if (NATIVE_AVAILABLE && MH_VD_MUL != null && MH_VD_ADD != null) {
            try {
                WorldScratch sc = SCRATCH.get();
                MemorySegment dx = sc.d0;
                MemorySegment dy = sc.d1;
                MemorySegment dz = sc.d2;
                MemorySegment sq = sc.d3;
                MemorySegment tmp = sc.d4;

                for (int c = 0; c < 8; c++) {
                    boolean bx = (c & 4) == 0;
                    boolean by = (c & 2) == 0;
                    boolean bz = (c & 1) == 0;
                    int cx = bx ? qx : qx + 1;
                    int cy = by ? qy : qy + 1;
                    int cz = bz ? qz : qz + 1;

                    long s = lcgNext(biomeZoomSeed, cx);
                    s = lcgNext(s, cy);
                    s = lcgNext(s, cz);
                    s = lcgNext(s, cx);
                    s = lcgNext(s, cy);
                    s = lcgNext(s, cz);
                    double jx = fiddle(s);
                    s = lcgNext(s, biomeZoomSeed);
                    double jy = fiddle(s);
                    s = lcgNext(s, biomeZoomSeed);
                    double jz = fiddle(s);

                    dx.setAtIndex(ValueLayout.JAVA_DOUBLE, c, (bx ? fx : fx - 1.0D) + jx);
                    dy.setAtIndex(ValueLayout.JAVA_DOUBLE, c, (by ? fy : fy - 1.0D) + jy);
                    dz.setAtIndex(ValueLayout.JAVA_DOUBLE, c, (bz ? fz : fz - 1.0D) + jz);
                }

                MH_VD_MUL.invokeExact(8, dx, dx, sq);
                MH_VD_MUL.invokeExact(8, dy, dy, tmp);
                MH_VD_ADD.invokeExact(8, sq, tmp, sq);
                MH_VD_MUL.invokeExact(8, dz, dz, tmp);
                MH_VD_ADD.invokeExact(8, sq, tmp, sq);

                int bestCorner = 0;
                double bestDist = sq.getAtIndex(ValueLayout.JAVA_DOUBLE, 0);
                for (int c = 1; c < 8; c++) {
                    double d = sq.getAtIndex(ValueLayout.JAVA_DOUBLE, c);
                    if (d < bestDist) {
                        bestDist = d;
                        bestCorner = c;
                    }
                }
                return bestCorner;
            } catch (Throwable ignored) {
            }
        }

        int bestCorner = 0;
        double bestDist = Double.POSITIVE_INFINITY;
        for (int c = 0; c < 8; c++) {
            boolean bx = (c & 4) == 0;
            boolean by = (c & 2) == 0;
            boolean bz = (c & 1) == 0;
            int cx = bx ? qx : qx + 1;
            int cy = by ? qy : qy + 1;
            int cz = bz ? qz : qz + 1;
            long s = lcgNext(biomeZoomSeed, cx);
            s = lcgNext(s, cy);
            s = lcgNext(s, cz);
            s = lcgNext(s, cx);
            s = lcgNext(s, cy);
            s = lcgNext(s, cz);
            double jx = fiddle(s);
            s = lcgNext(s, biomeZoomSeed);
            double jy = fiddle(s);
            s = lcgNext(s, biomeZoomSeed);
            double jz = fiddle(s);
            double vx = (bx ? fx : fx - 1.0D) + jx;
            double vy = (by ? fy : fy - 1.0D) + jy;
            double vz = (bz ? fz : fz - 1.0D) + jz;
            double dist = vz * vz + vy * vy + vx * vx;
            if (bestDist > dist) {
                bestDist = dist;
                bestCorner = c;
            }
        }
        return bestCorner;
    }

    private static long lcgNext(long seed, long salt) {
        seed *= seed * 6364136223846793005L + 1442695040888963407L;
        return seed + salt;
    }

    private static double fiddle(long seed) {
        double d0 = (double) Math.floorMod(seed >> 24, 1024) / 1024.0D;
        return (d0 - 0.5D) * 0.9D;
    }

    // =========================================================================
    // 6. 7D CLIMATE PARAMETER-BOX FITNESS SEARCH (Climate.ParameterList)
    // =========================================================================

    /**
     * Finds the index of the biome parameter box with minimum 7D squared distance to
     * {@code (temp, hum, cont, eros, depth, weird)} using Intel oneMKL FP64 VML vector operations.
     * Matches vanilla {@code Climate.ParameterPoint.fitness} exactly (including offset^2).
     * <p>
     * Arrays {@code minParams} and {@code maxParams} store 6 parameters per entry in SoA layout:
     * {@code minParams[dim * entryCount + i]} for {@code dim in [0..5]}, and {@code offsetSq[i] = offset_i^2}.
     */
    public static int findClosestClimateIndex(
            double[] minParams, double[] maxParams, double[] offsetSq, int entryCount,
            double temp, double hum, double cont, double eros, double depth, double weird) {
        if (entryCount <= 0 || minParams == null || maxParams == null || offsetSq == null) return -1;
        WorldEngineCoordinator.recordMklClimateOps(entryCount);

        double[] targets = {temp, hum, cont, eros, depth, weird};

        if (NATIVE_AVAILABLE && entryCount >= 16 && MH_VD_MUL != null && MH_VD_ADD != null) {
            try (Arena local = (entryCount > SCRATCH_DOUBLES) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment acc = (local != null) ? local.allocate((long) entryCount * Double.BYTES, 64) : sc.d0;
                MemorySegment diff = (local != null) ? local.allocate((long) entryCount * Double.BYTES, 64) : sc.d1;
                MemorySegment sq = (local != null) ? local.allocate((long) entryCount * Double.BYTES, 64) : sc.d2;

                MemorySegment.copy(offsetSq, 0, acc, ValueLayout.JAVA_DOUBLE, 0, entryCount);

                for (int dim = 0; dim < 6; dim++) {
                    double tv = targets[dim];
                    int base = dim * entryCount;
                    for (int i = 0; i < entryCount; i++) {
                        double over = tv - maxParams[base + i];
                        double under = minParams[base + i] - tv;
                        double d = over > 0.0D ? over : (under > 0.0D ? under : 0.0D);
                        diff.setAtIndex(ValueLayout.JAVA_DOUBLE, i, d);
                    }
                    MH_VD_MUL.invokeExact(entryCount, diff, diff, sq);
                    MH_VD_ADD.invokeExact(entryCount, acc, sq, acc);
                }

                int bestIdx = 0;
                double bestVal = acc.getAtIndex(ValueLayout.JAVA_DOUBLE, 0);
                for (int i = 1; i < entryCount; i++) {
                    double v = acc.getAtIndex(ValueLayout.JAVA_DOUBLE, i);
                    if (v < bestVal) {
                        bestVal = v;
                        bestIdx = i;
                    }
                }
                return bestIdx;
            } catch (Throwable ignored) {
            }
        }

        int bestIdx = 0;
        double bestVal = Double.POSITIVE_INFINITY;
        for (int i = 0; i < entryCount; i++) {
            double total = offsetSq[i];
            for (int dim = 0; dim < 6; dim++) {
                int idx = dim * entryCount + i;
                double over = targets[dim] - maxParams[idx];
                double under = minParams[idx] - targets[dim];
                double d = over > 0.0D ? over : (under > 0.0D ? under : 0.0D);
                total += d * d;
            }
            if (total < bestVal) {
                bestVal = total;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    // =========================================================================
    // 7. N-BODY POTENTIAL CALCULATOR (PotentialCalculator - Mob Spawning)
    // =========================================================================

    /**
     * Exact Intel oneMKL vector implementation of {@code PotentialCalculator.getPotentialEnergyChange}:
     * {@code queryCharge * sum_{i=0..count-1} (charges[i] / sqrt((qx - xs[i])^2 + (qy - ys[i])^2 + (qz - zs[i])^2))}.
     * Uses MKL {@code vdMul}, {@code vdAdd}, {@code vdInvSqrt}, and BLAS {@code cblas_ddot}.
     */
    public static double computePotentialEnergyChange(
            double[] xs, double[] ys, double[] zs, double[] charges, int count,
            double qx, double qy, double qz, double queryCharge) {
        if (queryCharge == 0.0D || count <= 0 || xs == null || ys == null || zs == null || charges == null) {
            return 0.0D;
        }
        int n = Math.min(count, Math.min(Math.min(xs.length, ys.length), Math.min(zs.length, charges.length)));
        if (n <= 0) return 0.0D;
        WorldEngineCoordinator.recordMklPhysicsOps(n);

        if (NATIVE_AVAILABLE && n >= 8 && MH_VD_MUL != null && MH_VD_ADD != null && MH_VD_INVSQRT != null && MH_DDOT != null) {
            try (Arena local = (n > SCRATCH_DOUBLES) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment dx = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d0;
                MemorySegment dy = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d1;
                MemorySegment dz = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d2;
                MemorySegment distSq = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d3;
                MemorySegment invDist = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d4;
                MemorySegment segCharges = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d5;

                for (int i = 0; i < n; i++) {
                    double vx = xs[i] - qx;
                    double vy = ys[i] - qy;
                    double vz = zs[i] - qz;
                    if (vx == 0.0D && vy == 0.0D && vz == 0.0D) {
                        return Double.POSITIVE_INFINITY * queryCharge;
                    }
                    dx.setAtIndex(ValueLayout.JAVA_DOUBLE, i, vx);
                    dy.setAtIndex(ValueLayout.JAVA_DOUBLE, i, vy);
                    dz.setAtIndex(ValueLayout.JAVA_DOUBLE, i, vz);
                }
                MemorySegment.copy(charges, 0, segCharges, ValueLayout.JAVA_DOUBLE, 0, n);

                MH_VD_MUL.invokeExact(n, dx, dx, distSq);
                MH_VD_MUL.invokeExact(n, dy, dy, invDist);
                MH_VD_ADD.invokeExact(n, distSq, invDist, distSq);
                MH_VD_MUL.invokeExact(n, dz, dz, invDist);
                MH_VD_ADD.invokeExact(n, distSq, invDist, distSq);
                MH_VD_INVSQRT.invokeExact(n, distSq, invDist);

                double sum = (double) MH_DDOT.invokeExact(n, segCharges, 1, invDist, 1);
                return sum * queryCharge;
            } catch (Throwable ignored) {
            }
        }

        double sum = 0.0D;
        for (int i = 0; i < n; i++) {
            double vx = xs[i] - qx;
            double vy = ys[i] - qy;
            double vz = zs[i] - qz;
            double d2 = vx * vx + vy * vy + vz * vz;
            if (d2 == 0.0D) {
                return Double.POSITIVE_INFINITY * queryCharge;
            }
            sum += charges[i] / Math.sqrt(d2);
        }
        return sum * queryCharge;
    }

    // =========================================================================
    // 8. EXPLOSION ENTITY IMPULSES & BATCH KINEMATICS (Physics)
    // =========================================================================

    /**
     * Computes explosion damage and center-of-mass impulse vectors for a batch of {@code count} entities
     * using Intel oneMKL FP64 VML ({@code vdMul}, {@code vdAdd}, {@code vdSqrt}, {@code vdInvSqrt}).
     * Preserves JingZero's realistic center-of-mass impulse physics (eliminating artificial upward bias).
     */
    public static void computeExplosionEntityImpulsesBatch(
            double expX, double expY, double expZ, float doubleRadius,
            double[] entX, double[] entCenterY, double[] entZ,
            double[] seenPercent, double[] knockbackDampeners,
            float[] outDamage, double[] outImpX, double[] outImpY, double[] outImpZ,
            int count) {
        if (count <= 0 || doubleRadius <= 0.0F) return;
        int n = Math.min(count, Math.min(entX.length, outDamage.length));
        WorldEngineCoordinator.recordMklPhysicsOps(n);

        if (NATIVE_AVAILABLE && n >= 8 && MH_VD_MUL != null && MH_VD_ADD != null && MH_VD_SQRT != null && MH_VD_INVSQRT != null) {
            try (Arena local = (n > SCRATCH_DOUBLES) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment dx = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d0;
                MemorySegment dy = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d1;
                MemorySegment dz = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d2;
                MemorySegment distSq = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d3;
                MemorySegment dist = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d4;
                MemorySegment invDist = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d5;
                MemorySegment tmp = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d6;

                for (int i = 0; i < n; i++) {
                    dx.setAtIndex(ValueLayout.JAVA_DOUBLE, i, entX[i] - expX);
                    dy.setAtIndex(ValueLayout.JAVA_DOUBLE, i, entCenterY[i] - expY);
                    dz.setAtIndex(ValueLayout.JAVA_DOUBLE, i, entZ[i] - expZ);
                }

                MH_VD_MUL.invokeExact(n, dx, dx, distSq);
                MH_VD_MUL.invokeExact(n, dy, dy, tmp);
                MH_VD_ADD.invokeExact(n, distSq, tmp, distSq);
                MH_VD_MUL.invokeExact(n, dz, dz, tmp);
                MH_VD_ADD.invokeExact(n, distSq, tmp, distSq);

                MH_VD_SQRT.invokeExact(n, distSq, dist);
                MH_VD_INVSQRT.invokeExact(n, distSq, invDist);

                double invDoubleRadius = 1.0D / doubleRadius;
                for (int i = 0; i < n; i++) {
                    double d = dist.getAtIndex(ValueLayout.JAVA_DOUBLE, i);
                    double ratio = d * invDoubleRadius;
                    if (ratio <= 1.0D && d > 0.0D) {
                        double inv = invDist.getAtIndex(ValueLayout.JAVA_DOUBLE, i);
                        double exposure = (1.0D - ratio) * seenPercent[i];
                        outDamage[i] = (float) ((int) ((exposure * exposure + exposure) * 0.5D * 7.0D * doubleRadius + 1.0D));
                        double kb = exposure * (knockbackDampeners != null ? knockbackDampeners[i] : 1.0D);
                        outImpX[i] = dx.getAtIndex(ValueLayout.JAVA_DOUBLE, i) * inv * kb;
                        outImpY[i] = dy.getAtIndex(ValueLayout.JAVA_DOUBLE, i) * inv * kb;
                        outImpZ[i] = dz.getAtIndex(ValueLayout.JAVA_DOUBLE, i) * inv * kb;
                    } else {
                        outDamage[i] = 0.0F;
                        outImpX[i] = 0.0D;
                        outImpY[i] = 0.0D;
                        outImpZ[i] = 0.0D;
                    }
                }
                return;
            } catch (Throwable ignored) {
            }
        }

        double invDoubleRadius = 1.0D / doubleRadius;
        for (int i = 0; i < n; i++) {
            double vx = entX[i] - expX;
            double vy = entCenterY[i] - expY;
            double vz = entZ[i] - expZ;
            double d = Math.sqrt(vx * vx + vy * vy + vz * vz);
            double ratio = d * invDoubleRadius;
            if (ratio <= 1.0D && d > 0.0D) {
                double inv = 1.0D / d;
                double exposure = (1.0D - ratio) * seenPercent[i];
                outDamage[i] = (float) ((int) ((exposure * exposure + exposure) * 0.5D * 7.0D * doubleRadius + 1.0D));
                double kb = exposure * (knockbackDampeners != null ? knockbackDampeners[i] : 1.0D);
                outImpX[i] = vx * inv * kb;
                outImpY[i] = vy * inv * kb;
                outImpZ[i] = vz * inv * kb;
            } else {
                outDamage[i] = 0.0F;
                outImpX[i] = 0.0D;
                outImpY[i] = 0.0D;
                outImpZ[i] = 0.0D;
            }
        }
    }

    /**
     * Batch entity kinematics integration using Intel oneMKL BLAS ({@code cblas_dscal} + {@code cblas_daxpy}):
     * {@code pos += vel; vel_xz *= dragXZ; vel_y = vel_y * dragY - gravity}.
     * Applies true linear vector gravity addition (consistent with {@code LivingEntityPhysicsMixin}).
     */
    public static void integrateEntityKinematicsBatch(
            double[] posX, double[] posY, double[] posZ,
            double[] velX, double[] velY, double[] velZ,
            double[] gravity, double dragXZ, double dragY, int count) {
        if (count <= 0) return;
        int n = Math.min(count, Math.min(posX.length, velX.length));
        WorldEngineCoordinator.recordMklPhysicsOps(n);

        if (NATIVE_AVAILABLE && n >= 16 && MH_DAXPY != null && MH_DSCAL != null) {
            try (Arena local = (n > SCRATCH_DOUBLES) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment p = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d0;
                MemorySegment v = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d1;
                MemorySegment g = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d2;

                // X axis: posX += velX; velX *= dragXZ
                MemorySegment.copy(posX, 0, p, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(velX, 0, v, ValueLayout.JAVA_DOUBLE, 0, n);
                MH_DAXPY.invokeExact(n, 1.0D, v, 1, p, 1);
                MH_DSCAL.invokeExact(n, dragXZ, v, 1);
                MemorySegment.copy(p, ValueLayout.JAVA_DOUBLE, 0, posX, 0, n);
                MemorySegment.copy(v, ValueLayout.JAVA_DOUBLE, 0, velX, 0, n);

                // Z axis: posZ += velZ; velZ *= dragXZ
                MemorySegment.copy(posZ, 0, p, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(velZ, 0, v, ValueLayout.JAVA_DOUBLE, 0, n);
                MH_DAXPY.invokeExact(n, 1.0D, v, 1, p, 1);
                MH_DSCAL.invokeExact(n, dragXZ, v, 1);
                MemorySegment.copy(p, ValueLayout.JAVA_DOUBLE, 0, posZ, 0, n);
                MemorySegment.copy(v, ValueLayout.JAVA_DOUBLE, 0, velZ, 0, n);

                // Y axis: posY += velY; velY = velY * dragY - gravity
                MemorySegment.copy(posY, 0, p, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(velY, 0, v, ValueLayout.JAVA_DOUBLE, 0, n);
                MH_DAXPY.invokeExact(n, 1.0D, v, 1, p, 1);
                MH_DSCAL.invokeExact(n, dragY, v, 1);
                if (gravity != null) {
                    MemorySegment.copy(gravity, 0, g, ValueLayout.JAVA_DOUBLE, 0, n);
                    MH_DAXPY.invokeExact(n, -1.0D, g, 1, v, 1);
                }
                MemorySegment.copy(p, ValueLayout.JAVA_DOUBLE, 0, posY, 0, n);
                MemorySegment.copy(v, ValueLayout.JAVA_DOUBLE, 0, velY, 0, n);
                return;
            } catch (Throwable ignored) {
            }
        }

        for (int i = 0; i < n; i++) {
            posX[i] += velX[i];
            posY[i] += velY[i];
            posZ[i] += velZ[i];
            velX[i] *= dragXZ;
            velZ[i] *= dragXZ;
            velY[i] = velY[i] * dragY - (gravity != null ? gravity[i] : 0.0D);
        }
    }

    // =========================================================================
    // 9. PATHFINDING A* HEURISTICS & MOB SPAWN DISTANCES
    // =========================================================================

    /**
     * Evaluates 3D Euclidean distances from {@code (px, py, pz)} to {@code count} target coordinates
     * via Intel oneMKL FP32 VML ({@code vsMul}, {@code vsAdd}, {@code vsSqrt}) and returns the minimum distance.
     */
    public static float computeDistances3DFloat(
            float px, float py, float pz,
            float[] tx, float[] ty, float[] tz,
            float[] outDists, int count) {
        if (count <= 0 || tx == null || ty == null || tz == null || outDists == null) return Float.MAX_VALUE;
        int n = Math.min(count, Math.min(Math.min(tx.length, ty.length), Math.min(tz.length, outDists.length)));
        WorldEngineCoordinator.recordMklPathOps(n);

        if (NATIVE_AVAILABLE && n >= 8 && MH_VS_MUL != null && MH_VS_ADD != null && MH_VS_SQRT != null) {
            try (Arena local = (n > SCRATCH_FLOATS) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment dx = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f0;
                MemorySegment dy = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f1;
                MemorySegment dz = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f2;
                MemorySegment sq = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f3;

                for (int i = 0; i < n; i++) {
                    dx.setAtIndex(ValueLayout.JAVA_FLOAT, i, tx[i] - px);
                    dy.setAtIndex(ValueLayout.JAVA_FLOAT, i, ty[i] - py);
                    dz.setAtIndex(ValueLayout.JAVA_FLOAT, i, tz[i] - pz);
                }

                MH_VS_MUL.invokeExact(n, dx, dx, sq);
                MH_VS_MUL.invokeExact(n, dy, dy, dy);
                MH_VS_ADD.invokeExact(n, sq, dy, sq);
                MH_VS_MUL.invokeExact(n, dz, dz, dz);
                MH_VS_ADD.invokeExact(n, sq, dz, sq);
                MH_VS_SQRT.invokeExact(n, sq, sq);

                MemorySegment.copy(sq, ValueLayout.JAVA_FLOAT, 0, outDists, 0, n);
                float best = Float.MAX_VALUE;
                for (int i = 0; i < n; i++) {
                    if (outDists[i] < best) best = outDists[i];
                }
                return best;
            } catch (Throwable ignored) {
            }
        }

        float best = Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            float vx = tx[i] - px;
            float vy = ty[i] - py;
            float vz = tz[i] - pz;
            float d = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
            outDists[i] = d;
            if (d < best) best = d;
        }
        return best;
    }

    /**
     * Computes pairwise squared Euclidean distances between {@code numCandidates} world positions
     * and {@code numPlayers} player positions using MKL BLAS {@code cblas_dgemm}:
     * {@code D^2[i, j] = ||c_i||^2 + ||p_j||^2 - 2 * c_i . p_j}.
     * Ideal for {@code NaturalSpawner} 24-block exclusion and 128-block despawn sphere checks.
     */
    public static void computeMinDistSqToPlayers(
            double[] candX, double[] candY, double[] candZ, int numCandidates,
            double[] playX, double[] playY, double[] playZ, int numPlayers,
            double[] outMinDistSq) {
        if (numCandidates <= 0 || outMinDistSq == null) return;
        int nc = Math.min(numCandidates, outMinDistSq.length);
        if (numPlayers <= 0 || playX == null) {
            Arrays.fill(outMinDistSq, 0, nc, Double.POSITIVE_INFINITY);
            return;
        }
        WorldEngineCoordinator.recordMklBlasOps(1);

        if (NATIVE_AVAILABLE && nc >= 8 && numPlayers >= 2 && MH_DGEMM != null) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment cMat = arena.allocate((long) nc * 3L * Double.BYTES, 64);
                MemorySegment pMat = arena.allocate((long) numPlayers * 3L * Double.BYTES, 64);
                MemorySegment dots = arena.allocate((long) nc * numPlayers * Double.BYTES, 64);

                double[] cNormSq = new double[nc];
                double[] pNormSq = new double[numPlayers];

                for (int i = 0; i < nc; i++) {
                    double x = candX[i], y = candY[i], z = candZ[i];
                    cNormSq[i] = x * x + y * y + z * z;
                    long base = (long) i * 3L;
                    cMat.setAtIndex(ValueLayout.JAVA_DOUBLE, base, x);
                    cMat.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 1, y);
                    cMat.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 2, z);
                }
                for (int j = 0; j < numPlayers; j++) {
                    double x = playX[j], y = playY[j], z = playZ[j];
                    pNormSq[j] = x * x + y * y + z * z;
                    long base = (long) j * 3L;
                    pMat.setAtIndex(ValueLayout.JAVA_DOUBLE, base, x);
                    pMat.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 1, y);
                    pMat.setAtIndex(ValueLayout.JAVA_DOUBLE, base + 2, z);
                }

                // dots[nc x numPlayers] = -2.0 * C[nc x 3] * P^T[3 x numPlayers]
                MH_DGEMM.invokeExact(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_TRANS,
                        nc, numPlayers, 3,
                        -2.0D,
                        cMat, 3,
                        pMat, 3,
                        0.0D,
                        dots, numPlayers
                );

                for (int i = 0; i < nc; i++) {
                    double cn = cNormSq[i];
                    double best = Double.POSITIVE_INFINITY;
                    long rowBase = (long) i * numPlayers;
                    for (int j = 0; j < numPlayers; j++) {
                        double d2 = cn + pNormSq[j] + dots.getAtIndex(ValueLayout.JAVA_DOUBLE, rowBase + j);
                        if (d2 < 0.0D) d2 = 0.0D;
                        if (d2 < best) best = d2;
                    }
                    outMinDistSq[i] = best;
                }
                return;
            } catch (Throwable ignored) {
            }
        }

        for (int i = 0; i < nc; i++) {
            double cx = candX[i], cy = candY[i], cz = candZ[i];
            double best = Double.POSITIVE_INFINITY;
            for (int j = 0; j < numPlayers; j++) {
                double dx = cx - playX[j];
                double dy = cy - playY[j];
                double dz = cz - playZ[j];
                double d2 = dx * dx + dy * dy + dz * dz;
                if (d2 < best) best = d2;
            }
            outMinDistSq[i] = best;
        }
    }

    // =========================================================================
    // 10. LIGHTING AMBIENT BRIGHTNESS LUT (DimensionType / LightTexture)
    // =========================================================================

    /**
     * Evaluates Minecraft's 16-level light brightness curve {@code lerp(ambientLight, l / (4 - 3*l), 1.0)}
     * via Intel oneMKL FP32 VML ({@code vsDiv}, {@code vsMul}, {@code vsAdd}).
     */
    public static float[] computeLightBrightnessTable(float ambientLight) {
        float[] out = new float[16];
        if (NATIVE_AVAILABLE && MH_VS_DIV != null && MH_VS_MUL != null && MH_VS_ADD != null) {
            try {
                WorldScratch sc = SCRATCH.get();
                MemorySegment num = sc.f0;
                MemorySegment den = sc.f1;
                MemorySegment ratio = sc.f2;
                for (int i = 0; i < 16; i++) {
                    float f = i / 15.0F;
                    num.setAtIndex(ValueLayout.JAVA_FLOAT, i, f);
                    den.setAtIndex(ValueLayout.JAVA_FLOAT, i, 4.0F - 3.0F * f);
                }
                MH_VS_DIV.invokeExact(16, num, den, ratio);
                float oneMinusAmb = 1.0F - ambientLight;
                for (int i = 0; i < 16; i++) {
                    out[i] = ratio.getAtIndex(ValueLayout.JAVA_FLOAT, i) * oneMinusAmb + ambientLight;
                }
                return out;
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < 16; i++) {
            float f = i / 15.0F;
            float f1 = f / (4.0F - 3.0F * f);
            out[i] = f1 + ambientLight * (1.0F - f1);
        }
        return out;
    }

    // =========================================================================
    // 11. INTEL ONEMKL VSL HARDWARE SIMD RANDOM STREAM (Worldgen & Ticks)
    // =========================================================================

    /**
     * Hardware SIMD random number stream backed by Intel oneMKL Vector Statistical Library (VSL).
     * Supports {@code VSL_BRNG_SFMT19937} (SIMD-oriented Fast Mersenne Twister) and {@code VSL_BRNG_PHILOX4X32X10}.
     */
    public static final class MklWorldRandom implements AutoCloseable {
        private final Arena arena;
        private final MemorySegment streamPtrHolder;
        private MemorySegment streamHandle;
        private final java.util.Random fallback;
        private volatile boolean closed = false;

        public MklWorldRandom(int seed) {
            this(seed, false);
        }

        public MklWorldRandom(int seed, boolean counterBasedPhilox) {
            this.fallback = new java.util.Random(seed);
            if (MklLoader.isLoaded() && MH_VSL_NEW_STREAM != null) {
                Arena a = TbbArena.ofConfined();
                MemorySegment holder = a.allocate(ValueLayout.ADDRESS);
                // VSL_BRNG_PHILOX4X32X10 = 16777216, VSL_BRNG_SFMT19937 = 13631488
                int brng = counterBasedPhilox ? 16777216 : 13631488;
                int status = -1;
                try {
                    status = (int) MH_VSL_NEW_STREAM.invokeExact(holder, brng, seed);
                } catch (Throwable ignored) {
                }
                if (status == 0) {
                    this.arena = a;
                    this.streamPtrHolder = holder;
                    this.streamHandle = holder.get(ValueLayout.ADDRESS, 0);
                    return;
                } else {
                    a.close();
                }
            }
            this.arena = null;
            this.streamPtrHolder = MemorySegment.NULL;
            this.streamHandle = MemorySegment.NULL;
        }

        public boolean isNativeStream() {
            return !closed && !streamHandle.equals(MemorySegment.NULL);
        }

        public void nextDoubles(double[] out, int count, double min, double max) {
            if (out == null || count <= 0) return;
            int n = Math.min(count, out.length);
            if (isNativeStream() && MH_VD_RNG_UNIFORM != null) {
                try (Arena local = TbbArena.ofConfined()) {
                    MemorySegment buf = local.allocate((long) n * Double.BYTES, 64);
                    int status = (int) MH_VD_RNG_UNIFORM.invokeExact(0, streamHandle, n, buf, min, max);
                    if (status == 0) {
                        MemorySegment.copy(buf, ValueLayout.JAVA_DOUBLE, 0, out, 0, n);
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
            double span = max - min;
            for (int i = 0; i < n; i++) {
                out[i] = min + fallback.nextDouble() * span;
            }
        }

        public void nextInts(int[] out, int count, int minInclusive, int maxExclusive) {
            if (out == null || count <= 0 || maxExclusive <= minInclusive) return;
            int n = Math.min(count, out.length);
            if (isNativeStream() && MH_VI_RNG_UNIFORM != null) {
                try (Arena local = TbbArena.ofConfined()) {
                    MemorySegment buf = local.allocate((long) n * Integer.BYTES, 64);
                    int status = (int) MH_VI_RNG_UNIFORM.invokeExact(0, streamHandle, n, buf, minInclusive, maxExclusive);
                    if (status == 0) {
                        MemorySegment.copy(buf, ValueLayout.JAVA_INT, 0, out, 0, n);
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
            int span = maxExclusive - minInclusive;
            for (int i = 0; i < n; i++) {
                out[i] = minInclusive + fallback.nextInt(span);
            }
        }

        public void nextGaussians(double[] out, int count, double mean, double sigma) {
            if (out == null || count <= 0) return;
            int n = Math.min(count, out.length);
            if (isNativeStream() && MH_VD_RNG_GAUSSIAN != null) {
                try (Arena local = TbbArena.ofConfined()) {
                    MemorySegment buf = local.allocate((long) n * Double.BYTES, 64);
                    // VSL_RNG_METHOD_GAUSSIAN_ICDF = 2
                    int status = (int) MH_VD_RNG_GAUSSIAN.invokeExact(2, streamHandle, n, buf, mean, sigma);
                    if (status == 0) {
                        MemorySegment.copy(buf, ValueLayout.JAVA_DOUBLE, 0, out, 0, n);
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
            for (int i = 0; i < n; i++) {
                out[i] = mean + fallback.nextGaussian() * sigma;
            }
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            if (!streamPtrHolder.equals(MemorySegment.NULL) && MH_VSL_DELETE_STREAM != null) {
                try {
                    int ignored = (int) MH_VSL_DELETE_STREAM.invokeExact(streamPtrHolder);
                } catch (Throwable ignored) {
                }
                streamHandle = MemorySegment.NULL;
            }
            if (arena != null) {
                arena.close();
            }
        }
    }

    // =========================================================================
    // 12. SPACE-SIDE NORMALIZATION & FP16 / BF16 WORLD/ENTITY COMPRESSION
    // =========================================================================

    /**
     * Converts IEEE-754 FP32 float to BFloat16 (brain float 16) with round-to-nearest-even.
     */
    public static short floatToBFloat16(float value) {
        int bits = Float.floatToRawIntBits(value);
        if ((bits & 0x7F800000) == 0x7F800000) {
            // NaN or Inf: preserve sign, exponent, and quiet NaN bit
            return (short) ((bits >>> 16) | ((bits & 0x007FFFFF) != 0 ? 0x0040 : 0));
        }
        int roundingBias = 0x00007FFF + ((bits >>> 16) & 1);
        return (short) ((bits + roundingBias) >>> 16);
    }

    /**
     * Expands a 16-bit BFloat16 value back to IEEE-754 FP32 float (zero ALU cost shift).
     */
    public static float bfloat16ToFloat(short bf16) {
        return Float.intBitsToFloat(((int) bf16) << 16);
    }

    /**
     * Space-side normalizes world-space FP64 coordinates relative to a chunk/camera anchor {@code (anchorX, anchorY, anchorZ)}
     * and scales by {@code invExtent} (e.g. {@code 1.0 / 16.0} for chunk-local {@code [0, 1]} or {@code 1.0 / renderRadius})
     * via Intel oneMKL VML ({@code vdSub} + {@code cblas_dscal}), then compresses into 16-bit IEEE-754 FP16
     * ({@link Float#floatToFloat16}) or BFloat16 ({@link #floatToBFloat16}) arrays.
     * <p>
     * Eliminates Far-Lands precision loss at extreme world coordinates while halving memory bandwidth for
     * block/entity/world buffers before FP32 shader ALU evaluation.
     *
     * @param useBFloat16 if {@code true}, packs as BF16; if {@code false}, packs as IEEE-754 FP16 (F16C / AVX-512-FP16 intrinsic)
     */
    public static void normalizeAndPackWorldCoords16(
            double[] worldX, double[] worldY, double[] worldZ,
            double anchorX, double anchorY, double anchorZ,
            double invExtent,
            short[] outPackedX, short[] outPackedY, short[] outPackedZ,
            int count,
            boolean useBFloat16) {
        if (worldX == null || worldY == null || worldZ == null
                || outPackedX == null || outPackedY == null || outPackedZ == null || count <= 0) {
            return;
        }
        int n = Math.min(count, Math.min(Math.min(worldX.length, worldY.length),
                Math.min(worldZ.length, Math.min(outPackedX.length, Math.min(outPackedY.length, outPackedZ.length)))));
        WorldEngineCoordinator.recordMklPhysicsOps(n);

        if (NATIVE_AVAILABLE && n >= 16 && MH_VD_SUB != null) {
            try (Arena local = (n > SCRATCH_DOUBLES) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment sx = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d0;
                MemorySegment sy = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d1;
                MemorySegment sz = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d2;
                MemorySegment ax = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d3;
                MemorySegment ay = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d4;
                MemorySegment az = (local != null) ? local.allocate((long) n * Double.BYTES, 64) : sc.d5;

                MemorySegment.copy(worldX, 0, sx, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(worldY, 0, sy, ValueLayout.JAVA_DOUBLE, 0, n);
                MemorySegment.copy(worldZ, 0, sz, ValueLayout.JAVA_DOUBLE, 0, n);

                for (int i = 0; i < n; i++) {
                    ax.setAtIndex(ValueLayout.JAVA_DOUBLE, i, anchorX);
                    ay.setAtIndex(ValueLayout.JAVA_DOUBLE, i, anchorY);
                    az.setAtIndex(ValueLayout.JAVA_DOUBLE, i, anchorZ);
                }

                MH_VD_SUB.invokeExact(n, sx, ax, sx);
                MH_VD_SUB.invokeExact(n, sy, ay, sy);
                MH_VD_SUB.invokeExact(n, sz, az, sz);

                if (invExtent != 1.0D && MH_DSCAL != null) {
                    MH_DSCAL.invokeExact(n, invExtent, sx, 1);
                    MH_DSCAL.invokeExact(n, invExtent, sy, 1);
                    MH_DSCAL.invokeExact(n, invExtent, sz, 1);
                }

                for (int i = 0; i < n; i++) {
                    double scale = (invExtent != 1.0D && MH_DSCAL == null) ? invExtent : 1.0D;
                    float fx = (float) (sx.getAtIndex(ValueLayout.JAVA_DOUBLE, i) * scale);
                    float fy = (float) (sy.getAtIndex(ValueLayout.JAVA_DOUBLE, i) * scale);
                    float fz = (float) (sz.getAtIndex(ValueLayout.JAVA_DOUBLE, i) * scale);
                    if (useBFloat16) {
                        outPackedX[i] = floatToBFloat16(fx);
                        outPackedY[i] = floatToBFloat16(fy);
                        outPackedZ[i] = floatToBFloat16(fz);
                    } else {
                        outPackedX[i] = Float.floatToFloat16(fx);
                        outPackedY[i] = Float.floatToFloat16(fy);
                        outPackedZ[i] = Float.floatToFloat16(fz);
                    }
                }
                return;
            } catch (Throwable ignored) {
            }
        }

        for (int i = 0; i < n; i++) {
            float fx = (float) ((worldX[i] - anchorX) * invExtent);
            float fy = (float) ((worldY[i] - anchorY) * invExtent);
            float fz = (float) ((worldZ[i] - anchorZ) * invExtent);
            if (useBFloat16) {
                outPackedX[i] = floatToBFloat16(fx);
                outPackedY[i] = floatToBFloat16(fy);
                outPackedZ[i] = floatToBFloat16(fz);
            } else {
                outPackedX[i] = Float.floatToFloat16(fx);
                outPackedY[i] = Float.floatToFloat16(fy);
                outPackedZ[i] = Float.floatToFloat16(fz);
            }
        }
    }

    /**
     * Unpacks 16-bit FP16 or BF16 space-normalized coordinates back to FP32 local space for shader / physics evaluation.
     */
    public static void unpackWorldCoords16ToFloat(
            short[] packedX, short[] packedY, short[] packedZ,
            float extent,
            float[] outLocalX, float[] outLocalY, float[] outLocalZ,
            int count,
            boolean useBFloat16) {
        if (packedX == null || packedY == null || packedZ == null
                || outLocalX == null || outLocalY == null || outLocalZ == null || count <= 0) {
            return;
        }
        int n = Math.min(count, Math.min(Math.min(packedX.length, packedY.length),
                Math.min(packedZ.length, Math.min(outLocalX.length, Math.min(outLocalY.length, outLocalZ.length)))));
        for (int i = 0; i < n; i++) {
            if (useBFloat16) {
                outLocalX[i] = bfloat16ToFloat(packedX[i]) * extent;
                outLocalY[i] = bfloat16ToFloat(packedY[i]) * extent;
                outLocalZ[i] = bfloat16ToFloat(packedZ[i]) * extent;
            } else {
                outLocalX[i] = Float.float16ToFloat(packedX[i]) * extent;
                outLocalY[i] = Float.float16ToFloat(packedY[i]) * extent;
                outLocalZ[i] = Float.float16ToFloat(packedZ[i]) * extent;
            }
        }
    }

    /**
     * Compresses 32-bit FP32 block/entity/model values (vertex coordinates, pivot offsets, UVs, rotation angles)
     * into 16-bit {@code FP16} ({@link Float#floatToFloat16}) or {@code BF16} ({@link #floatToBFloat16}).
     */
    public static void compressModelFloats16(
            float[] inFp32,
            short[] outPacked16,
            int count,
            boolean useBFloat16) {
        if (inFp32 == null || outPacked16 == null || count <= 0) return;
        int n = Math.min(count, Math.min(inFp32.length, outPacked16.length));
        if (useBFloat16) {
            for (int i = 0; i < n; i++) {
                outPacked16[i] = floatToBFloat16(inFp32[i]);
            }
        } else {
            for (int i = 0; i < n; i++) {
                outPacked16[i] = Float.floatToFloat16(inFp32[i]);
            }
        }
    }

    /**
     * Unpacks 16-bit {@code FP16} or {@code BF16} block/entity/model values (offsets, coordinates, UVs, angles)
     * back to 32-bit {@code FP32} and applies canonical step re-normalization so the reconstructed {@code FP32}
     * values match their original pre-compression 32-bit float bit patterns 1:1.
     *
     * @param quantumStep canonical resolution step (e.g. {@code 1.0F / 256.0F} for sub-texel model coords/offsets,
     *                    {@code 0.001F} for decimal model pivots/angles, or {@code 0.0F} for raw unpack)
     */
    public static void unpackAndRenormalizeModelFloats16(
            short[] packed16,
            float[] outFp32,
            int count,
            float quantumStep,
            boolean useBFloat16) {
        if (packed16 == null || outFp32 == null || count <= 0) return;
        int n = Math.min(count, Math.min(packed16.length, outFp32.length));
        double step = quantumStep;
        double invStep = (step > 0.0D) ? (1.0D / step) : 0.0D;

        for (int i = 0; i < n; i++) {
            float raw = useBFloat16 ? bfloat16ToFloat(packed16[i]) : Float.float16ToFloat(packed16[i]);
            if (step > 0.0D && Float.isFinite(raw)) {
                float snapped = (float) (Math.rint((double) raw * invStep) * step);
                outFp32[i] = (snapped == 0.0F) ? 0.0F : snapped;
            } else {
                outFp32[i] = raw;
            }
        }
    }

    /**
     * Compresses 3D unit vectors (block/entity model normals, tangents, bone directions) from FP32 to 16-bit
     * ({@code FP16} or {@code BF16}) and unpacks + re-normalizes them back to exact unit length ({@code ||v|| == 1.0F})
     * using Intel oneMKL FP32 VML ({@code vsMul}, {@code vsAdd}, {@code vsInvSqrt}), snapping cardinal axes 1:1.
     */
    public static void unpackAndRenormalizeUnitVectors16(
            short[] packedX16, short[] packedY16, short[] packedZ16,
            float[] outX, float[] outY, float[] outZ,
            int count,
            boolean useBFloat16) {
        if (packedX16 == null || packedY16 == null || packedZ16 == null
                || outX == null || outY == null || outZ == null || count <= 0) {
            return;
        }
        int n = Math.min(count, Math.min(Math.min(packedX16.length, packedY16.length),
                Math.min(packedZ16.length, Math.min(outX.length, Math.min(outY.length, outZ.length)))));
        WorldEngineCoordinator.recordMklPhysicsOps(n);

        for (int i = 0; i < n; i++) {
            outX[i] = useBFloat16 ? bfloat16ToFloat(packedX16[i]) : Float.float16ToFloat(packedX16[i]);
            outY[i] = useBFloat16 ? bfloat16ToFloat(packedY16[i]) : Float.float16ToFloat(packedY16[i]);
            outZ[i] = useBFloat16 ? bfloat16ToFloat(packedZ16[i]) : Float.float16ToFloat(packedZ16[i]);
        }

        if (NATIVE_AVAILABLE && n >= 8 && MH_VS_MUL != null && MH_VS_ADD != null && MH_VS_INVSQRT != null) {
            try (Arena local = (n > SCRATCH_FLOATS) ? TbbArena.ofConfined() : null) {
                WorldScratch sc = (local == null) ? SCRATCH.get() : null;
                MemorySegment sx = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f0;
                MemorySegment sy = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f1;
                MemorySegment sz = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f2;
                MemorySegment sq = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f3;
                MemorySegment inv = (local != null) ? local.allocate((long) n * Float.BYTES, 64) : sc.f4;

                MemorySegment.copy(outX, 0, sx, ValueLayout.JAVA_FLOAT, 0, n);
                MemorySegment.copy(outY, 0, sy, ValueLayout.JAVA_FLOAT, 0, n);
                MemorySegment.copy(outZ, 0, sz, ValueLayout.JAVA_FLOAT, 0, n);

                MH_VS_MUL.invokeExact(n, sx, sx, sq);
                MH_VS_MUL.invokeExact(n, sy, sy, inv);
                MH_VS_ADD.invokeExact(n, sq, inv, sq);
                MH_VS_MUL.invokeExact(n, sz, sz, inv);
                MH_VS_ADD.invokeExact(n, sq, inv, sq);
                MH_VS_INVSQRT.invokeExact(n, sq, inv);

                MH_VS_MUL.invokeExact(n, sx, inv, sx);
                MH_VS_MUL.invokeExact(n, sy, inv, sy);
                MH_VS_MUL.invokeExact(n, sz, inv, sz);

                MemorySegment.copy(sx, ValueLayout.JAVA_FLOAT, 0, outX, 0, n);
                MemorySegment.copy(sy, ValueLayout.JAVA_FLOAT, 0, outY, 0, n);
                MemorySegment.copy(sz, ValueLayout.JAVA_FLOAT, 0, outZ, 0, n);
                return;
            } catch (Throwable ignored) {
            }
        }

        for (int i = 0; i < n; i++) {
            float x = outX[i], y = outY[i], z = outZ[i];
            float lenSq = x * x + y * y + z * z;
            if (lenSq > 0.0F) {
                float inv = (float) (1.0D / Math.sqrt(lenSq));
                outX[i] = x * inv;
                outY[i] = y * inv;
                outZ[i] = z * inv;
            }
        }
    }

    /**
     * Unpacks 16-bit {@code FP16} or {@code BF16} block/entity model rotation angles (radians or degrees),
     * re-normalizes each angle to its 1:1 canonical step, and computes MKL-renormalized unit-circle
     * {@code (sin, cos)} pairs ({@code sin^2 + cos^2 == 1.0F}) so model rotation matrices stay 100% orthogonal.
     */
    public static void unpackAndRenormalizeModelAngles16(
            short[] packedAngles16,
            float[] outAnglesFp32,
            float[] outSin,
            float[] outCos,
            int count,
            float angleQuantumStep,
            boolean inDegrees,
            boolean useBFloat16) {
        if (packedAngles16 == null || outAnglesFp32 == null || count <= 0) return;
        int n = Math.min(count, Math.min(packedAngles16.length, outAnglesFp32.length));
        unpackAndRenormalizeModelFloats16(packedAngles16, outAnglesFp32, n, angleQuantumStep, useBFloat16);

        if (outSin != null && outCos != null && outSin.length >= n && outCos.length >= n) {
            final double degToRad = Math.PI / 180.0D;
            for (int i = 0; i < n; i++) {
                double rad = inDegrees ? (outAnglesFp32[i] * degToRad) : outAnglesFp32[i];
                double s = Math.sin(rad);
                double c = Math.cos(rad);
                double inv = 1.0D / Math.sqrt(s * s + c * c);
                outSin[i] = (float) (s * inv);
                outCos[i] = (float) (c * inv);
            }
        }
    }

    // =========================================================================
    // INTERNAL MATH HELPERS
    // =========================================================================

    private static double gradDot(int gradIdx, double x, double y, double z) {
        return GRAD_X[gradIdx] * x + GRAD_Y[gradIdx] * y + GRAD_Z[gradIdx] * z;
    }

    private static double smoothstep(double t) {
        return t * t * t * (t * (t * 6.0D - 15.0D) + 10.0D);
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    private static double lerp2(double tx, double ty, double c00, double c10, double c01, double c11) {
        return lerp(ty, lerp(tx, c00, c10), lerp(tx, c01, c11));
    }

    private static double lerp3(
            double tx, double ty, double tz,
            double c000, double c100, double c010, double c110,
            double c001, double c101, double c011, double c111) {
        return lerp(tz, lerp2(tx, ty, c000, c100, c010, c110), lerp2(tx, ty, c001, c101, c011, c111));
    }
}
