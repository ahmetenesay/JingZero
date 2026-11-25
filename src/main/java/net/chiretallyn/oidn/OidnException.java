package net.chiretallyn.oidn;

/**
 * Root native binding exception for net.chiretallyn.oidn.
 */
public class OidnException extends RuntimeException {

    private final int nativeErrorCode;

    public OidnException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public OidnException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public OidnException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public OidnException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}