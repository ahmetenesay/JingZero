package net.chiretallyn.miniaudio.exceptions;

/** Specialized {@code miniaudio} exception {@code AudioDeviceException}. */
public class AudioDeviceException extends MiniaudioException {
    public AudioDeviceException(String message) { super(0, "AudioDeviceException", message, null); }
    public AudioDeviceException(String message, Throwable cause) { super(0, "AudioDeviceException", message, cause); }
    public AudioDeviceException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public AudioDeviceException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}