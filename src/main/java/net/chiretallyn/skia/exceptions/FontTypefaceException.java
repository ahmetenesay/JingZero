package net.chiretallyn.skia.exceptions;

/** Specialized {@code skia} exception {@code FontTypefaceException}. */
public class FontTypefaceException extends SkiaException {
    public FontTypefaceException(String message) { super(0, "FontTypefaceException", message, null); }
    public FontTypefaceException(String message, Throwable cause) { super(0, "FontTypefaceException", message, cause); }
    public FontTypefaceException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public FontTypefaceException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}