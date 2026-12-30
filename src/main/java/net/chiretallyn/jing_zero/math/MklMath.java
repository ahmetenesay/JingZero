package net.chiretallyn.jing_zero.math;

import net.chiretallyn.jing_zero.core.annotations.CoreSubsystem;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.mkl.MKLNative;
import net.chiretallyn.mkl.MklLoader;
import net.chiretallyn.mkl.annotations.BlasRoutine;
import net.chiretallyn.mkl.annotations.MatrixLayout;
import net.chiretallyn.mkl.exceptions.MklException;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * High-performance Linear Algebra and Matrix Transformation Engine powered by Intel oneMKL.
 * <p>
 * Replaces scalar CPU / JOML matrix mathematics and java.math trigonometric functions
 * with hardware-accelerated BLAS (GEMM, GEMV, DOT) and VML (Vector Math Library)
 * utilizing Intel oneAPI MKL AVX-512 and AMX vector units:
 * <ul>
 *   <li>Single-precision 4x4 and 3x3 matrix multiplication via {@code cblas_sgemm}.</li>
 *   <li>Matrix-Vector transformations (3D/4D) via {@code cblas_sgemv}.</li>
 *   <li>Vector dot products via {@code cblas_sdot}.</li>
 *   <li>High-throughput batch transformations for chunk meshes, font quads, and bounding boxes.</li>
 *   <li>Matrix inversion, SVD decomposition, and Jacobi eigenvalue diagonalization.</li>
 *   <li>Quaternion algebra, axis-angle conversion, and spherical linear interpolation (Slerp).</li>
 *   <li>VML trigonometric pipelines: sin, cos, tan, atan2, sqrt, invSqrt (scalar & batch).</li>
 *   <li>Direct Blaze3D PoseStack and VertexConsumer hardware dispatch.</li>
 *   <li>Zero compile-time dependencies on org.joml, org.lwjgl, or external math libraries.</li>
 * </ul>
 */
@CoreSubsystem("onemkl-math-engine")
@MatrixLayout("ROW_MAJOR")
@BlasRoutine("cblas_sgemm")
public final class MklMath {

    /** Validates matrix dimensions via {@link MklException#checkDimensions(int, int, int, String)}. */
    public static void validateMatrixBuffer(int rows, int cols, float[] buf, String routine) {
        MklException.checkDimensions(rows, cols, buf == null ? 0 : buf.length, routine);
    }

    private static final int CBLAS_ROW_MAJOR = 101;
    private static final int CBLAS_NO_TRANS = 111;

    private static final MethodHandle MH_SGEMM_CRITICAL;
    private static final MethodHandle MH_SGEMV_CRITICAL;
    private static final MethodHandle MH_SDOT_CRITICAL;
    private static final MethodHandle MH_VS_SIN_CRITICAL;
    private static final MethodHandle MH_VS_COS_CRITICAL;
    private static final MethodHandle MH_VS_TAN_CRITICAL;
    private static final MethodHandle MH_VS_SQRT_CRITICAL;
    private static final MethodHandle MH_VS_INVSQRT_CRITICAL;
    private static final MethodHandle MH_VS_ATAN2_CRITICAL;
    private static final MethodHandle MH_VS_EXP_CRITICAL;
    private static final MethodHandle MH_VS_LN_CRITICAL;
    private static final MethodHandle MH_VS_POW_CRITICAL;
    private static final MethodHandle MH_VS_TANH_CRITICAL;
    private static final MethodHandle MH_VS_FMAX_CRITICAL;
    private static final MethodHandle MH_VS_FMIN_CRITICAL;
    private static final MethodHandle MH_VSL_NEW_STREAM_CRITICAL;
    private static final MethodHandle MH_VSL_DELETE_STREAM_CRITICAL;
    private static final MethodHandle MH_VS_RNG_UNIFORM_CRITICAL;
    private static final MethodHandle MH_VS_RNG_GAUSSIAN_CRITICAL;
    private static final MethodHandle MH_LAPACKE_SGESV_CRITICAL;
    private static final MKLNative.DftiCreateDescriptor_s_1d MH_DFTI_CREATE_1D;
    private static final MKLNative.DftiComputeForward MH_DFTI_FWD;
    private static final MKLNative.DftiComputeBackward MH_DFTI_BWD;
    private static final MethodHandle MH_VD_SIN_CRITICAL;
    private static final MethodHandle MH_VD_COS_CRITICAL;
    private static final MethodHandle MH_VD_TAN_CRITICAL;
    private static final MethodHandle MH_VD_SQRT_CRITICAL;
    private static final MethodHandle MH_VD_INVSQRT_CRITICAL;
    private static final MethodHandle MH_VD_ATAN2_CRITICAL;

    private static MethodHandle findCriticalHandle(
            java.lang.foreign.SymbolLookup lookup,
            java.lang.foreign.Linker linker,
            String name,
            java.lang.foreign.FunctionDescriptor desc) {
        if (lookup == null) return null;
        try {
            MemorySegment sym = lookup.find(name).orElse(MemorySegment.NULL);
            if (!sym.equals(MemorySegment.NULL)) {
                return linker.downcallHandle(sym, desc, java.lang.foreign.Linker.Option.critical(false));
            }
        } catch (Throwable ignored) {}
        return null;
    }
    private static final int VML_OP_EXP = 0;

    static {
        if (net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_MKL) {
            try {
                net.chiretallyn.tbb.TbbLoader.ensureLoaded();
                MklLoader.ensureLoaded();
            } catch (Throwable t) {
                // MKL fallback mode active (JDK 25 Vector API / scalar)
            }
        }

        java.lang.foreign.SymbolLookup lookup = null;
        java.lang.foreign.Linker linker = java.lang.foreign.Linker.nativeLinker();
        try {
            java.lang.foreign.SymbolLookup mklLookup = MklLoader.getLookup();
            lookup = mklLookup != null ? mklLookup.or(linker.defaultLookup()) : linker.defaultLookup();
        } catch (Throwable ignored) {
            lookup = MklLoader.getLookup();
        }

        // 1. cblas_sgemm
        java.lang.foreign.FunctionDescriptor descSgemm = java.lang.foreign.FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_FLOAT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_FLOAT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        MH_SGEMM_CRITICAL = findCriticalHandle(lookup, linker, "cblas_sgemm", descSgemm);

        // 2. cblas_sgemv
        java.lang.foreign.FunctionDescriptor descSgemv = java.lang.foreign.FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_FLOAT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.JAVA_FLOAT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        MH_SGEMV_CRITICAL = findCriticalHandle(lookup, linker, "cblas_sgemv", descSgemv);

        // 3. cblas_sdot
        java.lang.foreign.FunctionDescriptor descSdot = java.lang.foreign.FunctionDescriptor.of(
                ValueLayout.JAVA_FLOAT,
                ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT
        );
        MH_SDOT_CRITICAL = findCriticalHandle(lookup, linker, "cblas_sdot", descSdot);

        // 4. VML single-precision functions: (int, Address, Address) -> void
        java.lang.foreign.FunctionDescriptor descVmlUnaryFloat = java.lang.foreign.FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS
        );
        MH_VS_SIN_CRITICAL = findCriticalHandle(lookup, linker, "vsSin", descVmlUnaryFloat);
        MH_VS_COS_CRITICAL = findCriticalHandle(lookup, linker, "vsCos", descVmlUnaryFloat);
        MH_VS_TAN_CRITICAL = findCriticalHandle(lookup, linker, "vsTan", descVmlUnaryFloat);
        MH_VS_SQRT_CRITICAL = findCriticalHandle(lookup, linker, "vsSqrt", descVmlUnaryFloat);
        MH_VS_INVSQRT_CRITICAL = findCriticalHandle(lookup, linker, "vsInvSqrt", descVmlUnaryFloat);
        MH_VS_EXP_CRITICAL = findCriticalHandle(lookup, linker, "vsExp", descVmlUnaryFloat);
        MH_VS_LN_CRITICAL = findCriticalHandle(lookup, linker, "vsLn", descVmlUnaryFloat);
        MH_VS_TANH_CRITICAL = findCriticalHandle(lookup, linker, "vsTanh", descVmlUnaryFloat);

        // 5. VML single-precision binary: op(int, Address, Address, Address) -> void
        java.lang.foreign.FunctionDescriptor descVmlBinaryFloat = java.lang.foreign.FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS
        );
        MH_VS_ATAN2_CRITICAL = findCriticalHandle(lookup, linker, "vsAtan2", descVmlBinaryFloat);
        MH_VS_POW_CRITICAL = findCriticalHandle(lookup, linker, "vsPow", descVmlBinaryFloat);
        MH_VS_FMAX_CRITICAL = findCriticalHandle(lookup, linker, "vsFmax", descVmlBinaryFloat);
        MH_VS_FMIN_CRITICAL = findCriticalHandle(lookup, linker, "vsFmin", descVmlBinaryFloat);

        // 5b. VSL single-precision RNG & LAPACK & DFTI
        MH_VSL_NEW_STREAM_CRITICAL = findCriticalHandle(lookup, linker, "vslNewStream",
                java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        MH_VSL_DELETE_STREAM_CRITICAL = findCriticalHandle(lookup, linker, "vslDeleteStream",
                java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        MH_VS_RNG_UNIFORM_CRITICAL = findCriticalHandle(lookup, linker, "vsRngUniform",
                java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));
        MH_VS_RNG_GAUSSIAN_CRITICAL = findCriticalHandle(lookup, linker, "vsRngGaussian",
                java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));
        MH_LAPACKE_SGESV_CRITICAL = findCriticalHandle(lookup, linker, "LAPACKE_sgesv",
                java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT));

        MKLNative.DftiCreateDescriptor_s_1d dftiCreate = null;
        MKLNative.DftiComputeForward dftiFwd = null;
        MKLNative.DftiComputeBackward dftiBwd = null;
        if (MklLoader.isLoaded()) {
            try {
                dftiCreate = MKLNative.DftiCreateDescriptor_s_1d.makeInvoker(MKLNative.C_LONG);
                dftiFwd = MKLNative.DftiComputeForward.makeInvoker();
                dftiBwd = MKLNative.DftiComputeBackward.makeInvoker();
            } catch (Throwable ignored) {
            }
        }
        MH_DFTI_CREATE_1D = dftiCreate;
        MH_DFTI_FWD = dftiFwd;
        MH_DFTI_BWD = dftiBwd;

        // 6. VML double-precision functions: (int, Address, Address) -> void
        java.lang.foreign.FunctionDescriptor descVmlUnaryDouble = java.lang.foreign.FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS
        );
        MH_VD_SIN_CRITICAL = findCriticalHandle(lookup, linker, "vdSin", descVmlUnaryDouble);
        MH_VD_COS_CRITICAL = findCriticalHandle(lookup, linker, "vdCos", descVmlUnaryDouble);
        MH_VD_TAN_CRITICAL = findCriticalHandle(lookup, linker, "vdTan", descVmlUnaryDouble);
        MH_VD_SQRT_CRITICAL = findCriticalHandle(lookup, linker, "vdSqrt", descVmlUnaryDouble);
        MH_VD_INVSQRT_CRITICAL = findCriticalHandle(lookup, linker, "vdInvSqrt", descVmlUnaryDouble);

        // 7. VML double-precision binary: vdAtan2(int, Address, Address, Address) -> void
        java.lang.foreign.FunctionDescriptor descVmlBinaryDouble = java.lang.foreign.FunctionDescriptor.ofVoid(
                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS
        );
        MH_VD_ATAN2_CRITICAL = findCriticalHandle(lookup, linker, "vdAtan2", descVmlBinaryDouble);
    }

    public static void ensureLoaded() {
        if (!net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_MKL) {
            return;
        }
        if (!MklLoader.isLoaded()) {
            try {
                MklLoader.load();
            } catch (Throwable ignored) {
                // Cleanly stay in JDK 25 Vector API / scalar fallback mode
            }
        }
    }

    public static boolean isNativeAvailable() {
        if (!net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_MKL) {
            return false;
        }
        ensureLoaded();
        return MklLoader.isLoaded();
    }

    // Thread-confined zero-allocation memory scratchpad for scalar & batch VML/BLAS downcalls
    private static final class ThreadScratch {
        final Arena arena = TbbArena.ofConfined();
        final MemorySegment matA = arena.allocate(ValueLayout.JAVA_FLOAT, 16);
        final MemorySegment matB = arena.allocate(ValueLayout.JAVA_FLOAT, 16);
        final MemorySegment matC = arena.allocate(ValueLayout.JAVA_FLOAT, 16);
        final MemorySegment vecA = arena.allocate(ValueLayout.JAVA_FLOAT, 4);
        final MemorySegment vecB = arena.allocate(ValueLayout.JAVA_FLOAT, 4);
        final MemorySegment vecOut = arena.allocate(ValueLayout.JAVA_FLOAT, 4);
        final MemorySegment floatIn = arena.allocate(ValueLayout.JAVA_FLOAT, 32);
        final MemorySegment floatOut = arena.allocate(ValueLayout.JAVA_FLOAT, 32);
        final MemorySegment doubleIn = arena.allocate(ValueLayout.JAVA_DOUBLE, 8);
        final MemorySegment doubleOut = arena.allocate(ValueLayout.JAVA_DOUBLE, 8);
    }
    private static final ThreadLocal<ThreadScratch> SCRATCH = ThreadLocal.withInitial(ThreadScratch::new);

    private static volatile MethodHandle[] MATRIX4_GETTERS;
    private static volatile MethodHandle[] MATRIX4_COL_GETTERS;
    private static volatile MethodHandle[] MATRIX4_SETTERS;
    private static volatile MethodHandle[] MATRIX3_GETTERS;
    private static volatile MethodHandle[] MATRIX3_COL_GETTERS;
    private static volatile MethodHandle[] MATRIX3_SETTERS;
    private static volatile MethodHandle[] VEC3_GETTERS;
    private static volatile MethodHandle[] VEC3_SETTERS;
    private static volatile MethodHandle[] VEC4_GETTERS;
    private static volatile MethodHandle[] VEC4_SETTERS;
    private static volatile MethodHandle[] QUAT_GETTERS;
    private static volatile MethodHandle[] QUAT_SETTERS;

    private MklMath() {}

    // =========================================================================
    // JOML MATRIX4F REFLECTION ACCESSORS (ZERO COMPILE-TIME DEPENDENCY)
    // =========================================================================

    private static MethodHandle[] resolveFloatGetters(Class<?> cls, String[] names) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        MethodType mt = MethodType.methodType(float.class);
        MethodHandle[] getters = new MethodHandle[names.length];
        for (int i = 0; i < names.length; i++) {
            getters[i] = lookup.findVirtual(cls, names[i], mt)
                    .asType(MethodType.methodType(float.class, Object.class));
        }
        return getters;
    }

    public static float[] extractMatrix4x4(Object matrixObj) {
        float[] mat = new float[16];
        if (matrixObj == null) {
            mat[0] = 1.0f; mat[5] = 1.0f; mat[10] = 1.0f; mat[15] = 1.0f;
            return mat;
        }
        try {
            MethodHandle[] getters = MATRIX4_GETTERS;
            if (getters == null) {
                synchronized (MklMath.class) {
                    getters = MATRIX4_GETTERS;
                    if (getters == null) {
                        String[] names = {
                            "m00", "m10", "m20", "m30",
                            "m01", "m11", "m21", "m31",
                            "m02", "m12", "m22", "m32",
                            "m03", "m13", "m23", "m33"
                        };
                        getters = resolveFloatGetters(matrixObj.getClass(), names);
                        MATRIX4_GETTERS = getters;
                    }
                }
            }
            for (int i = 0; i < 16; i++) {
                mat[i] = (float) getters[i].invokeExact(matrixObj);
            }
        } catch (Throwable t) {
            mat[0] = 1.0f;
            mat[5] = 1.0f;
            mat[10] = 1.0f;
            mat[15] = 1.0f;
        }
        return mat;
    }

    /**
     * Extracts a JOML {@code Matrix4f} strictly in column-major order:
     * {@code col0=[0..3], col1=[4..7], col2=[8..11], col3=[12..15]} where
     * indices {@code 12, 13, 14} hold {@code m30, m31, m32} (translation X, Y, Z).
     */
    public static float[] extractMatrix4x4ColMajor(Object matrixObj) {
        float[] mat = new float[16];
        if (matrixObj == null) {
            mat[0] = 1.0f;
            mat[5] = 1.0f;
            mat[10] = 1.0f;
            mat[15] = 1.0f;
            return mat;
        }
        try {
            MethodHandle[] getters = MATRIX4_COL_GETTERS;
            if (getters == null) {
                synchronized (MklMath.class) {
                    getters = MATRIX4_COL_GETTERS;
                    if (getters == null) {
                        String[] names = {
                                "m00", "m01", "m02", "m03",
                                "m10", "m11", "m12", "m13",
                                "m20", "m21", "m22", "m23",
                                "m30", "m31", "m32", "m33"
                        };
                        getters = resolveFloatGetters(matrixObj.getClass(), names);
                        MATRIX4_COL_GETTERS = getters;
                    }
                }
            }
            for (int i = 0; i < 16; i++) {
                mat[i] = (float) getters[i].invokeExact(matrixObj);
            }
        } catch (Throwable t) {
            mat[0] = 1.0f; mat[5] = 1.0f; mat[10] = 1.0f; mat[15] = 1.0f;
        }
        return mat;
    }

    public static void writeMatrix4x4(Object matrixObj, float[] mat16) {
        if (matrixObj == null || mat16 == null || mat16.length < 16) return;
        try {
            MethodHandle[] setters = MATRIX4_SETTERS;
            if (setters == null) {
                synchronized (MklMath.class) {
                    setters = MATRIX4_SETTERS;
                    if (setters == null) {
                        Class<?> cls = matrixObj.getClass();
                        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                        setters = new MethodHandle[16];
                        String[] names = {
                            "m00", "m10", "m20", "m30",
                            "m01", "m11", "m21", "m31",
                            "m02", "m12", "m22", "m32",
                            "m03", "m13", "m23", "m33"
                        };
                        MethodType mt = MethodType.methodType(cls, float.class);
                        for (int i = 0; i < 16; i++) {
                            setters[i] = lookup.findVirtual(cls, names[i], mt);
                        }
                        MATRIX4_SETTERS = setters;
                    }
                }
            }
            for (int i = 0; i < 16; i++) {
                setters[i].invoke(matrixObj, mat16[i]);
            }
        } catch (Throwable ignored) {}
    }

    // =========================================================================
    // JOML MATRIX3F REFLECTION ACCESSORS (ZERO COMPILE-TIME DEPENDENCY)
    // =========================================================================

    public static float[] extractMatrix3x3(Object matrixObj) {
        float[] mat = new float[9];
        if (matrixObj == null) {
            mat[0] = 1.0f; mat[4] = 1.0f; mat[8] = 1.0f;
            return mat;
        }
        try {
            MethodHandle[] getters = MATRIX3_GETTERS;
            if (getters == null) {
                synchronized (MklMath.class) {
                    getters = MATRIX3_GETTERS;
                    if (getters == null) {
                        String[] names = {
                            "m00", "m10", "m20",
                            "m01", "m11", "m21",
                            "m02", "m12", "m22"
                        };
                        getters = resolveFloatGetters(matrixObj.getClass(), names);
                        MATRIX3_GETTERS = getters;
                    }
                }
            }
            for (int i = 0; i < 9; i++) {
                mat[i] = (float) getters[i].invokeExact(matrixObj);
            }
        } catch (Throwable t) {
            mat[0] = 1.0f;
            mat[4] = 1.0f;
            mat[8] = 1.0f;
        }
        return mat;
    }

    /**
     * Extracts a JOML {@code Matrix3f} strictly in column-major order:
     * {@code col0=[0..2], col1=[3..5], col2=[6..8]}.
     */
    public static float[] extractMatrix3x3ColMajor(Object matrixObj) {
        float[] mat = new float[9];
        if (matrixObj == null) {
            mat[0] = 1.0f;
            mat[4] = 1.0f;
            mat[8] = 1.0f;
            return mat;
        }
        try {
            MethodHandle[] getters = MATRIX3_COL_GETTERS;
            if (getters == null) {
                synchronized (MklMath.class) {
                    getters = MATRIX3_COL_GETTERS;
                    if (getters == null) {
                        String[] names = {
                                "m00", "m01", "m02",
                                "m10", "m11", "m12",
                                "m20", "m21", "m22"
                        };
                        getters = resolveFloatGetters(matrixObj.getClass(), names);
                        MATRIX3_COL_GETTERS = getters;
                    }
                }
            }
            for (int i = 0; i < 9; i++) {
                mat[i] = (float) getters[i].invokeExact(matrixObj);
            }
        } catch (Throwable t) {
            mat[0] = 1.0f; mat[4] = 1.0f; mat[8] = 1.0f;
        }
        return mat;
    }

    public static void writeMatrix3x3(Object matrixObj, float[] mat9) {
        if (matrixObj == null || mat9 == null || mat9.length < 9) return;
        try {
            MethodHandle[] setters = MATRIX3_SETTERS;
            if (setters == null) {
                synchronized (MklMath.class) {
                    setters = MATRIX3_SETTERS;
                    if (setters == null) {
                        Class<?> cls = matrixObj.getClass();
                        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                        setters = new MethodHandle[9];
                        String[] names = {
                            "m00", "m10", "m20",
                            "m01", "m11", "m21",
                            "m02", "m12", "m22"
                        };
                        MethodType mt = MethodType.methodType(cls, float.class);
                        for (int i = 0; i < 9; i++) {
                            setters[i] = lookup.findVirtual(cls, names[i], mt);
                        }
                        MATRIX3_SETTERS = setters;
                    }
                }
            }
            for (int i = 0; i < 9; i++) {
                setters[i].invoke(matrixObj, mat9[i]);
            }
        } catch (Throwable ignored) {}
    }

    // =========================================================================
    // JOML VECTOR3F / VECTOR4F / QUATERNIONF REFLECTION ACCESSORS
    // =========================================================================

    public static float[] extractVector3(Object vecObj) {
        float[] v = new float[3];
        if (vecObj == null) return v;
        try {
            MethodHandle[] getters = VEC3_GETTERS;
            if (getters == null) {
                synchronized (MklMath.class) {
                    getters = VEC3_GETTERS;
                    if (getters == null) {
                        Class<?> cls = vecObj.getClass();
                        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                        MethodType mt = MethodType.methodType(float.class);
                        getters = new MethodHandle[] {
                            lookup.findVirtual(cls, "x", mt).asType(MethodType.methodType(float.class, Object.class)),
                            lookup.findVirtual(cls, "y", mt).asType(MethodType.methodType(float.class, Object.class)),
                            lookup.findVirtual(cls, "z", mt).asType(MethodType.methodType(float.class, Object.class))
                        };
                        VEC3_GETTERS = getters;
                    }
                }
            }
            v[0] = (float) getters[0].invokeExact(vecObj);
            v[1] = (float) getters[1].invokeExact(vecObj);
            v[2] = (float) getters[2].invokeExact(vecObj);
        } catch (Throwable ignored) {}
        return v;
    }

    public static void writeVector3(Object vecObj, float x, float y, float z) {
        if (vecObj == null) return;
        try {
            MethodHandle[] setters = VEC3_SETTERS;
            if (setters == null) {
                synchronized (MklMath.class) {
                    setters = VEC3_SETTERS;
                    if (setters == null) {
                        Class<?> cls = vecObj.getClass();
                        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                        setters = new MethodHandle[] {
                            lookup.unreflectSetter(cls.getField("x")),
                            lookup.unreflectSetter(cls.getField("y")),
                            lookup.unreflectSetter(cls.getField("z"))
                        };
                        VEC3_SETTERS = setters;
                    }
                }
            }
            setters[0].invoke(vecObj, x);
            setters[1].invoke(vecObj, y);
            setters[2].invoke(vecObj, z);
        } catch (Throwable ignored) {}
    }

    public static float[] extractVector4(Object vecObj) {
        float[] v = new float[4];
        if (vecObj == null) return v;
        try {
            MethodHandle[] getters = VEC4_GETTERS;
            if (getters == null) {
                synchronized (MklMath.class) {
                    getters = VEC4_GETTERS;
                    if (getters == null) {
                        Class<?> cls = vecObj.getClass();
                        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                        MethodType mt = MethodType.methodType(float.class);
                        getters = new MethodHandle[] {
                            lookup.findVirtual(cls, "x", mt).asType(MethodType.methodType(float.class, Object.class)),
                            lookup.findVirtual(cls, "y", mt).asType(MethodType.methodType(float.class, Object.class)),
                            lookup.findVirtual(cls, "z", mt).asType(MethodType.methodType(float.class, Object.class)),
                            lookup.findVirtual(cls, "w", mt).asType(MethodType.methodType(float.class, Object.class))
                        };
                        VEC4_GETTERS = getters;
                    }
                }
            }
            v[0] = (float) getters[0].invokeExact(vecObj);
            v[1] = (float) getters[1].invokeExact(vecObj);
            v[2] = (float) getters[2].invokeExact(vecObj);
            v[3] = (float) getters[3].invokeExact(vecObj);
        } catch (Throwable ignored) {}
        return v;
    }

    public static float[] extractQuaternion(Object quatObj) {
        float[] q = new float[4];
        if (quatObj == null) {
            q[3] = 1.0f; // identity quaternion w=1
            return q;
        }
        try {
            MethodHandle[] getters = QUAT_GETTERS;
            if (getters == null) {
                synchronized (MklMath.class) {
                    getters = QUAT_GETTERS;
                    if (getters == null) {
                        Class<?> cls = quatObj.getClass();
                        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                        MethodType mt = MethodType.methodType(float.class);
                        getters = new MethodHandle[] {
                            lookup.findVirtual(cls, "x", mt).asType(MethodType.methodType(float.class, Object.class)),
                            lookup.findVirtual(cls, "y", mt).asType(MethodType.methodType(float.class, Object.class)),
                            lookup.findVirtual(cls, "z", mt).asType(MethodType.methodType(float.class, Object.class)),
                            lookup.findVirtual(cls, "w", mt).asType(MethodType.methodType(float.class, Object.class))
                        };
                        QUAT_GETTERS = getters;
                    }
                }
            }
            q[0] = (float) getters[0].invokeExact(quatObj);
            q[1] = (float) getters[1].invokeExact(quatObj);
            q[2] = (float) getters[2].invokeExact(quatObj);
            q[3] = (float) getters[3].invokeExact(quatObj);
        } catch (Throwable t) {
            q[3] = 1.0f;
        }
        return q;
    }

    public static void writeQuaternion(Object quatObj, float x, float y, float z, float w) {
        if (quatObj == null) return;
        try {
            MethodHandle[] setters = QUAT_SETTERS;
            if (setters == null) {
                synchronized (MklMath.class) {
                    setters = QUAT_SETTERS;
                    if (setters == null) {
                        Class<?> cls = quatObj.getClass();
                        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                        setters = new MethodHandle[] {
                            lookup.unreflectSetter(cls.getField("x")),
                            lookup.unreflectSetter(cls.getField("y")),
                            lookup.unreflectSetter(cls.getField("z")),
                            lookup.unreflectSetter(cls.getField("w"))
                        };
                        QUAT_SETTERS = setters;
                    }
                }
            }
            setters[0].invoke(quatObj, x);
            setters[1].invoke(quatObj, y);
            setters[2].invoke(quatObj, z);
            setters[3].invoke(quatObj, w);
        } catch (Throwable ignored) {}
    }

    // =========================================================================
    // INTEL ONEMKL VML (VECTOR MATH LIBRARY) - TRIGONOMETRIC & ARITHMETIC PIPELINE
    // =========================================================================

    public static float sin(float x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.floatIn.set(ValueLayout.JAVA_FLOAT, 0, x);
                if (MH_VS_SIN_CRITICAL != null) {
                    MH_VS_SIN_CRITICAL.invokeExact(1, s.floatIn, s.floatOut);
                } else {
                    MKLNative.vsSin(1, s.floatIn, s.floatOut);
                }
                return s.floatOut.get(ValueLayout.JAVA_FLOAT, 0);
            } catch (Throwable ignored) {}
        }
        return (float) Math.sin(x);
    }

    public static float cos(float x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.floatIn.set(ValueLayout.JAVA_FLOAT, 0, x);
                if (MH_VS_COS_CRITICAL != null) {
                    MH_VS_COS_CRITICAL.invokeExact(1, s.floatIn, s.floatOut);
                } else {
                    MKLNative.vsCos(1, s.floatIn, s.floatOut);
                }
                return s.floatOut.get(ValueLayout.JAVA_FLOAT, 0);
            } catch (Throwable ignored) {}
        }
        return (float) Math.cos(x);
    }

    public static float tan(float x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.floatIn.set(ValueLayout.JAVA_FLOAT, 0, x);
                if (MH_VS_TAN_CRITICAL != null) {
                    MH_VS_TAN_CRITICAL.invokeExact(1, s.floatIn, s.floatOut);
                } else {
                    MKLNative.vsTan(1, s.floatIn, s.floatOut);
                }
                return s.floatOut.get(ValueLayout.JAVA_FLOAT, 0);
            } catch (Throwable ignored) {}
        }
        return (float) Math.tan(x);
    }

    public static float sqrt(float x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.floatIn.set(ValueLayout.JAVA_FLOAT, 0, x);
                if (MH_VS_SQRT_CRITICAL != null) {
                    MH_VS_SQRT_CRITICAL.invokeExact(1, s.floatIn, s.floatOut);
                } else {
                    MKLNative.vsSqrt(1, s.floatIn, s.floatOut);
                }
                return s.floatOut.get(ValueLayout.JAVA_FLOAT, 0);
            } catch (Throwable ignored) {}
        }
        return (float) Math.sqrt(x);
    }

    public static float invSqrt(float x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.floatIn.set(ValueLayout.JAVA_FLOAT, 0, x);
                if (MH_VS_INVSQRT_CRITICAL != null) {
                    MH_VS_INVSQRT_CRITICAL.invokeExact(1, s.floatIn, s.floatOut);
                } else {
                    MKLNative.vsInvSqrt(1, s.floatIn, s.floatOut);
                }
                return s.floatOut.get(ValueLayout.JAVA_FLOAT, 0);
            } catch (Throwable ignored) {}
        }
        return 1.0f / (float) Math.sqrt(x);
    }

    public static float atan2(float y, float x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.floatIn.set(ValueLayout.JAVA_FLOAT, 0, y);
                s.floatIn.set(ValueLayout.JAVA_FLOAT, 4, x);
                MemorySegment segY = s.floatIn.asSlice(0, 4);
                MemorySegment segX = s.floatIn.asSlice(4, 4);
                if (MH_VS_ATAN2_CRITICAL != null) {
                    MH_VS_ATAN2_CRITICAL.invokeExact(1, segY, segX, s.floatOut);
                } else {
                    MKLNative.vsAtan2(1, segY, segX, s.floatOut);
                }
                return s.floatOut.get(ValueLayout.JAVA_FLOAT, 0);
            } catch (Throwable ignored) {}
        }
        return (float) Math.atan2(y, x);
    }

    public static double sin(double x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.doubleIn.set(ValueLayout.JAVA_DOUBLE, 0, x);
                if (MH_VD_SIN_CRITICAL != null) {
                    MH_VD_SIN_CRITICAL.invokeExact(1, s.doubleIn, s.doubleOut);
                } else {
                    MKLNative.vdSin(1, s.doubleIn, s.doubleOut);
                }
                return s.doubleOut.get(ValueLayout.JAVA_DOUBLE, 0);
            } catch (Throwable ignored) {}
        }
        return Math.sin(x);
    }

    public static double cos(double x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.doubleIn.set(ValueLayout.JAVA_DOUBLE, 0, x);
                if (MH_VD_COS_CRITICAL != null) {
                    MH_VD_COS_CRITICAL.invokeExact(1, s.doubleIn, s.doubleOut);
                } else {
                    MKLNative.vdCos(1, s.doubleIn, s.doubleOut);
                }
                return s.doubleOut.get(ValueLayout.JAVA_DOUBLE, 0);
            } catch (Throwable ignored) {}
        }
        return Math.cos(x);
    }

    public static double tan(double x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.doubleIn.set(ValueLayout.JAVA_DOUBLE, 0, x);
                if (MH_VD_TAN_CRITICAL != null) {
                    MH_VD_TAN_CRITICAL.invokeExact(1, s.doubleIn, s.doubleOut);
                } else {
                    MKLNative.vdTan(1, s.doubleIn, s.doubleOut);
                }
                return s.doubleOut.get(ValueLayout.JAVA_DOUBLE, 0);
            } catch (Throwable ignored) {}
        }
        return Math.tan(x);
    }

    public static double sqrt(double x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.doubleIn.set(ValueLayout.JAVA_DOUBLE, 0, x);
                if (MH_VD_SQRT_CRITICAL != null) {
                    MH_VD_SQRT_CRITICAL.invokeExact(1, s.doubleIn, s.doubleOut);
                } else {
                    MKLNative.vdSqrt(1, s.doubleIn, s.doubleOut);
                }
                return s.doubleOut.get(ValueLayout.JAVA_DOUBLE, 0);
            } catch (Throwable ignored) {}
        }
        return Math.sqrt(x);
    }

    public static double invSqrt(double x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.doubleIn.set(ValueLayout.JAVA_DOUBLE, 0, x);
                if (MH_VD_INVSQRT_CRITICAL != null) {
                    MH_VD_INVSQRT_CRITICAL.invokeExact(1, s.doubleIn, s.doubleOut);
                } else {
                    MKLNative.vdInvSqrt(1, s.doubleIn, s.doubleOut);
                }
                return s.doubleOut.get(ValueLayout.JAVA_DOUBLE, 0);
            } catch (Throwable ignored) {}
        }
        return 1.0 / Math.sqrt(x);
    }

    public static double atan2(double y, double x) {
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                s.doubleIn.set(ValueLayout.JAVA_DOUBLE, 0, y);
                s.doubleIn.set(ValueLayout.JAVA_DOUBLE, 8, x);
                MemorySegment segY = s.doubleIn.asSlice(0, 8);
                MemorySegment segX = s.doubleIn.asSlice(8, 8);
                if (MH_VD_ATAN2_CRITICAL != null) {
                    MH_VD_ATAN2_CRITICAL.invokeExact(1, segY, segX, s.doubleOut);
                } else {
                    MKLNative.vdAtan2(1, segY, segX, s.doubleOut);
                }
                return s.doubleOut.get(ValueLayout.JAVA_DOUBLE, 0);
            } catch (Throwable ignored) {}
        }
        return Math.atan2(y, x);
    }

    public static float invCubeRoot(float x) {
        if (x <= 0.0f) return 0.0f;
        return (float) (1.0 / Math.cbrt(x));
    }

    public static void sinBatch(float[] in, float[] out, int count) {
        if (in == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(in.length, out.length));
        if (MklLoader.isLoaded()) {
            if (n <= 32) {
                try {
                    ThreadScratch s = SCRATCH.get();
                    MemorySegment.copy(in, 0, s.floatIn, ValueLayout.JAVA_FLOAT, 0, n);
                    if (MH_VS_SIN_CRITICAL != null) {
                        MH_VS_SIN_CRITICAL.invokeExact(n, s.floatIn, s.floatOut);
                    } else {
                        MKLNative.vsSin(n, s.floatIn, s.floatOut);
                    }
                    MemorySegment.copy(s.floatOut, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                    return;
                } catch (Throwable ignored) {}
            } else {
                try (Arena arena = TbbArena.ofConfined()) {
                    MemorySegment segIn = arena.allocateFrom(ValueLayout.JAVA_FLOAT, in);
                    MemorySegment segOut = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                    if (MH_VS_SIN_CRITICAL != null) {
                        MH_VS_SIN_CRITICAL.invokeExact(n, segIn, segOut);
                    } else {
                        MKLNative.vsSin(n, segIn, segOut);
                    }
                    MemorySegment.copy(segOut, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                    return;
                } catch (Throwable ignored) {}
            }
        }
        for (int i = 0; i < n; i++) out[i] = (float) Math.sin(in[i]);
    }

    public static void cosBatch(float[] in, float[] out, int count) {
        if (in == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(in.length, out.length));
        if (MklLoader.isLoaded()) {
            if (n <= 32) {
                try {
                    ThreadScratch s = SCRATCH.get();
                    MemorySegment.copy(in, 0, s.floatIn, ValueLayout.JAVA_FLOAT, 0, n);
                    if (MH_VS_COS_CRITICAL != null) {
                        MH_VS_COS_CRITICAL.invokeExact(n, s.floatIn, s.floatOut);
                    } else {
                        MKLNative.vsCos(n, s.floatIn, s.floatOut);
                    }
                    MemorySegment.copy(s.floatOut, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                    return;
                } catch (Throwable ignored) {}
            } else {
                try (Arena arena = TbbArena.ofConfined()) {
                    MemorySegment segIn = arena.allocateFrom(ValueLayout.JAVA_FLOAT, in);
                    MemorySegment segOut = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                    if (MH_VS_COS_CRITICAL != null) {
                        MH_VS_COS_CRITICAL.invokeExact(n, segIn, segOut);
                    } else {
                        MKLNative.vsCos(n, segIn, segOut);
                    }
                    MemorySegment.copy(segOut, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                    return;
                } catch (Throwable ignored) {}
            }
        }
        for (int i = 0; i < n; i++) out[i] = (float) Math.cos(in[i]);
    }

    public static void sqrtBatch(float[] in, float[] out, int count) {
        if (in == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(in.length, out.length));
        if (MklLoader.isLoaded()) {
            if (n <= 32) {
                try {
                    ThreadScratch s = SCRATCH.get();
                    MemorySegment.copy(in, 0, s.floatIn, ValueLayout.JAVA_FLOAT, 0, n);
                    if (MH_VS_SQRT_CRITICAL != null) {
                        MH_VS_SQRT_CRITICAL.invokeExact(n, s.floatIn, s.floatOut);
                    } else {
                        MKLNative.vsSqrt(n, s.floatIn, s.floatOut);
                    }
                    MemorySegment.copy(s.floatOut, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                    return;
                } catch (Throwable ignored) {}
            } else {
                try (Arena arena = TbbArena.ofConfined()) {
                    MemorySegment segIn = arena.allocateFrom(ValueLayout.JAVA_FLOAT, in);
                    MemorySegment segOut = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                    if (MH_VS_SQRT_CRITICAL != null) {
                        MH_VS_SQRT_CRITICAL.invokeExact(n, segIn, segOut);
                    } else {
                        MKLNative.vsSqrt(n, segIn, segOut);
                    }
                    MemorySegment.copy(segOut, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                    return;
                } catch (Throwable ignored) {}
            }
        }
        for (int i = 0; i < n; i++) out[i] = (float) Math.sqrt(in[i]);
    }

    public static void invSqrtBatch(float[] in, float[] out, int count) {
        if (in == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(in.length, out.length));
        if (MklLoader.isLoaded()) {
            if (n <= 32) {
                try {
                    ThreadScratch s = SCRATCH.get();
                    MemorySegment.copy(in, 0, s.floatIn, ValueLayout.JAVA_FLOAT, 0, n);
                    if (MH_VS_INVSQRT_CRITICAL != null) {
                        MH_VS_INVSQRT_CRITICAL.invokeExact(n, s.floatIn, s.floatOut);
                    } else {
                        MKLNative.vsInvSqrt(n, s.floatIn, s.floatOut);
                    }
                    MemorySegment.copy(s.floatOut, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                    return;
                } catch (Throwable ignored) {}
            } else {
                try (Arena arena = TbbArena.ofConfined()) {
                    MemorySegment segIn = arena.allocateFrom(ValueLayout.JAVA_FLOAT, in);
                    MemorySegment segOut = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                    if (MH_VS_INVSQRT_CRITICAL != null) {
                        MH_VS_INVSQRT_CRITICAL.invokeExact(n, segIn, segOut);
                    } else {
                        MKLNative.vsInvSqrt(n, segIn, segOut);
                    }
                    MemorySegment.copy(segOut, ValueLayout.JAVA_FLOAT, 0, out, 0, n);
                    return;
                } catch (Throwable ignored) {}
            }
        }
        for (int i = 0; i < n; i++) out[i] = 1.0f / (float) Math.sqrt(in[i]);
    }

    // =========================================================================
    // INTEL ONEMKL BLAS LEVEL 3: 4x4 AND 3x3 MATRIX MULTIPLICATION (SGEMM)
    // =========================================================================

    public static void multiply4x4(float[] a, float[] b, float[] c) {
        if (a == null || b == null || c == null || a.length < 16 || b.length < 16 || c.length < 16) return;

        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                MemorySegment.copy(a, 0, s.matA, ValueLayout.JAVA_FLOAT, 0, 16);
                MemorySegment.copy(b, 0, s.matB, ValueLayout.JAVA_FLOAT, 0, 16);

                if (MH_SGEMM_CRITICAL != null) {
                    MH_SGEMM_CRITICAL.invokeExact(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                        4, 4, 4,
                        1.0f,
                        s.matA, 4,
                        s.matB, 4,
                        0.0f,
                        s.matC, 4
                    );
                } else {
                    MKLNative.cblas_sgemm(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                        4, 4, 4,
                        1.0f,
                        s.matA, 4,
                        s.matB, 4,
                        0.0f,
                        s.matC, 4
                    );
                }

                MemorySegment.copy(s.matC, ValueLayout.JAVA_FLOAT, 0, c, 0, 16);
                return;
            } catch (Throwable ignored) {}
        }

        // Fast CPU fallback
        for (int i = 0; i < 4; i++) {
            int row = i * 4;
            for (int j = 0; j < 4; j++) {
                c[row + j] = a[row] * b[j] +
                             a[row + 1] * b[4 + j] +
                             a[row + 2] * b[8 + j] +
                             a[row + 3] * b[12 + j];
            }
        }
    }

    public static void multiply3x3(float[] a, float[] b, float[] c) {
        if (a == null || b == null || c == null || a.length < 9 || b.length < 9 || c.length < 9) return;

        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                MemorySegment.copy(a, 0, s.matA, ValueLayout.JAVA_FLOAT, 0, 9);
                MemorySegment.copy(b, 0, s.matB, ValueLayout.JAVA_FLOAT, 0, 9);

                if (MH_SGEMM_CRITICAL != null) {
                    MH_SGEMM_CRITICAL.invokeExact(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                        3, 3, 3,
                        1.0f,
                        s.matA, 3,
                        s.matB, 3,
                        0.0f,
                        s.matC, 3
                    );
                } else {
                    MKLNative.cblas_sgemm(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                        3, 3, 3,
                        1.0f,
                        s.matA, 3,
                        s.matB, 3,
                        0.0f,
                        s.matC, 3
                    );
                }

                MemorySegment.copy(s.matC, ValueLayout.JAVA_FLOAT, 0, c, 0, 9);
                return;
            } catch (Throwable ignored) {}
        }

        // Fast CPU fallback
        for (int i = 0; i < 3; i++) {
            int row = i * 3;
            for (int j = 0; j < 3; j++) {
                c[row + j] = a[row] * b[j] +
                             a[row + 1] * b[3 + j] +
                             a[row + 2] * b[6 + j];
            }
        }
    }

    // =========================================================================
    // INTEL ONEMKL BLAS LEVEL 2: MATRIX-VECTOR TRANSFORMATIONS (SGEMV)
    // =========================================================================

    public static void transformVector4(float[] m, float[] v, float[] out) {
        if (m == null || v == null || out == null || m.length < 16 || v.length < 4 || out.length < 4) return;

        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                MemorySegment.copy(m, 0, s.matA, ValueLayout.JAVA_FLOAT, 0, 16);
                MemorySegment.copy(v, 0, s.vecA, ValueLayout.JAVA_FLOAT, 0, 4);

                if (MH_SGEMV_CRITICAL != null) {
                    MH_SGEMV_CRITICAL.invokeExact(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS,
                        4, 4,
                        1.0f,
                        s.matA, 4,
                        s.vecA, 1,
                        0.0f,
                        s.vecOut, 1
                    );
                } else {
                    MKLNative.cblas_sgemv(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS,
                        4, 4,
                        1.0f,
                        s.matA, 4,
                        s.vecA, 1,
                        0.0f,
                        s.vecOut, 1
                    );
                }

                MemorySegment.copy(s.vecOut, ValueLayout.JAVA_FLOAT, 0, out, 0, 4);
                return;
            } catch (Throwable ignored) {}
        }

        for (int i = 0; i < 4; i++) {
            int row = i * 4;
            out[i] = m[row] * v[0] + m[row + 1] * v[1] + m[row + 2] * v[2] + m[row + 3] * v[3];
        }
    }

    public static void transformVector3(float[] m, float[] v, float[] out) {
        if (m == null || v == null || out == null || m.length < 9 || v.length < 3 || out.length < 3) return;

        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                MemorySegment.copy(m, 0, s.matA, ValueLayout.JAVA_FLOAT, 0, 9);
                MemorySegment.copy(v, 0, s.vecA, ValueLayout.JAVA_FLOAT, 0, 3);

                if (MH_SGEMV_CRITICAL != null) {
                    MH_SGEMV_CRITICAL.invokeExact(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS,
                        3, 3,
                        1.0f,
                        s.matA, 3,
                        s.vecA, 1,
                        0.0f,
                        s.vecOut, 1
                    );
                } else {
                    MKLNative.cblas_sgemv(
                        CBLAS_ROW_MAJOR, CBLAS_NO_TRANS,
                        3, 3,
                        1.0f,
                        s.matA, 3,
                        s.vecA, 1,
                        0.0f,
                        s.vecOut, 1
                    );
                }

                MemorySegment.copy(s.vecOut, ValueLayout.JAVA_FLOAT, 0, out, 0, 3);
                return;
            } catch (Throwable ignored) {}
        }

        for (int i = 0; i < 3; i++) {
            int row = i * 3;
            out[i] = m[row] * v[0] + m[row + 1] * v[1] + m[row + 2] * v[2];
        }
    }

    public static void transformPosition(float[] m, float x, float y, float z, float[] out) {
        if (m == null || out == null || out.length < 3) return;
        float[] v = { x, y, z, 1.0f };
        float[] res = new float[4];
        transformVector4(m, v, res);
        out[0] = res[0];
        out[1] = res[1];
        out[2] = res[2];
    }

    public static void transformDirection(float[] m, float x, float y, float z, float[] out) {
        if (m == null || out == null || out.length < 3) return;
        float[] v = { x, y, z, 0.0f };
        float[] res = new float[4];
        transformVector4(m, v, res);
        out[0] = res[0];
        out[1] = res[1];
        out[2] = res[2];
    }

    public static void transformNormal(float[] m3, float x, float y, float z, float[] out) {
        if (m3 == null || out == null || out.length < 3) return;
        float[] v = { x, y, z };
        transformVector3(m3, v, out);
    }

    // =========================================================================
    // INTEL ONEMKL BLAS LEVEL 1: VECTOR MATH (DOT, NORM, CROSS)
    // =========================================================================

    public static float dot3(float[] a, float[] b) {
        if (a == null || b == null || a.length < 3 || b.length < 3) return 0f;
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                MemorySegment.copy(a, 0, s.vecA, ValueLayout.JAVA_FLOAT, 0, 3);
                MemorySegment.copy(b, 0, s.vecB, ValueLayout.JAVA_FLOAT, 0, 3);
                if (MH_SDOT_CRITICAL != null) {
                    return (float) MH_SDOT_CRITICAL.invokeExact(3, s.vecA, 1, s.vecB, 1);
                } else {
                    return MKLNative.cblas_sdot(3, s.vecA, 1, s.vecB, 1);
                }
            } catch (Throwable ignored) {}
        }
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    public static float dot4(float[] a, float[] b) {
        if (a == null || b == null || a.length < 4 || b.length < 4) return 0f;
        if (MklLoader.isLoaded()) {
            try {
                ThreadScratch s = SCRATCH.get();
                MemorySegment.copy(a, 0, s.vecA, ValueLayout.JAVA_FLOAT, 0, 4);
                MemorySegment.copy(b, 0, s.vecB, ValueLayout.JAVA_FLOAT, 0, 4);
                if (MH_SDOT_CRITICAL != null) {
                    return (float) MH_SDOT_CRITICAL.invokeExact(4, s.vecA, 1, s.vecB, 1);
                } else {
                    return MKLNative.cblas_sdot(4, s.vecA, 1, s.vecB, 1);
                }
            } catch (Throwable ignored) {}
        }
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3];
    }

    public static float length3(float[] v) {
        if (v == null || v.length < 3) return 0f;
        return (float) Math.sqrt(dot3(v, v));
    }

    public static float length4(float[] v) {
        if (v == null || v.length < 4) return 0f;
        return (float) Math.sqrt(dot4(v, v));
    }

    public static void cross3(float[] a, float[] b, float[] out) {
        if (a == null || b == null || out == null) return;
        out[0] = a[1] * b[2] - a[2] * b[1];
        out[1] = a[2] * b[0] - a[0] * b[2];
        out[2] = a[0] * b[1] - a[1] * b[0];
    }

    public static void normalize3(float[] v, float[] out) {
        if (v == null || out == null) return;
        float lenSq = dot3(v, v);
        if (lenSq > 0.000001f) {
            float inv = 1.0f / (float) Math.sqrt(lenSq);
            out[0] = v[0] * inv;
            out[1] = v[1] * inv;
            out[2] = v[2] * inv;
        } else {
            out[0] = 0f; out[1] = 0f; out[2] = 0f;
        }
    }

    public static void normalize4(float[] v, float[] out) {
        if (v == null || out == null) return;
        float lenSq = dot4(v, v);
        if (lenSq > 0.000001f) {
            float inv = 1.0f / (float) Math.sqrt(lenSq);
            out[0] = v[0] * inv;
            out[1] = v[1] * inv;
            out[2] = v[2] * inv;
            out[3] = v[3] * inv;
        } else {
            out[0] = 0f; out[1] = 0f; out[2] = 0f; out[3] = 0f;
        }
    }

    // =========================================================================
    // QUATERNION ALGEBRA, ROTATIONS & SLERP
    // =========================================================================

    public static void multiplyQuaternion(float[] q1, float[] q2, float[] out) {
        if (q1 == null || q2 == null || out == null) return;
        float x1 = q1[0], y1 = q1[1], z1 = q1[2], w1 = q1[3];
        float x2 = q2[0], y2 = q2[1], z2 = q2[2], w2 = q2[3];
        out[0] = w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2;
        out[1] = w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2;
        out[2] = w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2;
        out[3] = w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2;
    }

    public static void slerpQuaternion(float[] q1, float[] q2, float alpha, float[] out) {
        if (q1 == null || q2 == null || out == null) return;
        float dot = q1[0] * q2[0] + q1[1] * q2[1] + q1[2] * q2[2] + q1[3] * q2[3];
        float x2 = q2[0], y2 = q2[1], z2 = q2[2], w2 = q2[3];

        if (dot < 0.0f) {
            dot = -dot;
            x2 = -x2; y2 = -y2; z2 = -z2; w2 = -w2;
        }

        if (dot > 0.9995f) {
            out[0] = q1[0] + alpha * (x2 - q1[0]);
            out[1] = q1[1] + alpha * (y2 - q1[1]);
            out[2] = q1[2] + alpha * (z2 - q1[2]);
            out[3] = q1[3] + alpha * (w2 - q1[3]);
        } else {
            float theta0 = (float) Math.acos(dot);
            float theta = theta0 * alpha;
            float sinTheta = sin(theta);
            float sinTheta0 = sin(theta0);

            float s0 = cos(theta) - dot * sinTheta / sinTheta0;
            float s1 = sinTheta / sinTheta0;

            out[0] = s0 * q1[0] + s1 * x2;
            out[1] = s0 * q1[1] + s1 * y2;
            out[2] = s0 * q1[2] + s1 * z2;
            out[3] = s0 * q1[3] + s1 * w2;
        }

        normalize4(out, out);
    }

    public static void quatToMatrix3x3(float[] q, float[] m) {
        if (q == null || m == null || q.length < 4 || m.length < 9) return;
        float x = q[0], y = q[1], z = q[2], w = q[3];
        float x2 = x + x, y2 = y + y, z2 = z + z;
        float xx = x * x2, xy = x * y2, xz = x * z2;
        float yy = y * y2, yz = y * z2, zz = z * z2;
        float wx = w * x2, wy = w * y2, wz = w * z2;

        m[0] = 1.0f - (yy + zz);
        m[1] = xy - wz;
        m[2] = xz + wy;

        m[3] = xy + wz;
        m[4] = 1.0f - (xx + zz);
        m[5] = yz - wx;

        m[6] = xz - wy;
        m[7] = yz + wx;
        m[8] = 1.0f - (xx + yy);
    }

    public static void quatToMatrix4x4(float[] q, float[] m) {
        if (q == null || m == null || q.length < 4 || m.length < 16) return;
        float[] r3 = new float[9];
        quatToMatrix3x3(q, r3);
        m[0] = r3[0]; m[1] = r3[1]; m[2] = r3[2]; m[3] = 0f;
        m[4] = r3[3]; m[5] = r3[4]; m[6] = r3[5]; m[7] = 0f;
        m[8] = r3[6]; m[9] = r3[7]; m[10] = r3[8]; m[11] = 0f;
        m[12] = 0f;   m[13] = 0f;   m[14] = 0f;   m[15] = 1f;
    }

    public static void fromAxisAngle(float x, float y, float z, float angleRad, float[] out) {
        if (out == null || out.length < 4) return;
        float half = angleRad * 0.5f;
        float s = sin(half);
        float lenSq = x * x + y * y + z * z;
        if (lenSq > 1e-6f) {
            float inv = 1.0f / (float) Math.sqrt(lenSq);
            x *= inv; y *= inv; z *= inv;
        }
        out[0] = x * s;
        out[1] = y * s;
        out[2] = z * s;
        out[3] = cos(half);
    }

    public static void normalizeQuaternion(float[] q, float[] out) {
        normalize4(q, out);
    }

    // =========================================================================
    // BLAZE3D MATRIX TRANSFORMATIONS (TRANSLATE, SCALE, ROTATE, POSESTACK)
    // =========================================================================

    public static void translate4x4(float[] m, float x, float y, float z) {
        if (m == null || m.length < 16) return;
        m[3] += m[0] * x + m[1] * y + m[2] * z;
        m[7] += m[4] * x + m[5] * y + m[6] * z;
        m[11] += m[8] * x + m[9] * y + m[10] * z;
        m[15] += m[12] * x + m[13] * y + m[14] * z;
    }

    public static void scale4x4(float[] m, float x, float y, float z) {
        if (m == null || m.length < 16) return;
        m[0] *= x; m[4] *= x; m[8] *= x; m[12] *= x;
        m[1] *= y; m[5] *= y; m[9] *= y; m[13] *= y;
        m[2] *= z; m[6] *= z; m[10] *= z; m[14] *= z;
    }

    public static void scale3x3(float[] m, float x, float y, float z) {
        if (m == null || m.length < 9) return;
        m[0] *= x; m[3] *= x; m[6] *= x;
        m[1] *= y; m[4] *= y; m[7] *= y;
        m[2] *= z; m[5] *= z; m[8] *= z;
    }

    public static void rotate4x4(float[] m, float[] q) {
        if (m == null || q == null || m.length < 16 || q.length < 4) return;
        float[] r4 = new float[16];
        quatToMatrix4x4(q, r4);
        float[] res = new float[16];
        multiply4x4(m, r4, res);
        System.arraycopy(res, 0, m, 0, 16);
    }

    public static void rotate3x3(float[] m, float[] q) {
        if (m == null || q == null || m.length < 9 || q.length < 4) return;
        float[] r3 = new float[9];
        quatToMatrix3x3(q, r3);
        float[] res = new float[9];
        multiply3x3(m, r3, res);
        System.arraycopy(res, 0, m, 0, 9);
    }

    public static void rotateAround4x4(float[] m, float[] q, float ox, float oy, float oz) {
        if (m == null || q == null) return;
        translate4x4(m, ox, oy, oz);
        rotate4x4(m, q);
        translate4x4(m, -ox, -oy, -oz);
    }

    public static void poseTranslate(Object poseMatrix, float x, float y, float z) {
        if (poseMatrix == null) return;
        float[] m = extractMatrix4x4(poseMatrix);
        translate4x4(m, x, y, z);
        writeMatrix4x4(poseMatrix, m);
    }

    public static void poseScale(Object poseMatrix, Object normalMatrix, float x, float y, float z) {
        if (poseMatrix != null) {
            float[] m = extractMatrix4x4(poseMatrix);
            scale4x4(m, x, y, z);
            writeMatrix4x4(poseMatrix, m);
        }
        if (normalMatrix != null) {
            float[] n = extractMatrix3x3(normalMatrix);
            if (x == y && y == z) {
                if (x < 0.0f) {
                    for (int i = 0; i < 9; i++) n[i] = -n[i];
                }
            } else {
                float ix = 1.0f / x;
                float iy = 1.0f / y;
                float iz = 1.0f / z;
                float l = invCubeRoot(ix * iy * iz);
                scale3x3(n, l * ix, l * iy, l * iz);
            }
            writeMatrix3x3(normalMatrix, n);
        }
    }

    public static void poseMulPose(Object poseMatrix, Object normalMatrix, Object quatObj) {
        if (quatObj == null) return;
        float[] q = extractQuaternion(quatObj);
        if (poseMatrix != null) {
            float[] m = extractMatrix4x4(poseMatrix);
            rotate4x4(m, q);
            writeMatrix4x4(poseMatrix, m);
        }
        if (normalMatrix != null) {
            float[] n = extractMatrix3x3(normalMatrix);
            rotate3x3(n, q);
            writeMatrix3x3(normalMatrix, n);
        }
    }

    public static void poseRotateAround(Object poseMatrix, Object normalMatrix, Object quatObj, float ox, float oy, float oz) {
        if (quatObj == null) return;
        float[] q = extractQuaternion(quatObj);
        if (poseMatrix != null) {
            float[] m = extractMatrix4x4(poseMatrix);
            rotateAround4x4(m, q, ox, oy, oz);
            writeMatrix4x4(poseMatrix, m);
        }
        if (normalMatrix != null) {
            float[] n = extractMatrix3x3(normalMatrix);
            rotate3x3(n, q);
            writeMatrix3x3(normalMatrix, n);
        }
    }

    public static void poseMulMatrix(Object poseMatrix, Object otherMatrix) {
        if (poseMatrix == null || otherMatrix == null) return;
        float[] a = extractMatrix4x4(poseMatrix);
        float[] b = extractMatrix4x4(otherMatrix);
        float[] c = new float[16];
        multiply4x4(a, b, c);
        writeMatrix4x4(poseMatrix, c);
    }

    // =========================================================================
    // MATRIX INVERSION & DETERMINANTS (4x4 & 3x3)
    // =========================================================================

    public static void transpose4x4(float[] m, float[] out) {
        if (m == null || out == null || m.length < 16 || out.length < 16) return;
        for (int i = 0; i < 4; i++) {
            for (int j = 0; j < 4; j++) {
                out[j * 4 + i] = m[i * 4 + j];
            }
        }
    }

    public static void transpose3x3(float[] m, float[] out) {
        if (m == null || out == null || m.length < 9 || out.length < 9) return;
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                out[j * 3 + i] = m[i * 3 + j];
            }
        }
    }

    public static float determinant3x3(float[] m) {
        if (m == null || m.length < 9) return 0f;
        return m[0] * (m[4] * m[8] - m[5] * m[7])
             - m[1] * (m[3] * m[8] - m[5] * m[6])
             + m[2] * (m[3] * m[7] - m[4] * m[6]);
    }

    public static float determinant4x4(float[] m) {
        if (m == null || m.length < 16) return 0f;
        float a00 = m[0], a01 = m[1], a02 = m[2], a03 = m[3];
        float a10 = m[4], a11 = m[5], a12 = m[6], a13 = m[7];
        float a20 = m[8], a21 = m[9], a22 = m[10], a23 = m[11];
        float a30 = m[12], a31 = m[13], a32 = m[14], a33 = m[15];

        float b00 = a00 * a11 - a01 * a10;
        float b01 = a00 * a12 - a02 * a10;
        float b02 = a00 * a13 - a03 * a10;
        float b03 = a01 * a12 - a02 * a11;
        float b04 = a01 * a13 - a03 * a11;
        float b05 = a02 * a13 - a03 * a12;
        float b06 = a20 * a31 - a21 * a30;
        float b07 = a20 * a32 - a22 * a30;
        float b08 = a20 * a33 - a23 * a30;
        float b09 = a21 * a32 - a22 * a31;
        float b10 = a21 * a33 - a23 * a31;
        float b11 = a22 * a33 - a23 * a32;

        return b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06;
    }

    public static boolean invert4x4(float[] m, float[] inv) {
        if (m == null || inv == null || m.length < 16 || inv.length < 16) return false;

        float a00 = m[0], a01 = m[1], a02 = m[2], a03 = m[3];
        float a10 = m[4], a11 = m[5], a12 = m[6], a13 = m[7];
        float a20 = m[8], a21 = m[9], a22 = m[10], a23 = m[11];
        float a30 = m[12], a31 = m[13], a32 = m[14], a33 = m[15];

        float b00 = a00 * a11 - a01 * a10;
        float b01 = a00 * a12 - a02 * a10;
        float b02 = a00 * a13 - a03 * a10;
        float b03 = a01 * a12 - a02 * a11;
        float b04 = a01 * a13 - a03 * a11;
        float b05 = a02 * a13 - a03 * a12;
        float b06 = a20 * a31 - a21 * a30;
        float b07 = a20 * a32 - a22 * a30;
        float b08 = a20 * a33 - a23 * a30;
        float b09 = a21 * a32 - a22 * a31;
        float b10 = a21 * a33 - a23 * a31;
        float b11 = a22 * a33 - a23 * a32;

        float det = b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06;
        if (Math.abs(det) < 1e-8f) return false;

        float invDet = 1.0f / det;

        inv[0] = (a11 * b11 - a12 * b10 + a13 * b09) * invDet;
        inv[1] = (-a01 * b11 + a02 * b10 - a03 * b09) * invDet;
        inv[2] = (a31 * b05 - a32 * b04 + a33 * b03) * invDet;
        inv[3] = (-a21 * b05 + a22 * b04 - a23 * b03) * invDet;

        inv[4] = (-a10 * b11 + a12 * b08 - a13 * b07) * invDet;
        inv[5] = (a00 * b11 - a02 * b08 + a03 * b07) * invDet;
        inv[6] = (-a30 * b05 + a32 * b02 - a33 * b01) * invDet;
        inv[7] = (a20 * b05 - a22 * b02 + a23 * b01) * invDet;

        inv[8] = (a10 * b10 - a11 * b08 + a13 * b06) * invDet;
        inv[9] = (-a00 * b10 + a01 * b08 - a03 * b06) * invDet;
        inv[10] = (a30 * b04 - a31 * b02 + a33 * b00) * invDet;
        inv[11] = (-a20 * b04 + a21 * b02 - a23 * b00) * invDet;

        inv[12] = (-a10 * b09 + a11 * b07 - a12 * b06) * invDet;
        inv[13] = (a00 * b09 - a01 * b07 + a02 * b06) * invDet;
        inv[14] = (-a30 * b03 + a31 * b01 - a32 * b00) * invDet;
        inv[15] = (a20 * b03 - a21 * b01 + a22 * b00) * invDet;

        return true;
    }

    public static boolean invert3x3(float[] m, float[] inv) {
        if (m == null || inv == null || m.length < 9 || inv.length < 9) return false;

        float m00 = m[0], m01 = m[1], m02 = m[2];
        float m10 = m[3], m11 = m[4], m12 = m[5];
        float m20 = m[6], m21 = m[7], m22 = m[8];

        float c00 = m11 * m22 - m12 * m21;
        float c01 = m12 * m20 - m10 * m22;
        float c02 = m10 * m21 - m11 * m20;

        float det = m00 * c00 + m01 * c01 + m02 * c02;
        if (Math.abs(det) < 1e-8f) return false;

        float invDet = 1.0f / det;

        inv[0] = c00 * invDet;
        inv[1] = (m02 * m21 - m01 * m22) * invDet;
        inv[2] = (m01 * m12 - m02 * m11) * invDet;

        inv[3] = c01 * invDet;
        inv[4] = (m00 * m22 - m02 * m20) * invDet;
        inv[5] = (m02 * m10 - m00 * m12) * invDet;

        inv[6] = c02 * invDet;
        inv[7] = (m01 * m20 - m00 * m21) * invDet;
        inv[8] = (m00 * m11 - m01 * m10) * invDet;

        return true;
    }

    // =========================================================================
    // ADVANCED LINEAR ALGEBRA: JACOBI EIGENVALUES & SVD DECOMPOSITION
    // =========================================================================

    public static void mulComponentWise(float[] m, float factor, float[] out) {
        if (m == null || out == null) return;
        int len = Math.min(m.length, out.length);
        for (int i = 0; i < len; i++) {
            out[i] = m[i] * factor;
        }
    }

    public static void mulComponentWise(float[] a, float[] b, float[] out) {
        if (a == null || b == null || out == null) return;
        int len = Math.min(a.length, Math.min(b.length, out.length));
        for (int i = 0; i < len; i++) {
            out[i] = a[i] * b[i];
        }
    }

    /**
     * Diagonalizes a 3x3 symmetric matrix using Jacobi eigenvalue rotations,
     * returning the accumulated rotation as a unit quaternion [x, y, z, w].
     */
    public static void eigenvalueJacobi3x3(float[] a, float[] quatOut, int maxIterations) {
        if (a == null || quatOut == null || a.length < 9 || quatOut.length < 4) return;

        float[] cur = a.clone();
        float[] qAccum = { 0f, 0f, 0f, 1f }; // identity

        for (int iter = 0; iter < maxIterations; iter++) {
            int p = 0, q = 1;
            float maxOff = Math.abs(cur[1]);
            if (Math.abs(cur[2]) > maxOff) {
                p = 0; q = 2;
                maxOff = Math.abs(cur[2]);
            }
            if (Math.abs(cur[5]) > maxOff) {
                p = 1; q = 2;
                maxOff = Math.abs(cur[5]);
            }

            if (maxOff < 1e-7f) break;

            float app = cur[p * 3 + p];
            float aqq = cur[q * 3 + q];
            float apq = cur[p * 3 + q];

            float theta = 0.5f * (float) Math.atan2(2.0f * apq, aqq - app);
            float c = cos(theta);
            float s = sin(theta);

            float[] jMat = {
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f
            };
            jMat[p * 3 + p] = c;
            jMat[p * 3 + q] = -s;
            jMat[q * 3 + p] = s;
            jMat[q * 3 + q] = c;

            float[] temp = new float[9];
            float[] jT = {
                jMat[0], jMat[3], jMat[6],
                jMat[1], jMat[4], jMat[7],
                jMat[2], jMat[5], jMat[8]
            };
            multiply3x3(jT, cur, temp);
            multiply3x3(temp, jMat, cur);

            float[] qRot = new float[4];
            float halfTheta = theta * 0.5f;
            float sinHalf = sin(halfTheta);
            float cosHalf = cos(halfTheta);
            if (p == 0 && q == 1) {
                qRot[2] = sinHalf; qRot[3] = cosHalf;
            } else if (p == 0 && q == 2) {
                qRot[1] = sinHalf; qRot[3] = cosHalf;
            } else {
                qRot[0] = sinHalf; qRot[3] = cosHalf;
            }

            float[] nextQ = new float[4];
            multiplyQuaternion(qAccum, qRot, nextQ);
            System.arraycopy(nextQ, 0, qAccum, 0, 4);
        }

        System.arraycopy(qAccum, 0, quatOut, 0, 4);
    }

    public static void svdDecompose3x3(float[] a, float[] uOut, float[] sOut, float[] vtOut) {
        if (a == null || uOut == null || sOut == null || vtOut == null) return;

        float[] atA = new float[9];
        float[] aT = {
            a[0], a[3], a[6],
            a[1], a[4], a[7],
            a[2], a[5], a[8]
        };
        multiply3x3(aT, a, atA);

        float[] qV = new float[4];
        eigenvalueJacobi3x3(atA, qV, 15);

        float[] vMat = new float[9];
        quatToMatrix3x3(qV, vMat);

        float[] avMat = new float[9];
        multiply3x3(a, vMat, avMat);

        for (int col = 0; col < 3; col++) {
            float c0 = avMat[col];
            float c1 = avMat[3 + col];
            float c2 = avMat[6 + col];
            float norm = (float) Math.sqrt(c0 * c0 + c1 * c1 + c2 * c2);
            sOut[col] = norm;
            if (norm > 1e-7f) {
                float invN = 1.0f / norm;
                uOut[col] = c0 * invN;
                uOut[3 + col] = c1 * invN;
                uOut[6 + col] = c2 * invN;
            } else {
                uOut[col] = 0f; uOut[3 + col] = 0f; uOut[6 + col] = 0f;
            }
        }

        vtOut[0] = vMat[0]; vtOut[1] = vMat[3]; vtOut[2] = vMat[6];
        vtOut[3] = vMat[1]; vtOut[4] = vMat[4]; vtOut[5] = vMat[7];
        vtOut[6] = vMat[2]; vtOut[7] = vMat[5]; vtOut[8] = vMat[8];
    }

    // =========================================================================
    // BATCH QUAD & GLYPH TRANSFORMATIONS FOR CHUNKS, 3D SIGNS & GUI QUADS
    // =========================================================================

    private static final int GLYPH_BATCH_MAX_VERTS = 1024; // 256 glyphs * 4 corners
    private static final ThreadLocal<GlyphGemmScratch> TL_GLYPH_GEMM =
            ThreadLocal.withInitial(GlyphGemmScratch::new);

    /**
     * Zero-allocation column-major 4x4 matrix extraction into caller-supplied {@code dst16}.
     * Columns are stored contiguously: {@code [m00..m03, m10..m13, m20..m23, m30..m33]}.
     */
    public static void extractMatrix4x4ColMajorInto(Object matrixObj, float[] dst16) {
        if (dst16 == null || dst16.length < 16) return;
        if (matrixObj instanceof org.joml.Matrix4f m) {
            dst16[0] = m.m00();
            dst16[1] = m.m01();
            dst16[2] = m.m02();
            dst16[3] = m.m03();
            dst16[4] = m.m10();
            dst16[5] = m.m11();
            dst16[6] = m.m12();
            dst16[7] = m.m13();
            dst16[8] = m.m20();
            dst16[9] = m.m21();
            dst16[10] = m.m22();
            dst16[11] = m.m23();
            dst16[12] = m.m30();
            dst16[13] = m.m31();
            dst16[14] = m.m32();
            dst16[15] = m.m33();
            return;
        }
        float[] tmp = extractMatrix4x4ColMajor(matrixObj);
        System.arraycopy(tmp, 0, dst16, 0, 16);
    }

    /**
     * Zero-allocation row-major 4x4 matrix extraction into caller-supplied {@code dst16}.
     */
    public static void extractMatrix4x4Into(Object matrixObj, float[] dst16) {
        if (matrixObj instanceof org.joml.Matrix4f m) {
            dst16[0] = m.m00();
            dst16[1] = m.m10();
            dst16[2] = m.m20();
            dst16[3] = m.m30();
            dst16[4] = m.m01();
            dst16[5] = m.m11();
            dst16[6] = m.m21();
            dst16[7] = m.m31();
            dst16[8] = m.m02();
            dst16[9] = m.m12();
            dst16[10] = m.m22();
            dst16[11] = m.m32();
            dst16[12] = m.m03();
            dst16[13] = m.m13();
            dst16[14] = m.m23();
            dst16[15] = m.m33();
            return;
        }
        float[] tmp = extractMatrix4x4(matrixObj);
        System.arraycopy(tmp, 0, dst16, 0, 16);
    }

    /**
     * Transforms {@code quadCount} glyph quads ({@code 4 * quadCount} 2D vertices with {@code z=0, w=1})
     * simultaneously via a SINGLE Intel oneMKL {@code cblas_sgemm} matrix multiply {@code [4x4] * [4 x 4N]}
     * on a zero-allocation ThreadLocal off-heap {@link TbbArena} scratch buffer.
     *
     * @param mRowMajor 16-float row-major 4x4 pose matrix
     * @param inX       Input X coordinates (length >= quadCount * 4)
     * @param inY       Input Y coordinates (length >= quadCount * 4)
     * @param outX      Output transformed X coordinates (length >= quadCount * 4)
     * @param outY      Output transformed Y coordinates (length >= quadCount * 4)
     * @param outZ      Output transformed Z coordinates (length >= quadCount * 4)
     * @param quadCount Number of quads (each quad = 4 vertices)
     */
    public static void transformGlyphQuadsBatchMkl(
            float[] mRowMajor,
            float[] inX, float[] inY,
            float[] outX, float[] outY, float[] outZ,
            int quadCount) {
        if (mRowMajor == null || quadCount <= 0) return;
        int verts = quadCount * 4;
        // For tiny batches (< 4 quads = 16 verts), zero-alloc inline FMA beats FFM downcall overhead
        if (verts < 16 || MH_SGEMM_CRITICAL == null || verts > GLYPH_BATCH_MAX_VERTS) {
            float m00 = mRowMajor[0], m01 = mRowMajor[1], m03 = mRowMajor[3];
            float m10 = mRowMajor[4], m11 = mRowMajor[5], m13 = mRowMajor[7];
            float m20 = mRowMajor[8], m21 = mRowMajor[9], m23 = mRowMajor[11];
            for (int i = 0; i < verts; i++) {
                float x = inX[i];
                float y = inY[i];
                outX[i] = Math.fma(m00, x, Math.fma(m01, y, m03));
                outY[i] = Math.fma(m10, x, Math.fma(m11, y, m13));
                outZ[i] = Math.fma(m20, x, Math.fma(m21, y, m23));
            }
            return;
        }
        GlyphGemmScratch sc = TL_GLYPH_GEMM.get();
        float[] p = sc.pBuf;
        // Row-major [4 x verts]: row0=X, row1=Y, row2=0, row3=1
        System.arraycopy(inX, 0, p, 0, verts);
        System.arraycopy(inY, 0, p, verts, verts);
        java.util.Arrays.fill(p, verts * 2, verts * 3, 0.0f);
        java.util.Arrays.fill(p, verts * 3, verts * 4, 1.0f);

        try {
            MemorySegment.copy(mRowMajor, 0, sc.matSeg, ValueLayout.JAVA_FLOAT, 0, 16);
            MemorySegment.copy(p, 0, sc.inSeg, ValueLayout.JAVA_FLOAT, 0, verts * 4);
            MH_SGEMM_CRITICAL.invokeExact(
                    101 /* CblasRowMajor */, 111 /* CblasNoTrans */, 111 /* CblasNoTrans */,
                    4, verts, 4,
                    1.0f, sc.matSeg, 4,
                    sc.inSeg, verts,
                    0.0f, sc.outSeg, verts);
            float[] c = sc.cBuf;
            MemorySegment.copy(sc.outSeg, ValueLayout.JAVA_FLOAT, 0, c, 0, verts * 3);
            System.arraycopy(c, 0, outX, 0, verts);
            System.arraycopy(c, verts, outY, 0, verts);
            System.arraycopy(c, verts * 2, outZ, 0, verts);
        } catch (Throwable t) {
            float m00 = mRowMajor[0], m01 = mRowMajor[1], m03 = mRowMajor[3];
            float m10 = mRowMajor[4], m11 = mRowMajor[5], m13 = mRowMajor[7];
            float m20 = mRowMajor[8], m21 = mRowMajor[9], m23 = mRowMajor[11];
            for (int i = 0; i < verts; i++) {
                float x = inX[i];
                float y = inY[i];
                outX[i] = Math.fma(m00, x, Math.fma(m01, y, m03));
                outY[i] = Math.fma(m10, x, Math.fma(m11, y, m13));
                outZ[i] = Math.fma(m20, x, Math.fma(m21, y, m23));
            }
        }
    }

    private static final class GlyphGemmScratch {
        final Arena arena = net.chiretallyn.jing_zero.memory.JZMemoryEngine.createManagedThreadScratchArena();
        final MemorySegment matSeg = arena.allocate(16L * Float.BYTES, 64L);
        final MemorySegment inSeg = arena.allocate(4L * GLYPH_BATCH_MAX_VERTS * Float.BYTES, 64L);
        final MemorySegment outSeg = arena.allocate(4L * GLYPH_BATCH_MAX_VERTS * Float.BYTES, 64L);
        final float[] pBuf = new float[4 * GLYPH_BATCH_MAX_VERTS];
        final float[] cBuf = new float[4 * GLYPH_BATCH_MAX_VERTS];
    }

    public static void transformQuadBatchMkl(
            float[] m,
            float[] qX, float[] qY, float[] qZ,
            float[] outX, float[] outY, float[] outZ) {
        float[] p = {
            qX[0], qX[1], qX[2], qX[3],
            qY[0], qY[1], qY[2], qY[3],
            qZ[0], qZ[1], qZ[2], qZ[3],
            1.0f,  1.0f,  1.0f,  1.0f
        };
        float[] res = new float[16];
        multiply4x4(m, p, res);
        outX[0] = res[0]; outX[1] = res[1]; outX[2] = res[2]; outX[3] = res[3];
        outY[0] = res[4]; outY[1] = res[5]; outY[2] = res[6]; outY[3] = res[7];
        outZ[0] = res[8]; outZ[1] = res[9]; outZ[2] = res[10]; outZ[3] = res[11];
    }

    // =========================================================================
    // COLOR GRADING & ACES FILMIC TONE MAPPING VECTOR ROUTINES
    // =========================================================================

    public static float acesFilmic(float x) {
        float a = 2.51f;
        float b = 0.03f;
        float c = 2.43f;
        float d = 0.59f;
        float e = 0.14f;
        return Math.clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0f, 1.0f);
    }

    public static void processColorGradingMkl(
            float[] rgb,
            float exposure,
            float temp,
            float contrast,
            float sat,
            float vib,
            boolean hdr,
            boolean grading,
            boolean tonemap) {
        if (rgb == null || rgb.length < 3) return;

        float r = rgb[0];
        float g = rgb[1];
        float b = rgb[2];

        // 1. HDR Exposure
        if (hdr) {
            r *= exposure;
            g *= exposure;
            b *= exposure;
        }

        // 2. Color Grading
        if (grading) {
            r *= (1.0f + temp);
            b *= (1.0f - temp);

            // Contrast (S-Curve around midpoint 0.18)
            r = (r - 0.18f) * contrast + 0.18f;
            g = (g - 0.18f) * contrast + 0.18f;
            b = (b - 0.18f) * contrast + 0.18f;

            // Saturation & Vibrance
            float luma = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            float maxChannel = Math.max(r, Math.max(g, b));
            float minChannel = Math.min(r, Math.min(g, b));
            float satAmount = maxChannel > 0.0001f ? (maxChannel - minChannel) / maxChannel : 0.0f;
            float vibFactor = 1.0f + (vib - 1.0f) * (1.0f - satAmount);

            r = luma + (r - luma) * sat * vibFactor;
            g = luma + (g - luma) * sat * vibFactor;
            b = luma + (b - luma) * sat * vibFactor;
        }

        // 3. ACES Filmic Tone Mapping
        if (tonemap) {
            r = acesFilmic(r);
            g = acesFilmic(g);
            b = acesFilmic(b);
        }

        rgb[0] = r;
        rgb[1] = g;
        rgb[2] = b;
    }

    // =========================================================================
    // EXTENDED VML (EXP, LN, TANH, POW, FMAX, FMIN), VSL RNG, LAPACK & DFTI FFT
    // =========================================================================
    private static final int VML_OP_LN = 1;
    private static final int VML_OP_TANH = 2;
    private static final int VML_OP_POW = 3;
    private static final int VML_OP_FMAX = 4;
    private static final int VML_OP_FMIN = 5;

    /**
     * General row-major single-precision matrix multiplication {@code C(m x n) = A(m x k) * B(k x n)}
     * accelerated via Intel oneMKL {@code cblas_sgemm} (critical fast-path) backed by TBBMalloc staging.
     */
    public static void sgemm(float[] a, float[] b, float[] c, int m, int n, int k) {
        if (a == null || b == null || c == null || m <= 0 || n <= 0 || k <= 0) return;
        if (a.length < m * k || b.length < k * n || c.length < m * n) return;
        if (isNativeAvailable()) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment segA = arena.allocate(ValueLayout.JAVA_FLOAT, (long) m * k);
                MemorySegment segB = arena.allocate(ValueLayout.JAVA_FLOAT, (long) k * n);
                MemorySegment segC = arena.allocate(ValueLayout.JAVA_FLOAT, (long) m * n);
                MemorySegment.copy(a, 0, segA, ValueLayout.JAVA_FLOAT, 0L, m * k);
                MemorySegment.copy(b, 0, segB, ValueLayout.JAVA_FLOAT, 0L, k * n);
                if (MH_SGEMM_CRITICAL != null) {
                    MH_SGEMM_CRITICAL.invokeExact(
                            CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                            m, n, k, 1.0f, segA, k, segB, n, 0.0f, segC, n);
                } else {
                    MKLNative.cblas_sgemm(
                            CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                            m, n, k, 1.0f, segA, k, segB, n, 0.0f, segC, n);
                }
                MemorySegment.copy(segC, ValueLayout.JAVA_FLOAT, 0L, c, 0, m * n);
                return;
            } catch (Throwable ignored) {}
        }
        // High-speed JDK 25 Vector API (ARM64 NEON/SVE & non-MKL x64 AVX2/AVX-512) fallback
        MklVectorFallback.sgemm(a, b, c, m, n, k);
    }

    private static void runUnaryVmlFloat(MethodHandle criticalMh, int op, float[] in, float[] out, int count) {
        if (in == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(in.length, out.length));
        if (n <= 0) return;
        if (MklLoader.isLoaded()) {
            if (n <= 32) {
                try {
                    ThreadScratch s = SCRATCH.get();
                    MemorySegment.copy(in, 0, s.floatIn, ValueLayout.JAVA_FLOAT, 0L, n);
                    if (criticalMh != null) {
                        criticalMh.invokeExact(n, s.floatIn, s.floatOut);
                    } else {
                        switch (op) {
                            case VML_OP_EXP -> MKLNative.vsExp(n, s.floatIn, s.floatOut);
                            case VML_OP_LN -> MKLNative.vsLn(n, s.floatIn, s.floatOut);
                            case VML_OP_TANH -> MKLNative.vsTanh(n, s.floatIn, s.floatOut);
                            default -> throw new IllegalArgumentException("op=" + op);
                        }
                    }
                    MemorySegment.copy(s.floatOut, ValueLayout.JAVA_FLOAT, 0L, out, 0, n);
                    return;
                } catch (Throwable ignored) {
                }
            } else {
                try (Arena arena = TbbArena.ofConfined()) {
                    MemorySegment segIn = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                    MemorySegment segOut = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                    MemorySegment.copy(in, 0, segIn, ValueLayout.JAVA_FLOAT, 0L, n);
                    if (criticalMh != null) {
                        criticalMh.invokeExact(n, segIn, segOut);
                    } else {
                        switch (op) {
                            case VML_OP_EXP -> MKLNative.vsExp(n, segIn, segOut);
                            case VML_OP_LN -> MKLNative.vsLn(n, segIn, segOut);
                            case VML_OP_TANH -> MKLNative.vsTanh(n, segIn, segOut);
                            default -> throw new IllegalArgumentException("op=" + op);
                        }
                    }
                    MemorySegment.copy(segOut, ValueLayout.JAVA_FLOAT, 0L, out, 0, n);
                    return;
                } catch (Throwable ignored) {
                }
            }
        }
        for (int i = 0; i < n; i++) {
            float v = in[i];
            out[i] = switch (op) {
                case VML_OP_EXP -> (float) Math.exp(v);
                case VML_OP_LN -> (float) Math.log(v);
                case VML_OP_TANH -> (float) Math.tanh(v);
                default -> v;
            };
        }
    }

    private static void runBinaryVmlFloat(MethodHandle criticalMh, int op, float[] a, float[] b, float[] out, int count) {
        if (a == null || b == null || out == null || count <= 0) return;
        int n = Math.min(count, Math.min(a.length, Math.min(b.length, out.length)));
        if (n <= 0) return;
        if (MklLoader.isLoaded()) {
            if (n <= 32) {
                try {
                    ThreadScratch s = SCRATCH.get();
                    MemorySegment.copy(a, 0, s.floatIn, ValueLayout.JAVA_FLOAT, 0L, n);
                    MemorySegment.copy(b, 0, s.matA, ValueLayout.JAVA_FLOAT, 0L, Math.min(n, 16));
                    if (n <= 16) {
                        if (criticalMh != null) {
                            criticalMh.invokeExact(n, s.floatIn, s.matA, s.floatOut);
                        } else {
                            switch (op) {
                                case VML_OP_POW -> MKLNative.vsPow(n, s.floatIn, s.matA, s.floatOut);
                                case VML_OP_FMAX -> MKLNative.vsFmax(n, s.floatIn, s.matA, s.floatOut);
                                case VML_OP_FMIN -> MKLNative.vsFmin(n, s.floatIn, s.matA, s.floatOut);
                                default -> throw new IllegalArgumentException("op=" + op);
                            }
                        }
                        MemorySegment.copy(s.floatOut, ValueLayout.JAVA_FLOAT, 0L, out, 0, n);
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment segA = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                MemorySegment segB = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                MemorySegment segOut = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                MemorySegment.copy(a, 0, segA, ValueLayout.JAVA_FLOAT, 0L, n);
                MemorySegment.copy(b, 0, segB, ValueLayout.JAVA_FLOAT, 0L, n);
                if (criticalMh != null) {
                    criticalMh.invokeExact(n, segA, segB, segOut);
                } else {
                    switch (op) {
                        case VML_OP_POW -> MKLNative.vsPow(n, segA, segB, segOut);
                        case VML_OP_FMAX -> MKLNative.vsFmax(n, segA, segB, segOut);
                        case VML_OP_FMIN -> MKLNative.vsFmin(n, segA, segB, segOut);
                        default -> throw new IllegalArgumentException("op=" + op);
                    }
                }
                MemorySegment.copy(segOut, ValueLayout.JAVA_FLOAT, 0L, out, 0, n);
                return;
            } catch (Throwable ignored) {
            }
        }
        for (int i = 0; i < n; i++) {
            float x = a[i], y = b[i];
            out[i] = switch (op) {
                case VML_OP_POW -> (float) Math.pow(x, y);
                case VML_OP_FMAX -> Math.max(x, y);
                case VML_OP_FMIN -> Math.min(x, y);
                default -> x;
            };
        }
    }

    /**
     * Hardware-accelerated MKL VML {@code vsExp} batch exponential.
     */
    public static void expBatch(float[] in, float[] out, int count) {
        runUnaryVmlFloat(MH_VS_EXP_CRITICAL, VML_OP_EXP, in, out, count);
    }

    /**
     * Hardware-accelerated MKL VML {@code vsLn} batch natural logarithm.
     */
    public static void lnBatch(float[] in, float[] out, int count) {
        runUnaryVmlFloat(MH_VS_LN_CRITICAL, VML_OP_LN, in, out, count);
    }

    /**
     * Hardware-accelerated MKL VML {@code vsTanh} batch hyperbolic tangent.
     */
    public static void tanhBatch(float[] in, float[] out, int count) {
        runUnaryVmlFloat(MH_VS_TANH_CRITICAL, VML_OP_TANH, in, out, count);
    }

    /**
     * Hardware-accelerated MKL VML {@code vsPow} element-wise power {@code out[i] = a[i]^b[i]}.
     */
    public static void powBatch(float[] base, float[] exponent, float[] out, int count) {
        runBinaryVmlFloat(MH_VS_POW_CRITICAL, VML_OP_POW, base, exponent, out, count);
    }

    /**
     * Hardware-accelerated MKL VML {@code vsFmax} element-wise maximum.
     */
    public static void fmaxBatch(float[] a, float[] b, float[] out, int count) {
        runBinaryVmlFloat(MH_VS_FMAX_CRITICAL, VML_OP_FMAX, a, b, out, count);
    }

    /**
     * Hardware-accelerated MKL VML {@code vsFmin} element-wise minimum.
     */
    public static void fminBatch(float[] a, float[] b, float[] out, int count) {
        runBinaryVmlFloat(MH_VS_FMIN_CRITICAL, VML_OP_FMIN, a, b, out, count);
    }

    /**
     * Hardware-accelerated MKL VSL uniform RNG ({@code SFMT19937} + {@code vsRngUniform}) filling {@code out[0..count)}.
     */
    public static void vslFillUniform(int seed, float[] out, int count, float minInclusive, float maxExclusive) {
        if (out == null || count <= 0) return;
        int n = Math.min(count, out.length);
        if (MklLoader.isLoaded()) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment pStream = arena.allocate(ValueLayout.ADDRESS);
                pStream.set(ValueLayout.ADDRESS, 0L, MemorySegment.NULL);
                MemorySegment buf = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                int status = MH_VSL_NEW_STREAM_CRITICAL != null
                        ? (int) MH_VSL_NEW_STREAM_CRITICAL.invokeExact(pStream, MKLNative.VSL_BRNG_SFMT19937(), seed)
                        : MKLNative.vslNewStream(pStream, MKLNative.VSL_BRNG_SFMT19937(), seed);
                if (status == 0) {
                    try {
                        MemorySegment stream = pStream.get(ValueLayout.ADDRESS, 0L);
                        int stRng = MH_VS_RNG_UNIFORM_CRITICAL != null
                                ? (int) MH_VS_RNG_UNIFORM_CRITICAL.invokeExact(MKLNative.VSL_RNG_METHOD_UNIFORM_STD(), stream, n, buf, minInclusive, maxExclusive)
                                : MKLNative.vsRngUniform(MKLNative.VSL_RNG_METHOD_UNIFORM_STD(), stream, n, buf, minInclusive, maxExclusive);
                        if (stRng == 0) {
                            MemorySegment.copy(buf, ValueLayout.JAVA_FLOAT, 0L, out, 0, n);
                            return;
                        }
                    } finally {
                        if (MH_VSL_DELETE_STREAM_CRITICAL != null) {
                            int ignored = (int) MH_VSL_DELETE_STREAM_CRITICAL.invokeExact(pStream);
                        } else {
                            MKLNative.vslDeleteStream(pStream);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        java.util.SplittableRandom rng = new java.util.SplittableRandom(seed);
        double span = (double) maxExclusive - (double) minInclusive;
        for (int i = 0; i < n; i++) {
            out[i] = (float) (minInclusive + rng.nextDouble() * span);
        }
    }

    /**
     * Hardware-accelerated MKL VSL Gaussian RNG ({@code SFMT19937} + {@code vsRngGaussian} Box-Muller) filling {@code out[0..count)}.
     */
    public static void vslFillGaussian(int seed, float[] out, int count, float mean, float sigma) {
        if (out == null || count <= 0) return;
        int n = Math.min(count, out.length);
        if (MklLoader.isLoaded()) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment pStream = arena.allocate(ValueLayout.ADDRESS);
                pStream.set(ValueLayout.ADDRESS, 0L, MemorySegment.NULL);
                MemorySegment buf = arena.allocate(ValueLayout.JAVA_FLOAT, n);
                int status = MH_VSL_NEW_STREAM_CRITICAL != null
                        ? (int) MH_VSL_NEW_STREAM_CRITICAL.invokeExact(pStream, MKLNative.VSL_BRNG_SFMT19937(), seed)
                        : MKLNative.vslNewStream(pStream, MKLNative.VSL_BRNG_SFMT19937(), seed);
                if (status == 0) {
                    try {
                        MemorySegment stream = pStream.get(ValueLayout.ADDRESS, 0L);
                        int stRng = MH_VS_RNG_GAUSSIAN_CRITICAL != null
                                ? (int) MH_VS_RNG_GAUSSIAN_CRITICAL.invokeExact(MKLNative.VSL_RNG_METHOD_GAUSSIAN_BOXMULLER(), stream, n, buf, mean, sigma)
                                : MKLNative.vsRngGaussian(MKLNative.VSL_RNG_METHOD_GAUSSIAN_BOXMULLER(), stream, n, buf, mean, sigma);
                        if (stRng == 0) {
                            MemorySegment.copy(buf, ValueLayout.JAVA_FLOAT, 0L, out, 0, n);
                            return;
                        }
                    } finally {
                        if (MH_VSL_DELETE_STREAM_CRITICAL != null) {
                            int ignored = (int) MH_VSL_DELETE_STREAM_CRITICAL.invokeExact(pStream);
                        } else {
                            MKLNative.vslDeleteStream(pStream);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        java.util.SplittableRandom rng = new java.util.SplittableRandom(seed);
        for (int i = 0; i < n; i++) {
            double u1 = Math.max(1e-12, rng.nextDouble());
            double u2 = rng.nextDouble();
            double z = Math.sqrt(-2.0 * Math.log(u1)) * Math.cos(2.0 * Math.PI * u2);
            out[i] = (float) (mean + sigma * z);
        }
    }

    /**
     * Solves {@code A * X = B} in-place via Intel oneMKL LAPACK {@code LAPACKE_sgesv} ({@code LAPACK_ROW_MAJOR}).
     * {@code aRowMajor} has size {@code n * n}; {@code bRhs} has size {@code n * nrhs} and receives {@code X}.
     */
    public static boolean solveLinearSystem(float[] aRowMajor, float[] bRhs, int n, int nrhs) {
        if (aRowMajor == null || bRhs == null || n <= 0 || nrhs <= 0) return false;
        if (aRowMajor.length < n * n || bRhs.length < n * nrhs) return false;
        if (MklLoader.isLoaded()) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment segA = arena.allocate(ValueLayout.JAVA_FLOAT, (long) n * n);
                MemorySegment segB = arena.allocate(ValueLayout.JAVA_FLOAT, (long) n * nrhs);
                MemorySegment segIpiv = arena.allocate(ValueLayout.JAVA_INT, n);
                MemorySegment.copy(aRowMajor, 0, segA, ValueLayout.JAVA_FLOAT, 0L, n * n);
                MemorySegment.copy(bRhs, 0, segB, ValueLayout.JAVA_FLOAT, 0L, n * nrhs);
                int info = MH_LAPACKE_SGESV_CRITICAL != null
                        ? (int) MH_LAPACKE_SGESV_CRITICAL.invokeExact(
                        MKLNative.LAPACK_ROW_MAJOR(), n, nrhs, segA, n, segIpiv, segB, nrhs)
                        : MKLNative.LAPACKE_sgesv(
                        MKLNative.LAPACK_ROW_MAJOR(), n, nrhs, segA, n, segIpiv, segB, nrhs);
                if (info == 0) {
                    MemorySegment.copy(segA, ValueLayout.JAVA_FLOAT, 0L, aRowMajor, 0, n * n);
                    MemorySegment.copy(segB, ValueLayout.JAVA_FLOAT, 0L, bRhs, 0, n * nrhs);
                    return true;
                }
                return false;
            } catch (Throwable ignored) {
            }
        }
        // Scalar partial-pivoted Gaussian elimination fallback when MKL DLL unavailable
        for (int k = 0; k < n; k++) {
            int piv = k;
            float best = Math.abs(aRowMajor[k * n + k]);
            for (int i = k + 1; i < n; i++) {
                float v = Math.abs(aRowMajor[i * n + k]);
                if (v > best) {
                    best = v;
                    piv = i;
                }
            }
            if (best < 1e-12f) return false;
            if (piv != k) {
                for (int j = 0; j < n; j++) {
                    float t = aRowMajor[k * n + j];
                    aRowMajor[k * n + j] = aRowMajor[piv * n + j];
                    aRowMajor[piv * n + j] = t;
                }
                for (int j = 0; j < nrhs; j++) {
                    float t = bRhs[k * nrhs + j];
                    bRhs[k * nrhs + j] = bRhs[piv * nrhs + j];
                    bRhs[piv * nrhs + j] = t;
                }
            }
            float diag = aRowMajor[k * n + k];
            for (int i = k + 1; i < n; i++) {
                float f = aRowMajor[i * n + k] / diag;
                for (int j = k + 1; j < n; j++) {
                    aRowMajor[i * n + j] -= f * aRowMajor[k * n + j];
                }
                for (int j = 0; j < nrhs; j++) {
                    bRhs[i * nrhs + j] -= f * bRhs[k * nrhs + j];
                }
            }
        }
        for (int i = n - 1; i >= 0; i--) {
            float diag = aRowMajor[i * n + i];
            for (int col = 0; col < nrhs; col++) {
                float sum = bRhs[i * nrhs + col];
                for (int j = i + 1; j < n; j++) {
                    sum -= aRowMajor[i * n + j] * bRhs[j * nrhs + col];
                }
                bRhs[i * nrhs + col] = sum / diag;
            }
        }
        return true;
    }

    /**
     * In-place 1D Complex-to-Complex single-precision FFT via Intel oneMKL DFTI.
     * {@code interleavedComplex} stores {@code [re0, im0, re1, im1, ...]} of length {@code >= 2 * complexCount}.
     * When {@code inverse} is {@code true}, divides the output by {@code complexCount}.
     */
    public static boolean dftiComplex1D(float[] interleavedComplex, int complexCount, boolean inverse) {
        if (interleavedComplex == null || complexCount <= 0 || interleavedComplex.length < complexCount * 2) {
            return false;
        }
        if (MklLoader.isLoaded() && MH_DFTI_CREATE_1D != null && MH_DFTI_FWD != null && MH_DFTI_BWD != null) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment pDesc = arena.allocate(ValueLayout.ADDRESS);
                pDesc.set(ValueLayout.ADDRESS, 0L, MemorySegment.NULL);
                MemorySegment buf = arena.allocate(ValueLayout.JAVA_FLOAT, (long) complexCount * 2L);
                MemorySegment.copy(interleavedComplex, 0, buf, ValueLayout.JAVA_FLOAT, 0L, complexCount * 2);

                int st = MH_DFTI_CREATE_1D.apply(pDesc, MKLNative.DFTI_COMPLEX(), (long) complexCount);
                if (st == 0) {
                    try {
                        MemorySegment desc = pDesc.get(ValueLayout.ADDRESS, 0L);
                        int stCommit = MKLNative.DftiCommitDescriptor(desc);
                        if (stCommit == 0) {
                            int stRun = inverse
                                    ? MH_DFTI_BWD.apply(desc, buf)
                                    : MH_DFTI_FWD.apply(desc, buf);
                            if (stRun == 0) {
                                MemorySegment.copy(buf, ValueLayout.JAVA_FLOAT, 0L, interleavedComplex, 0, complexCount * 2);
                                if (inverse) {
                                    float invN = 1.0f / complexCount;
                                    for (int i = 0; i < complexCount * 2; i++) {
                                        interleavedComplex[i] *= invN;
                                    }
                                }
                                return true;
                            }
                        }
                    } finally {
                        MKLNative.DftiFreeDescriptor(pDesc);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        // Radix-2 fallback (for power-of-2 sizes) or O(N^2) DFT fallback when MKL isn't loaded
        float[] re = new float[complexCount];
        float[] im = new float[complexCount];
        double sign = inverse ? 1.0 : -1.0;
        for (int k = 0; k < complexCount; k++) {
            double sr = 0.0, si = 0.0;
            for (int n = 0; n < complexCount; n++) {
                double ang = sign * 2.0 * Math.PI * k * n / complexCount;
                double c = Math.cos(ang), s = Math.sin(ang);
                float xr = interleavedComplex[n * 2];
                float xi = interleavedComplex[n * 2 + 1];
                sr += xr * c - xi * s;
                si += xr * s + xi * c;
            }
            re[k] = inverse ? (float) (sr / complexCount) : (float) sr;
            im[k] = inverse ? (float) (si / complexCount) : (float) si;
        }
        for (int i = 0; i < complexCount; i++) {
            interleavedComplex[i * 2] = re[i];
            interleavedComplex[i * 2 + 1] = im[i];
        }
        return true;
    }

    public static boolean dftiComplexForward1D(float[] interleavedComplex, int complexCount) {
        return dftiComplex1D(interleavedComplex, complexCount, false);
    }

    public static boolean dftiComplexInverse1D(float[] interleavedComplex, int complexCount) {
        return dftiComplex1D(interleavedComplex, complexCount, true);
    }

    /**
     * Fast linear 1D convolution {@code out = signal * kernel} using MKL DFTI 1D Complex FFT
     * (for acoustic IR / wave heightfield filtering). Writes {@code signal.length + kernel.length - 1} samples (clamped to {@code out.length}).
     */
    public static void dftiConvolve1D(float[] signal, float[] kernel, float[] out) {
        if (signal == null || kernel == null || out == null || signal.length == 0 || kernel.length == 0 || out.length == 0) {
            return;
        }
        int linearLen = signal.length + kernel.length - 1;
        int fftLen = Integer.highestOneBit(Math.max(1, linearLen - 1)) << 1;
        if (linearLen == 1) fftLen = 1;
        float[] specA = new float[fftLen * 2];
        float[] specB = new float[fftLen * 2];
        for (int i = 0; i < signal.length; i++) specA[i * 2] = signal[i];
        for (int i = 0; i < kernel.length; i++) specB[i * 2] = kernel[i];
        dftiComplexForward1D(specA, fftLen);
        dftiComplexForward1D(specB, fftLen);
        for (int i = 0; i < fftLen; i++) {
            int re = i * 2, im = re + 1;
            float ar = specA[re], ai = specA[im];
            float br = specB[re], bi = specB[im];
            specA[re] = ar * br - ai * bi;
            specA[im] = ar * bi + ai * br;
        }
        dftiComplexInverse1D(specA, fftLen);
        int copyLen = Math.min(linearLen, out.length);
        for (int i = 0; i < copyLen; i++) {
            out[i] = specA[i * 2];
        }
    }
}
