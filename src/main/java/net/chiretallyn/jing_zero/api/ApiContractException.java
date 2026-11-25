package net.chiretallyn.jing_zero.api;

/**
 * JingZero core/API boundary exception: ApiContractException.
 */
public class ApiContractException extends RuntimeException {

    private final int nativeErrorCode;

    public ApiContractException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ApiContractException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ApiContractException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ApiContractException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}