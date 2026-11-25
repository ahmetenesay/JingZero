package net.chiretallyn.ktx.exceptions;

/** Specialized {@code ktx} exception {@code KtxHeaderException}. */
public class KtxHeaderException extends KtxException {
    public KtxHeaderException(String message) { super(0, "KtxHeaderException", message, null); }
    public KtxHeaderException(String message, Throwable cause) { super(0, "KtxHeaderException", message, cause); }
    public KtxHeaderException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public KtxHeaderException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}