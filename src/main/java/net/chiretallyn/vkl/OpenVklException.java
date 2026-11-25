package net.chiretallyn.vkl;

/**
 * Root native binding exception for net.chiretallyn.vkl.
 */
public class OpenVklException extends RuntimeException {

    private final int nativeErrorCode;

    public OpenVklException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public OpenVklException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public OpenVklException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public OpenVklException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}