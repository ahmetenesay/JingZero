package net.chiretallyn.nvtx.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.nvtx.Nvtx;
import net.chiretallyn.nvtx.NvtxLoader;

import java.lang.foreign.MemorySegment;

/**
 * Base NVIDIA Tools Extension v3 (NVTX) exception bound to {@link Nvtx} &amp; {@link NvtxLoader}.
 */
public class NvtxException extends JingZeroException {
    public NvtxException(String message) {
        super("nvtx", Nvtx.NVTX_FAIL(), "NVTX_FAIL", message, null);
    }

    public NvtxException(String message, Throwable cause) {
        super("nvtx", Nvtx.NVTX_FAIL(), "NVTX_FAIL", message, cause);
    }

    public NvtxException(int code, String message) {
        super("nvtx", code, describeError(code), message, null);
    }

    public NvtxException(int code, String errName, String message, Throwable cause) {
        super("nvtx", code, errName, message, cause);
    }

    public static void checkInit(int result, String operation) {
        if (result == Nvtx.NVTX_SUCCESS()) return;
        if (result == Nvtx.NVTX_ERR_INIT_LOAD_PROPERTY()
                || result == Nvtx.NVTX_ERR_INIT_ACCESS_LIBRARY()
                || result == Nvtx.NVTX_ERR_INIT_LOAD_LIBRARY()
                || result == Nvtx.NVTX_ERR_INIT_MISSING_LIBRARY_ENTRY_POINT()
                || result == Nvtx.NVTX_ERR_INIT_FAILED_LIBRARY_ENTRY_POINT()
                || result == Nvtx.NVTX_ERR_NO_INJECTION_LIBRARY_AVAILABLE()) {
            throw new NvtxInitializationException(result, operation + " initialization failed: " + describeError(result));
        }
        throw new NvtxException(result, operation + " failed");
    }

    public static void checkDomain(MemorySegment domain, String domainName) {
        if (domain == null || domain.equals(MemorySegment.NULL)) {
            throw new NvtxDomainException("Null NVTX domain handle for '" + domainName + "'");
        }
    }

    public static void checkRangeId(long rangeId, String rangeName) {
        if (rangeId == 0L) {
            throw new NvtxRangeException("Invalid NVTX range id (0) for '" + rangeName + "'");
        }
    }

    public static boolean isNativeAvailable() {
        return NvtxLoader.isLoaded();
    }

    public static boolean isEnabled() {
        return NvtxLoader.isEnabled();
    }

    public static String describeError(int code) {
        if (code == Nvtx.NVTX_SUCCESS()) return "NVTX_SUCCESS";
        if (code == Nvtx.NVTX_FAIL()) return "NVTX_FAIL";
        if (code == Nvtx.NVTX_ERR_INIT_LOAD_PROPERTY()) return "NVTX_ERR_INIT_LOAD_PROPERTY";
        if (code == Nvtx.NVTX_ERR_INIT_ACCESS_LIBRARY()) return "NVTX_ERR_INIT_ACCESS_LIBRARY";
        if (code == Nvtx.NVTX_ERR_INIT_LOAD_LIBRARY()) return "NVTX_ERR_INIT_LOAD_LIBRARY";
        if (code == Nvtx.NVTX_ERR_INIT_MISSING_LIBRARY_ENTRY_POINT())
            return "NVTX_ERR_INIT_MISSING_LIBRARY_ENTRY_POINT";
        if (code == Nvtx.NVTX_ERR_INIT_FAILED_LIBRARY_ENTRY_POINT()) return "NVTX_ERR_INIT_FAILED_LIBRARY_ENTRY_POINT";
        if (code == Nvtx.NVTX_ERR_NO_INJECTION_LIBRARY_AVAILABLE()) return "NVTX_ERR_NO_INJECTION_LIBRARY_AVAILABLE";
        return "NVTX_ERROR(" + code + ")";
    }
}
