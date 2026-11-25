package net.chiretallyn.skia.exceptions;

/** Specialized {@code skia} exception {@code PaintStateException}. */
public class PaintStateException extends SkiaException {
    public PaintStateException(String message) { super(0, "PaintStateException", message, null); }
    public PaintStateException(String message, Throwable cause) { super(0, "PaintStateException", message, cause); }
    public PaintStateException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public PaintStateException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}