package net.chiretallyn.ktx.exceptions;

/** Specialized {@code ktx} exception {@code TextureFormatUnsupportedException}. */
public class TextureFormatUnsupportedException extends KtxException {
    public TextureFormatUnsupportedException(String message) { super(0, "TextureFormatUnsupportedException", message, null); }
    public TextureFormatUnsupportedException(String message, Throwable cause) { super(0, "TextureFormatUnsupportedException", message, cause); }
    public TextureFormatUnsupportedException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public TextureFormatUnsupportedException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}