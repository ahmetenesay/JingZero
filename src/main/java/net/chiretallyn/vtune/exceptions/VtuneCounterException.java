package net.chiretallyn.vtune.exceptions;

/**
 * Specialized {@code vtune} exception {@code VtuneCounterException}.
 */
public class VtuneCounterException extends VtuneException {
    public VtuneCounterException(String message) {
        super(0, "VtuneCounterException", message, null);
    }

    public VtuneCounterException(String message, Throwable cause) {
        super(0, "VtuneCounterException", message, cause);
    }

    public VtuneCounterException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public VtuneCounterException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
