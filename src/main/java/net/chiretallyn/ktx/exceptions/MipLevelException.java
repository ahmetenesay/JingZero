package net.chiretallyn.ktx.exceptions;

/** Specialized {@code ktx} exception {@code MipLevelException}. */
public class MipLevelException extends KtxException {
    public MipLevelException(String message) { super(0, "MipLevelException", message, null); }
    public MipLevelException(String message, Throwable cause) { super(0, "MipLevelException", message, cause); }
    public MipLevelException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public MipLevelException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}