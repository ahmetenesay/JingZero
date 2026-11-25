package net.chiretallyn.jing_zero;

/**
 * JingZero FFM / Engine exception: ArenaClosedException.
 */
public class ArenaClosedException extends JingZeroException {

    private final int nativeErrorCode;

    public ArenaClosedException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ArenaClosedException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ArenaClosedException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ArenaClosedException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}