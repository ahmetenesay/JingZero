package net.chiretallyn.oidn.exceptions;

/** Specialized {@code oidn} exception {@code AlbedoNormalMismatchException}. */
public class AlbedoNormalMismatchException extends OidnException {
    public AlbedoNormalMismatchException(String message) { super(0, "AlbedoNormalMismatchException", message, null); }
    public AlbedoNormalMismatchException(String message, Throwable cause) { super(0, "AlbedoNormalMismatchException", message, cause); }
    public AlbedoNormalMismatchException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public AlbedoNormalMismatchException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}