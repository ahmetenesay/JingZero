package net.chiretallyn.jing_zero.exceptions;

/** Thrown when the current OS/CPU/GPU architecture lacks required native support. */
public class UnsupportedPlatformException extends JingZeroException {
    public UnsupportedPlatformException(String message) { super("ffm", 0, "UNSUPPORTED_PLATFORM", message, null); }
    public UnsupportedPlatformException(String message, Throwable cause) { super("ffm", 0, "UNSUPPORTED_PLATFORM", message, cause); }
    public UnsupportedPlatformException(int nativeCode, String message) { super("ffm", nativeCode, "UNSUPPORTED_PLATFORM", message, null); }
    public UnsupportedPlatformException(int nativeCode, String message, Throwable cause) { super("ffm", nativeCode, "UNSUPPORTED_PLATFORM", message, cause); }
}