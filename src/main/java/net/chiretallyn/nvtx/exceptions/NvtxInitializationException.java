package net.chiretallyn.nvtx.exceptions;

/**
 * Specialized {@code nvtx} exception {@code NvtxInitializationException}.
 */
public class NvtxInitializationException extends NvtxException {
    public NvtxInitializationException(String message) {
        super(0, "NvtxInitializationException", message, null);
    }

    public NvtxInitializationException(String message, Throwable cause) {
        super(0, "NvtxInitializationException", message, cause);
    }

    public NvtxInitializationException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public NvtxInitializationException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
