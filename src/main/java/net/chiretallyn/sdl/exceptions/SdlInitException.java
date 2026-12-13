package net.chiretallyn.sdl.exceptions;

/**
 * Thrown when SDL3 subsystem initialization fails.
 */
public class SdlInitException extends SdlException {
    public SdlInitException(String message) {
        super(message);
    }

    public SdlInitException(String message, Throwable cause) {
        super(message, cause);
    }
}
