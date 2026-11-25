package net.chiretallyn.skia.exceptions;

/** Specialized {@code skia} exception {@code SkiaFlushException}. */
public class SkiaFlushException extends SkiaException {
    public SkiaFlushException(String message) { super(0, "SkiaFlushException", message, null); }
    public SkiaFlushException(String message, Throwable cause) { super(0, "SkiaFlushException", message, cause); }
    public SkiaFlushException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SkiaFlushException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}