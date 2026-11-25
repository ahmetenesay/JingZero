package net.chiretallyn.vkl;

/**
 * net.chiretallyn.vkl native exception: VolumeCreationException.
 */
public class VolumeCreationException extends OpenVklException {

    private final int nativeErrorCode;

    public VolumeCreationException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public VolumeCreationException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public VolumeCreationException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public VolumeCreationException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}