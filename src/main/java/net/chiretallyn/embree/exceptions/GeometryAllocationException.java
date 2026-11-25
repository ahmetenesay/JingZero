package net.chiretallyn.embree.exceptions;

/** Specialized {@code embree} exception {@code GeometryAllocationException}. */
public class GeometryAllocationException extends EmbreeException {
    public GeometryAllocationException(String message) { super(0, "GeometryAllocationException", message, null); }
    public GeometryAllocationException(String message, Throwable cause) { super(0, "GeometryAllocationException", message, cause); }
    public GeometryAllocationException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public GeometryAllocationException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}