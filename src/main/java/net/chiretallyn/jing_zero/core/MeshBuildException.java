package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: MeshBuildException.
 */
public class MeshBuildException extends RuntimeException {

    private final int nativeErrorCode;

    public MeshBuildException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public MeshBuildException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public MeshBuildException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public MeshBuildException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}