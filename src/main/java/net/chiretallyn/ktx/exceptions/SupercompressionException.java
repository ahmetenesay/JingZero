package net.chiretallyn.ktx.exceptions;

/** Specialized {@code ktx} exception {@code SupercompressionException}. */
public class SupercompressionException extends KtxException {
    public SupercompressionException(String message) { super(0, "SupercompressionException", message, null); }
    public SupercompressionException(String message, Throwable cause) { super(0, "SupercompressionException", message, cause); }
    public SupercompressionException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SupercompressionException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}