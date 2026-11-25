package net.chiretallyn.oidn;

/**
 * net.chiretallyn.oidn native exception: OidnDeviceException.
 */
public class OidnDeviceException extends OidnException {

    private final int nativeErrorCode;

    public OidnDeviceException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public OidnDeviceException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public OidnDeviceException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public OidnDeviceException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}