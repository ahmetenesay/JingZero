package net.chiretallyn.jing_zero;

/**
 * JingZero FFM / Engine exception: PipelineStageException.
 */
public class PipelineStageException extends JingZeroException {

    private final int nativeErrorCode;

    public PipelineStageException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public PipelineStageException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public PipelineStageException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public PipelineStageException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}