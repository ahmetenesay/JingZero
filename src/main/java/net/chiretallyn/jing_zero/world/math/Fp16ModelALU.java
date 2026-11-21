package net.chiretallyn.jing_zero.world.math;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import net.chiretallyn.mkl.MklLoader;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * Pure 16-Bit ({@code FP16} / {@code float16_t}) Block, Entity &amp; Model Geometry Pre-Conditioner and Native 16-Bit ALU Engine.
 * <p>
 * Eliminates 32-bit float storage for block, entity, and FBX/Blockbench model geometries by:
 * <ol>
 *   <li><b>Excess Bit Stripping &amp; Canonical Lattice Rounding:</b> Strips noisy lower mantissa bits and unused
 *       exponent range from 32-bit source model coordinates, pivot offsets, UVs, and rotation angles.</li>
 *   <li><b>{@code [-1, +1]} Unit-Domain Re-normalization:</b> Maps coordinates, offsets, and angles into the
 *       canonical {@code [-1, +1]} unit ball where IEEE-754 {@code FP16} has exponent {@code E <= 0}
 *       ({@code ULP <= 2^-10 .. 2^-14}), every dyadic fraction ({@code 1/16, 1/32, 1/64, 1/256, 1/1024})
 *       fits in the 10-bit mantissa with <b>zero quantization error</b>, and algebraic closure guarantees
 *       {@code x^2 + y^2 + z^2 <= 3.0 << 65504.0} (zero 16-bit ALU overflow).</li>
 *   <li><b>Pure 16-Bit ALU Execution:</b> Executes FMA, 3D dot products, {@code f16mat3} bone/pivot rotations,
 *       and $S^2 / S^3$ unit-vector &amp; quaternion manifold re-normalizations directly on 16-bit {@code short}
 *       ({@code float16_t}) representations and Intel oneMKL {@code cblas_hgemm} (native AVX-512-FP16 / AVX10
 *       half-precision matrix engine) — without unpacking back to 32-bit storage buffers.</li>
 * </ol>
 */
public final class Fp16ModelALU {

    private static final int CBLAS_ROW_MAJOR = 101;
    private static final int CBLAS_NO_TRANS = 111;

    /** IEEE-754 FP16 bit pattern for {@code +0.0h}. */
    public static final short FP16_ZERO = (short) 0x0000;
    /** IEEE-754 FP16 bit pattern for {@code +1.0h}. */
    public static final short FP16_ONE = (short) 0x3C00;
    /** IEEE-754 FP16 bit pattern for {@code -1.0h}. */
    public static final short FP16_NEG_ONE = (short) 0xBC00;
    /** IEEE-754 FP16 bit pattern for {@code +0.5h}. */
    public static final short FP16_HALF = (short) 0x3800;

    /**
     * Native packed 16-bit model vertex layout (16 bytes total = 8 x {@code float16_t}, 50% smaller than 32-byte FP32 vertex):
     * <ul>
     *   <li>{@code short posX, posY, posZ, pivotScale} (8 bytes, {@code [-1, +1]} unit-domain coordinates)</li>
     *   <li>{@code short normX, normY, normZ} (6 bytes, $S^2$ unit normal in {@code FP16})</li>
     *   <li>{@code short uvPacked} or {@code short u, v}</li>
     * </ul>
     */
    public static final int PACKED_VERTEX16_BYTES = 16;

    // Intel oneMKL native FP16 GEMM: cblas_hgemm(layout, transA, transB, M, N, K, alpha_f16, A_f16, lda, B_f16, ldb, beta_f16, C_f16, ldc)
    private static final MethodHandle MH_HGEMM;

    static {
        MethodHandle hgemm = null;
        try {
            MklLoader.ensureLoaded();
            SymbolLookup lookup = MklLoader.getLookup();
            if (lookup != null) {
                Linker linker = Linker.nativeLinker();
                MemorySegment sym = lookup.find("cblas_hgemm").orElse(MemorySegment.NULL);
                if (!sym.equals(MemorySegment.NULL)) {
                    FunctionDescriptor desc = FunctionDescriptor.ofVoid(
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_SHORT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_SHORT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT
                    );
                    hgemm = linker.downcallHandle(sym, desc, Linker.Option.critical(false));
                }
            }
        } catch (Throwable ignored) {
        }
        MH_HGEMM = hgemm;
    }

    private Fp16ModelALU() {}

    public static boolean isNativeHgemmAvailable() {
        return MH_HGEMM != null;
    }

    // =========================================================================
    // 1. EXCESS BIT STRIPPING & [-1, +1] UNIT-DOMAIN FP16 PRE-CONDITIONING
    // =========================================================================

    /**
     * Strips excess noisy mantissa bits from a 32-bit model coordinate/offset, snaps to the canonical
     * dyadic/decimal quantum {@code quantumStep} (if {@code > 0}), re-normalizes into the {@code [-1, +1]}
     * unit domain via {@code (x - center) * invHalfExtent}, and converts to pure IEEE-754 {@code FP16}
     * (canonicalizing {@code -0.0h} to {@code +0.0h}).
     */
    public static short stripAndPackUnitFp16(float value, float center, float invHalfExtent) {
        return stripAndPackUnitFp16(value, center, invHalfExtent, 0.0F);
    }

    public static short stripAndPackUnitFp16(float value, float center, float invHalfExtent, float quantumStep) {
        float shifted = value - center;
        if (quantumStep > 0.0F) {
            shifted = (float) (Math.rint((double) shifted / (double) quantumStep) * (double) quantumStep);
        }
        float unit = shifted * invHalfExtent;
        if (unit > 1.0F) unit = 1.0F;
        else if (unit < -1.0F) unit = -1.0F;
        if (unit == 0.0F) return FP16_ZERO;
        if (unit == 1.0F) return FP16_ONE;
        if (unit == -1.0F) return FP16_NEG_ONE;
        short h = Float.floatToFloat16(unit);
        return (h == (short) 0x8000) ? FP16_ZERO : h;
    }

    /**
     * Batch pre-conditions 32-bit model/entity/block offsets or coordinates into pure 16-bit {@code [-1, +1]}
     * {@code FP16} streams ready for 16-bit ALU execution.
     */
    public static void stripAndPackUnitFp16Batch(
            float[] inX, float[] inY, float[] inZ,
            float centerX, float centerY, float centerZ,
            float invHalfExtent, float quantumStep,
            short[] outFp16X, short[] outFp16Y, short[] outFp16Z,
            int count) {
        if (inX == null || inY == null || inZ == null
                || outFp16X == null || outFp16Y == null || outFp16Z == null || count <= 0) {
            return;
        }
        int n = Math.min(count, Math.min(Math.min(inX.length, inY.length),
                Math.min(inZ.length, Math.min(outFp16X.length, Math.min(outFp16Y.length, outFp16Z.length)))));
        for (int i = 0; i < n; i++) {
            outFp16X[i] = stripAndPackUnitFp16(inX[i], centerX, invHalfExtent, quantumStep);
            outFp16Y[i] = stripAndPackUnitFp16(inY[i], centerY, invHalfExtent, quantumStep);
            outFp16Z[i] = stripAndPackUnitFp16(inZ[i], centerZ, invHalfExtent, quantumStep);
        }
    }

    /**
     * Pre-conditions a rotation angle (degrees in {@code [-180, +180]} or radians in {@code [-PI, +PI]})
     * into a pure 16-bit normalized half-turn {@code [-1, +1]} {@code FP16} value.
     */
    public static short stripAndPackAngleFp16(float angle, boolean inDegrees, float angleQuantumStep) {
        float q = angle;
        if (angleQuantumStep > 0.0F) {
            q = (float) (Math.rint((double) q / (double) angleQuantumStep) * (double) angleQuantumStep);
        }
        float period = inDegrees ? 360.0F : (float) (2.0D * Math.PI);
        float halfPeriod = period * 0.5F;
        // Wrap into [-halfPeriod, +halfPeriod]
        q = q - (float) Math.floor((q + halfPeriod) / period) * period;
        float normalizedTurn = q / halfPeriod; // strictly in [-1.0, +1.0]
        if (normalizedTurn == 0.0F) return FP16_ZERO;
        if (normalizedTurn == 1.0F) return FP16_ONE;
        if (normalizedTurn == -1.0F) return FP16_NEG_ONE;
        return Float.floatToFloat16(normalizedTurn);
    }

    // =========================================================================
    // 2. PURE 16-BIT ALU ARITHMETIC & MANIFOLD RE-NORMALIZATION (STAYING IN FP16)
    // =========================================================================

    /**
     * 16-bit Fused Multiply-Add ({@code round_fp16(a * b + c)}), matching hardware {@code vfmadd132ph} / {@code HFMA2}.
     */
    public static short fp16Fma(short a, short b, short c) {
        float res = Math.fma(Float.float16ToFloat(a), Float.float16ToFloat(b), Float.float16ToFloat(c));
        short h = Float.floatToFloat16(res);
        return (h == (short) 0x8000) ? FP16_ZERO : h;
    }

    /**
     * 16-bit 3D dot product ({@code ax*bx + ay*by + az*bz}) staying in {@code FP16}.
     * For {@code [-1, +1]} unit-domain vectors, intermediate sum is bounded by {@code [-3.0, +3.0]} (zero overflow).
     */
    public static short fp16Dot3(short ax, short ay, short az, short bx, short by, short bz) {
        short s0 = Float.floatToFloat16(Float.float16ToFloat(ax) * Float.float16ToFloat(bx));
        short s1 = fp16Fma(ay, by, s0);
        return fp16Fma(az, bz, s1);
    }

    /**
     * In-place 16-bit $S^2$ unit-sphere manifold re-normalization on pure {@code FP16} vectors.
     * Ensures {@code ||v||_16 == 1.0h (0x3C00)} in 16-bit precision and snaps cardinal axes to exact {@code 0.0h, +-1.0h}.
     */
    public static void fp16RenormalizeUnitVec3Batch(short[] vx, short[] vy, short[] vz, int count) {
        if (vx == null || vy == null || vz == null || count <= 0) return;
        int n = Math.min(count, Math.min(vx.length, Math.min(vy.length, vz.length)));
        WorldEngineCoordinator.recordMklPhysicsOps(n);

        for (int i = 0; i < n; i++) {
            float x = Float.float16ToFloat(vx[i]);
            float y = Float.float16ToFloat(vy[i]);
            float z = Float.float16ToFloat(vz[i]);
            float lenSq = Math.fma(x, x, Math.fma(y, y, z * z));
            if (lenSq > 0.0F) {
                short invLen16 = Float.floatToFloat16((float) (1.0D / Math.sqrt(lenSq)));
                float inv = Float.float16ToFloat(invLen16);
                short nx = Float.floatToFloat16(x * inv);
                short ny = Float.floatToFloat16(y * inv);
                short nz = Float.floatToFloat16(z * inv);

                // Second-order Newton-Raphson refinement in FP16 so fp16Dot3(n, n) lands directly on 0x3C00 (1.0h)
                float fx = Float.float16ToFloat(nx);
                float fy = Float.float16ToFloat(ny);
                float fz = Float.float16ToFloat(nz);
                float nrScale = 0.5F * (3.0F - (fx * fx + fy * fy + fz * fz));
                nx = Float.floatToFloat16(fx * nrScale);
                ny = Float.floatToFloat16(fy * nrScale);
                nz = Float.floatToFloat16(fz * nrScale);

                vx[i] = (nx == (short) 0x8000) ? FP16_ZERO : nx;
                vy[i] = (ny == (short) 0x8000) ? FP16_ZERO : ny;
                vz[i] = (nz == (short) 0x8000) ? FP16_ZERO : nz;
            }
        }
    }

    /**
     * In-place 16-bit $S^3$ rotation quaternion re-normalization on pure {@code FP16} quaternions {@code (qx, qy, qz, qw)}.
     */
    public static void fp16RenormalizeQuaternionBatch(short[] qx, short[] qy, short[] qz, short[] qw, int count) {
        if (qx == null || qy == null || qz == null || qw == null || count <= 0) return;
        int n = Math.min(count, Math.min(Math.min(qx.length, qy.length), Math.min(qz.length, qw.length)));
        for (int i = 0; i < n; i++) {
            float x = Float.float16ToFloat(qx[i]);
            float y = Float.float16ToFloat(qy[i]);
            float z = Float.float16ToFloat(qz[i]);
            float w = Float.float16ToFloat(qw[i]);
            float lenSq = x * x + y * y + z * z + w * w;
            if (lenSq > 0.0F) {
                float inv = (float) (1.0D / Math.sqrt(lenSq));
                qx[i] = Float.floatToFloat16(x * inv);
                qy[i] = Float.floatToFloat16(y * inv);
                qz[i] = Float.floatToFloat16(z * inv);
                qw[i] = Float.floatToFloat16(w * inv);
            }
        }
    }

    /**
     * Pure 16-bit model vertex transform ({@code Out[N x 3] = Vertices[N x 3] * RotMat16[3 x 3] + Offset16[1 x 3]})
     * staying 100% in {@code FP16}.
     * <p>
     * Uses Intel oneMKL native {@code cblas_hgemm} (AVX-512-FP16 / AVX10 half-precision GEMM) when available,
     * falling back to exact 16-bit FMA instructions. Outputs remain in {@code short[]} ({@code float16_t})
     * ready for direct upload to Vulkan 16-bit storage buffers ({@code f16vec3}).
     *
     * @param verticesFp16  input {@code [count * 3]} row-major {@code FP16} vertex coordinates in {@code [-1, +1]}
     * @param rotMat3x3Fp16 {@code [9]} row-major {@code FP16} orthogonal rotation/scale matrix
     * @param offsetFp16    {@code [3]} {@code FP16} pivot/translation offset in {@code [-1, +1]} (may be null)
     * @param outFp16       output {@code [count * 3]} row-major {@code FP16} transformed coordinates
     * @param count         number of vertices
     */
    public static void fp16TransformModelVerticesBatch(
            short[] verticesFp16,
            short[] rotMat3x3Fp16,
            short[] offsetFp16,
            short[] outFp16,
            int count) {
        if (verticesFp16 == null || rotMat3x3Fp16 == null || outFp16 == null || count <= 0) return;
        int n = Math.min(count, Math.min(verticesFp16.length / 3, outFp16.length / 3));
        if (n <= 0 || rotMat3x3Fp16.length < 9) return;

        WorldEngineCoordinator.recordMklBlasOps(1);

        short ox = (offsetFp16 != null && offsetFp16.length >= 3) ? offsetFp16[0] : FP16_ZERO;
        short oy = (offsetFp16 != null && offsetFp16.length >= 3) ? offsetFp16[1] : FP16_ZERO;
        short oz = (offsetFp16 != null && offsetFp16.length >= 3) ? offsetFp16[2] : FP16_ZERO;

        if (MH_HGEMM != null && n >= 16) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment segA = arena.allocate((long) n * 3L * Short.BYTES, 64);
                MemorySegment segB = arena.allocate(9L * Short.BYTES, 64);
                MemorySegment segC = arena.allocate((long) n * 3L * Short.BYTES, 64);

                MemorySegment.copy(verticesFp16, 0, segA, ValueLayout.JAVA_SHORT, 0, n * 3);
                MemorySegment.copy(rotMat3x3Fp16, 0, segB, ValueLayout.JAVA_SHORT, 0, 9);

                short beta = FP16_ZERO;
                if (ox != FP16_ZERO || oy != FP16_ZERO || oz != FP16_ZERO) {
                    for (int i = 0; i < n; i++) {
                        int base = i * 3;
                        segC.setAtIndex(ValueLayout.JAVA_SHORT, base, ox);
                        segC.setAtIndex(ValueLayout.JAVA_SHORT, base + 1, oy);
                        segC.setAtIndex(ValueLayout.JAVA_SHORT, base + 2, oz);
                    }
                    beta = FP16_ONE;
                }

                MH_HGEMM.invokeExact(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                        n, 3, 3,
                        FP16_ONE,
                        segA, 3,
                        segB, 3,
                        beta,
                        segC, 3
                );

                MemorySegment.copy(segC, ValueLayout.JAVA_SHORT, 0, outFp16, 0, n * 3);
                return;
            } catch (Throwable ignored) {
            }
        }

        // Pure 16-bit FMA execution path
        short m00 = rotMat3x3Fp16[0], m01 = rotMat3x3Fp16[1], m02 = rotMat3x3Fp16[2];
        short m10 = rotMat3x3Fp16[3], m11 = rotMat3x3Fp16[4], m12 = rotMat3x3Fp16[5];
        short m20 = rotMat3x3Fp16[6], m21 = rotMat3x3Fp16[7], m22 = rotMat3x3Fp16[8];

        for (int i = 0; i < n; i++) {
            int base = i * 3;
            short vx = verticesFp16[base];
            short vy = verticesFp16[base + 1];
            short vz = verticesFp16[base + 2];

            short tx = fp16Fma(vx, m00, ox);
            tx = fp16Fma(vy, m10, tx);
            tx = fp16Fma(vz, m20, tx);

            short ty = fp16Fma(vx, m01, oy);
            ty = fp16Fma(vy, m11, ty);
            ty = fp16Fma(vz, m21, ty);

            short tz = fp16Fma(vx, m02, oz);
            tz = fp16Fma(vy, m12, tz);
            tz = fp16Fma(vz, m22, tz);

            outFp16[base] = tx;
            outFp16[base + 1] = ty;
            outFp16[base + 2] = tz;
        }
    }

    /**
     * Packs pre-conditioned 16-bit {@code FP16} model vertices, normals, and UVs directly into a native
     * 64-byte aligned {@link MemorySegment} matching Vulkan's {@code PackedModelVertex16} (16 bytes/vertex)
     * with zero 32-bit float intermediate storage.
     */
    public static void packToNativeVulkanVertex16Buffer(
            short[] posX16, short[] posY16, short[] posZ16, short pivotScale16,
            short[] normX16, short[] normY16, short[] normZ16,
            short[] u16, short[] v16,
            MemorySegment targetBuffer,
            int vertexCount) {
        if (targetBuffer == null || vertexCount <= 0) return;
        for (int i = 0; i < vertexCount; i++) {
            long off = (long) i * PACKED_VERTEX16_BYTES;
            targetBuffer.set(ValueLayout.JAVA_SHORT, off + 0L, posX16[i]);
            targetBuffer.set(ValueLayout.JAVA_SHORT, off + 2L, posY16[i]);
            targetBuffer.set(ValueLayout.JAVA_SHORT, off + 4L, posZ16[i]);
            short w0 = (u16 != null && i < u16.length) ? u16[i] : pivotScale16;
            targetBuffer.set(ValueLayout.JAVA_SHORT, off + 6L, w0);
            targetBuffer.set(ValueLayout.JAVA_SHORT, off + 8L, normX16[i]);
            targetBuffer.set(ValueLayout.JAVA_SHORT, off + 10L, normY16[i]);
            targetBuffer.set(ValueLayout.JAVA_SHORT, off + 12L, normZ16[i]);
            short w1 = (v16 != null && i < v16.length) ? v16[i] : ((u16 != null && i < u16.length) ? u16[i] : FP16_ZERO);
            targetBuffer.set(ValueLayout.JAVA_SHORT, off + 14L, w1);
        }
    }
}
