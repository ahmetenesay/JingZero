package net.chiretallyn.embree;

/**
 * net.chiretallyn.embree native exception: EmbreeDeviceException.
 */
public class EmbreeDeviceException extends EmbreeException {

    private final int nativeErrorCode;

    public EmbreeDeviceException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public EmbreeDeviceException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public EmbreeDeviceException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public EmbreeDeviceException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}