package net.chiretallyn.vtune.exceptions;

/**
 * Specialized {@code vtune} exception {@code VtuneDomainException}.
 */
public class VtuneDomainException extends VtuneException {
    public VtuneDomainException(String message) {
        super(0, "VtuneDomainException", message, null);
    }

    public VtuneDomainException(String message, Throwable cause) {
        super(0, "VtuneDomainException", message, cause);
    }

    public VtuneDomainException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public VtuneDomainException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
