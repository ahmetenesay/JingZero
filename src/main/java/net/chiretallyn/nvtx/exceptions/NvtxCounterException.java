package net.chiretallyn.nvtx.exceptions;

/**
 * Specialized {@code nvtx} exception {@code NvtxCounterException}.
 */
public class NvtxCounterException extends NvtxException {
    public NvtxCounterException(String message) {
        super(0, "NvtxCounterException", message, null);
    }

    public NvtxCounterException(String message, Throwable cause) {
        super(0, "NvtxCounterException", message, cause);
    }

    public NvtxCounterException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public NvtxCounterException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
