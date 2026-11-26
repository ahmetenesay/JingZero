package net.chiretallyn.nvtx.exceptions;

/**
 * Specialized {@code nvtx} exception {@code NvtxRangeException}.
 */
public class NvtxRangeException extends NvtxException {
    public NvtxRangeException(String message) {
        super(0, "NvtxRangeException", message, null);
    }

    public NvtxRangeException(String message, Throwable cause) {
        super(0, "NvtxRangeException", message, cause);
    }

    public NvtxRangeException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public NvtxRangeException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
