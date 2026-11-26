package net.chiretallyn.nvtx.exceptions;

/**
 * Specialized {@code nvtx} exception {@code NvtxDomainException}.
 */
public class NvtxDomainException extends NvtxException {
    public NvtxDomainException(String message) {
        super(0, "NvtxDomainException", message, null);
    }

    public NvtxDomainException(String message, Throwable cause) {
        super(0, "NvtxDomainException", message, cause);
    }

    public NvtxDomainException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public NvtxDomainException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
