package net.chiretallyn.vkl;

/**
 * net.chiretallyn.vkl native exception: VklGridException.
 */
public class VklGridException extends OpenVklException {

    private final int nativeErrorCode;

    public VklGridException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public VklGridException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public VklGridException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public VklGridException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}