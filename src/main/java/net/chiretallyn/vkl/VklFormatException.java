package net.chiretallyn.vkl;

/**
 * net.chiretallyn.vkl native exception: VklFormatException.
 */
public class VklFormatException extends OpenVklException {

    private final int nativeErrorCode;

    public VklFormatException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public VklFormatException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public VklFormatException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public VklFormatException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}