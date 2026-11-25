package net.chiretallyn.oidn;

/**
 * net.chiretallyn.oidn native exception: DenoiserExecutionException.
 */
public class DenoiserExecutionException extends OidnException {

    private final int nativeErrorCode;

    public DenoiserExecutionException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DenoiserExecutionException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DenoiserExecutionException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DenoiserExecutionException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}