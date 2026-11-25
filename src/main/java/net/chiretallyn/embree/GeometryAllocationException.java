package net.chiretallyn.embree;

/**
 * net.chiretallyn.embree native exception: GeometryAllocationException.
 */
public class GeometryAllocationException extends EmbreeException {

    private final int nativeErrorCode;

    public GeometryAllocationException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public GeometryAllocationException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public GeometryAllocationException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public GeometryAllocationException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}