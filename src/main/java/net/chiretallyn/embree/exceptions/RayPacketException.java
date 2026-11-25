package net.chiretallyn.embree.exceptions;

/** Specialized {@code embree} exception {@code RayPacketException}. */
public class RayPacketException extends EmbreeException {
    public RayPacketException(String message) { super(0, "RayPacketException", message, null); }
    public RayPacketException(String message, Throwable cause) { super(0, "RayPacketException", message, cause); }
    public RayPacketException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public RayPacketException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}