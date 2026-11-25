package net.chiretallyn.miniaudio;

/**
 * net.chiretallyn.miniaudio native exception: AudioDeviceException.
 */
public class AudioDeviceException extends MiniaudioException {

    private final int nativeErrorCode;

    public AudioDeviceException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public AudioDeviceException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public AudioDeviceException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public AudioDeviceException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}