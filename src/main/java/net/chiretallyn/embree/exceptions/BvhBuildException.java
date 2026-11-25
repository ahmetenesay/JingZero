package net.chiretallyn.embree.exceptions;

/** Specialized {@code embree} exception {@code BvhBuildException}. */
public class BvhBuildException extends EmbreeException {
    public BvhBuildException(String message) { super(0, "BvhBuildException", message, null); }
    public BvhBuildException(String message, Throwable cause) { super(0, "BvhBuildException", message, cause); }
    public BvhBuildException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public BvhBuildException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}