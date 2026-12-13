package net.chiretallyn.sdl.exceptions;

/**
 * Base runtime exception for SDL3 native binding errors.
 */
public class SdlException extends RuntimeException {
    public SdlException(String message) {
        super(message);
    }

    public SdlException(String message, Throwable cause) {
        super(message, cause);
    }
}
