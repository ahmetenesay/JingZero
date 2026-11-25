package net.chiretallyn.vkl.exceptions;

/** Specialized {@code vkl} exception {@code VolumeCreationException}. */
public class VolumeCreationException extends OpenVklException {
    public VolumeCreationException(String message) { super(0, "VolumeCreationException", message, null); }
    public VolumeCreationException(String message, Throwable cause) { super(0, "VolumeCreationException", message, cause); }
    public VolumeCreationException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public VolumeCreationException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}