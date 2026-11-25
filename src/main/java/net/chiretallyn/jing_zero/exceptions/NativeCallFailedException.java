package net.chiretallyn.jing_zero.exceptions;

/** Thrown when a Panama FFM downcall returns a non-zero failure status. */
public class NativeCallFailedException extends JingZeroException {
    public NativeCallFailedException(String message) { super("ffm", 0, "NATIVE_CALL_FAILED", message, null); }
    public NativeCallFailedException(String message, Throwable cause) { super("ffm", 0, "NATIVE_CALL_FAILED", message, cause); }
    public NativeCallFailedException(int nativeCode, String message) { super("ffm", nativeCode, "NATIVE_CALL_FAILED", message, null); }
    public NativeCallFailedException(int nativeCode, String message, Throwable cause) { super("ffm", nativeCode, "NATIVE_CALL_FAILED", message, cause); }
}