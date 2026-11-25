package net.chiretallyn.embree;

/**
 * net.chiretallyn.embree native exception: BvhBuildException.
 */
public class BvhBuildException extends EmbreeException {

    private final int nativeErrorCode;

    public BvhBuildException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public BvhBuildException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public BvhBuildException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public BvhBuildException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}