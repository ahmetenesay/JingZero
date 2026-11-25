package net.chiretallyn.skia.exceptions;

/** Specialized {@code skia} exception {@code PathConstructionException}. */
public class PathConstructionException extends SkiaException {
    public PathConstructionException(String message) { super(0, "PathConstructionException", message, null); }
    public PathConstructionException(String message, Throwable cause) { super(0, "PathConstructionException", message, cause); }
    public PathConstructionException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public PathConstructionException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}