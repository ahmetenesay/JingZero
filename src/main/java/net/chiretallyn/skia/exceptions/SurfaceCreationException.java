package net.chiretallyn.skia.exceptions;

/** Specialized {@code skia} exception {@code SurfaceCreationException}. */
public class SurfaceCreationException extends SkiaException {
    public SurfaceCreationException(String message) { super(0, "SurfaceCreationException", message, null); }
    public SurfaceCreationException(String message, Throwable cause) { super(0, "SurfaceCreationException", message, cause); }
    public SurfaceCreationException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SurfaceCreationException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}