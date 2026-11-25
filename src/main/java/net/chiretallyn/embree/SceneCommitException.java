package net.chiretallyn.embree;

/**
 * net.chiretallyn.embree native exception: SceneCommitException.
 */
public class SceneCommitException extends EmbreeException {

    private final int nativeErrorCode;

    public SceneCommitException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SceneCommitException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SceneCommitException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SceneCommitException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}