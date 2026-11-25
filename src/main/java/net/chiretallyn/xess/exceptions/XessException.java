package net.chiretallyn.xess.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.xess.XeSS;
import net.chiretallyn.xess.XessLoader;

/** Base Intel XeSS upscaling exception directly bound to {@link XeSS} {@code xess_result_t} codes. */
public class XessException extends JingZeroException {
    public XessException(String message) { super("xess", 0, "XESS_ERROR", message, null); }
    public XessException(String message, Throwable cause) { super("xess", 0, "XESS_ERROR", message, cause); }
    public XessException(int xessResult, String message) { super("xess", xessResult, describeError(xessResult), message, null); }
    public XessException(int xessResult, String errName, String message, Throwable cause) { super("xess", xessResult, errName, message, cause); }

    public static void check(int xessResult, String operation) {
        if (xessResult == XeSS.XESS_RESULT_SUCCESS()) return;
        if (xessResult == XeSS.XESS_RESULT_ERROR_UNSUPPORTED_DEVICE()
                || xessResult == XeSS.XESS_RESULT_ERROR_UNSUPPORTED_DRIVER()
                || xessResult == XeSS.XESS_RESULT_ERROR_NOT_IMPLEMENTED()) {
            throw new XessBackendException(xessResult, operation + " unsupported XeSS backend/device");
        }
        if (xessResult == XeSS.XESS_RESULT_ERROR_UNINITIALIZED() || xessResult == XeSS.XESS_RESULT_ERROR_DEVICE()) {
            throw new XessContextException(xessResult, operation + " XeSS context uninitialized/device error");
        }
        throw new XessDispatchException(xessResult, operation + " dispatch failed");
    }

    public static boolean isNativeAvailable() { return XessLoader.isLoaded(); }

    public static String describeError(int xessResult) {
        if (xessResult == XeSS.XESS_RESULT_SUCCESS()) return "XESS_RESULT_SUCCESS";
        if (xessResult == XeSS.XESS_RESULT_ERROR_UNSUPPORTED_DEVICE()) return "XESS_RESULT_ERROR_UNSUPPORTED_DEVICE";
        if (xessResult == XeSS.XESS_RESULT_ERROR_UNSUPPORTED_DRIVER()) return "XESS_RESULT_ERROR_UNSUPPORTED_DRIVER";
        if (xessResult == XeSS.XESS_RESULT_ERROR_UNINITIALIZED()) return "XESS_RESULT_ERROR_UNINITIALIZED";
        if (xessResult == XeSS.XESS_RESULT_ERROR_INVALID_ARGUMENT()) return "XESS_RESULT_ERROR_INVALID_ARGUMENT";
        if (xessResult == XeSS.XESS_RESULT_ERROR_DEVICE_OUT_OF_MEMORY()) return "XESS_RESULT_ERROR_DEVICE_OUT_OF_MEMORY";
        if (xessResult == XeSS.XESS_RESULT_ERROR_DEVICE()) return "XESS_RESULT_ERROR_DEVICE";
        return "XESS_RESULT(" + xessResult + ")";
    }
}