package net.chiretallyn.dlss.exceptions;

/** Specialized {@code dlss} exception {@code MotionVectorInvalidException}. */
public class MotionVectorInvalidException extends DlssException {
    public MotionVectorInvalidException(String message) { super(0, "MotionVectorInvalidException", message, null); }
    public MotionVectorInvalidException(String message, Throwable cause) { super(0, "MotionVectorInvalidException", message, cause); }
    public MotionVectorInvalidException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public MotionVectorInvalidException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}