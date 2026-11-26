package net.chiretallyn.vtune.exceptions;

/**
 * Specialized {@code vtune} exception {@code VtuneTaskException}.
 */
public class VtuneTaskException extends VtuneException {
    public VtuneTaskException(String message) {
        super(0, "VtuneTaskException", message, null);
    }

    public VtuneTaskException(String message, Throwable cause) {
        super(0, "VtuneTaskException", message, cause);
    }

    public VtuneTaskException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public VtuneTaskException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
