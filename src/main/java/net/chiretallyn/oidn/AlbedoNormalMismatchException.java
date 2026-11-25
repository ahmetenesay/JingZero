package net.chiretallyn.oidn;

/**
 * net.chiretallyn.oidn native exception: AlbedoNormalMismatchException.
 */
public class AlbedoNormalMismatchException extends OidnException {

    private final int nativeErrorCode;

    public AlbedoNormalMismatchException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public AlbedoNormalMismatchException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public AlbedoNormalMismatchException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public AlbedoNormalMismatchException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}