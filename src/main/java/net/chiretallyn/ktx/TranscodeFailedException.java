package net.chiretallyn.ktx;

/**
 * net.chiretallyn.ktx native exception: TranscodeFailedException.
 */
public class TranscodeFailedException extends KtxException {

    private final int nativeErrorCode;

    public TranscodeFailedException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public TranscodeFailedException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public TranscodeFailedException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public TranscodeFailedException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}