package net.chiretallyn.oidn;

/**
 * net.chiretallyn.oidn native exception: AuxBufferException.
 */
public class AuxBufferException extends OidnException {

    private final int nativeErrorCode;

    public AuxBufferException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public AuxBufferException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public AuxBufferException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public AuxBufferException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}