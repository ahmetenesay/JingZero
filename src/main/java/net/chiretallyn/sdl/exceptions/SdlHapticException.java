package net.chiretallyn.sdl.exceptions;

/**
 * Thrown when an SDL3 haptic / force-feedback operation fails.
 */
public class SdlHapticException extends SdlException {
    public SdlHapticException(String message) {
        super(message);
    }

    public SdlHapticException(String message, Throwable cause) {
        super(message, cause);
    }
}
