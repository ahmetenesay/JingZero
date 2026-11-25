package net.chiretallyn.oidn;

/**
 * net.chiretallyn.oidn native exception: DenoiserFilterException.
 */
public class DenoiserFilterException extends OidnException {

    private final int nativeErrorCode;

    public DenoiserFilterException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DenoiserFilterException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DenoiserFilterException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DenoiserFilterException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}