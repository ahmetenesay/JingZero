package net.chiretallyn.ktx;

/**
 * net.chiretallyn.ktx native exception: TextureFormatUnsupportedException.
 */
public class TextureFormatUnsupportedException extends KtxException {

    private final int nativeErrorCode;

    public TextureFormatUnsupportedException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public TextureFormatUnsupportedException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public TextureFormatUnsupportedException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public TextureFormatUnsupportedException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}