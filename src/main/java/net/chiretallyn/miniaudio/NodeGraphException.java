package net.chiretallyn.miniaudio;

/**
 * net.chiretallyn.miniaudio native exception: NodeGraphException.
 */
public class NodeGraphException extends MiniaudioException {

    private final int nativeErrorCode;

    public NodeGraphException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public NodeGraphException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public NodeGraphException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public NodeGraphException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}