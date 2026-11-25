package net.chiretallyn.embree;

/**
 * net.chiretallyn.embree native exception: RayPacketException.
 */
public class RayPacketException extends EmbreeException {

    private final int nativeErrorCode;

    public RayPacketException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public RayPacketException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public RayPacketException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public RayPacketException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}