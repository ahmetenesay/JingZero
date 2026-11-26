package net.chiretallyn.nvtx.exceptions;

/**
 * Specialized {@code nvtx} exception {@code NvtxPayloadException}.
 */
public class NvtxPayloadException extends NvtxException {
    public NvtxPayloadException(String message) {
        super(0, "NvtxPayloadException", message, null);
    }

    public NvtxPayloadException(String message, Throwable cause) {
        super(0, "NvtxPayloadException", message, cause);
    }

    public NvtxPayloadException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public NvtxPayloadException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
