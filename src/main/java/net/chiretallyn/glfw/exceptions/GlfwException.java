package net.chiretallyn.glfw.exceptions;

/**
 * Unchecked runtime exception thrown when GLFW native initialization or window/surface operations fail.
 */
public class GlfwException extends RuntimeException {

    public GlfwException(String message) {
        super(message);
    }

    public GlfwException(String message, Throwable cause) {
        super(message, cause);
    }
}
