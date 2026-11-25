package net.chiretallyn.miniaudio.exceptions;

/** Specialized {@code miniaudio} exception {@code NodeGraphException}. */
public class NodeGraphException extends MiniaudioException {
    public NodeGraphException(String message) { super(0, "NodeGraphException", message, null); }
    public NodeGraphException(String message, Throwable cause) { super(0, "NodeGraphException", message, cause); }
    public NodeGraphException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public NodeGraphException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}