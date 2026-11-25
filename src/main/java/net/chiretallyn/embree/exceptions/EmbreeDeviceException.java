package net.chiretallyn.embree.exceptions;

/** Specialized {@code embree} exception {@code EmbreeDeviceException}. */
public class EmbreeDeviceException extends EmbreeException {
    public EmbreeDeviceException(String message) { super(0, "EmbreeDeviceException", message, null); }
    public EmbreeDeviceException(String message, Throwable cause) { super(0, "EmbreeDeviceException", message, cause); }
    public EmbreeDeviceException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public EmbreeDeviceException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}