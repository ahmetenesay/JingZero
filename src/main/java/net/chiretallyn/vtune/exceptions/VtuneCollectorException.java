package net.chiretallyn.vtune.exceptions;

/**
 * Specialized {@code vtune} exception {@code VtuneCollectorException}.
 */
public class VtuneCollectorException extends VtuneException {
    public VtuneCollectorException(String message) {
        super(0, "VtuneCollectorException", message, null);
    }

    public VtuneCollectorException(String message, Throwable cause) {
        super(0, "VtuneCollectorException", message, cause);
    }

    public VtuneCollectorException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public VtuneCollectorException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
