package net.chiretallyn.mkl.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.mkl.MKLNative;
import net.chiretallyn.mkl.MklLoader;

/** Base Intel oneMKL linear algebra exception directly bound to {@link MKLNative} layouts &amp; LAPACK info codes. */
public class MklException extends JingZeroException {
    public MklException(String message) { super("mkl", 0, "MKL_ERROR", message, null); }
    public MklException(String message, Throwable cause) { super("mkl", 0, "MKL_ERROR", message, cause); }
    public MklException(int info, String message) { super("mkl", info, describeError(info), message, null); }
    public MklException(int info, String errName, String message, Throwable cause) { super("mkl", info, errName, message, cause); }

    public static void checkLapackInfo(int info, String routine) {
        if (info == 0) return;
        if (info < 0) throw new MatrixDimensionException(info, routine + " illegal argument #" + (-info));
        throw new SingularMatrixException(info, routine + " singular/non-convergent factor at index " + info);
    }

    public static void checkLayout(int layout, String routine) {
        if (layout != MKLNative.CblasRowMajor() && layout != MKLNative.CblasColMajor()
                && layout != MKLNative.LAPACK_ROW_MAJOR() && layout != MKLNative.LAPACK_COL_MAJOR()) {
            throw new LayoutMismatchException(layout, routine + " invalid MKL matrix layout");
        }
    }

    public static void checkDimensions(int rows, int cols, int arrayLen, String routine) {
        if (rows <= 0 || cols <= 0 || (long) rows * cols > arrayLen) {
            throw new MatrixDimensionException(MKLNative.MKL_CBWR_ERR_INVALID_INPUT(),
                    routine + " invalid dimensions " + rows + "x" + cols + " for buffer len=" + arrayLen);
        }
    }

    public static boolean isNativeAvailable() { return MklLoader.isLoaded(); }

    public static String describeError(int code) {
        if (code == 0) return "MKL_SUCCESS";
        if (code == MKLNative.MKL_CBWR_ERR_INVALID_INPUT()) return "MKL_CBWR_ERR_INVALID_INPUT";
        return code < 0 ? "LAPACK_ILLEGAL_ARG(" + (-code) + ")" : "LAPACK_SINGULAR(" + code + ")";
    }
}