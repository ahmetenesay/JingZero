package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: ChunkStorageException.
 */
public class ChunkStorageException extends RuntimeException {

    private final int nativeErrorCode;

    public ChunkStorageException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ChunkStorageException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ChunkStorageException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ChunkStorageException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}