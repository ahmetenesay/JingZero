package net.chiretallyn.vtune.exceptions;

/**
 * Specialized {@code vtune} exception {@code VtuneJitNotifyException}.
 */
public class VtuneJitNotifyException extends VtuneException {
    public VtuneJitNotifyException(String message) {
        super(0, "VtuneJitNotifyException", message, null);
    }

    public VtuneJitNotifyException(String message, Throwable cause) {
        super(0, "VtuneJitNotifyException", message, cause);
    }

    public VtuneJitNotifyException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public VtuneJitNotifyException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
