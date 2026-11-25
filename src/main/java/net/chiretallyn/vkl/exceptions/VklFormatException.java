package net.chiretallyn.vkl.exceptions;

/** Specialized {@code vkl} exception {@code VklFormatException}. */
public class VklFormatException extends OpenVklException {
    public VklFormatException(String message) { super(0, "VklFormatException", message, null); }
    public VklFormatException(String message, Throwable cause) { super(0, "VklFormatException", message, cause); }
    public VklFormatException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public VklFormatException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}