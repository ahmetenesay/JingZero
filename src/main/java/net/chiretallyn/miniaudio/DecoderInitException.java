package net.chiretallyn.miniaudio;

/**
 * net.chiretallyn.miniaudio native exception: DecoderInitException.
 */
public class DecoderInitException extends MiniaudioException {

    private final int nativeErrorCode;

    public DecoderInitException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DecoderInitException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DecoderInitException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DecoderInitException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}