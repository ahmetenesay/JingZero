package net.chiretallyn.sdl.exceptions;

/**
 * Thrown when an SDL3 gamepad, joystick, wheel, or HID device operation fails.
 */
public class SdlDeviceException extends SdlException {
    public SdlDeviceException(String message) {
        super(message);
    }

    public SdlDeviceException(String message, Throwable cause) {
        super(message, cause);
    }
}
