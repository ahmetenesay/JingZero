package net.chiretallyn.jing_zero.exceptions;

/** Thrown when operating on an already destroyed/closed GPU or native resource. */
public class ResourceDisposedException extends JingZeroException {
    public ResourceDisposedException(String message) { super("ffm", 0, "RESOURCE_DISPOSED", message, null); }
    public ResourceDisposedException(String message, Throwable cause) { super("ffm", 0, "RESOURCE_DISPOSED", message, cause); }

    public static void requireNotDisposed(boolean disposed, String resourceName) {
        if (disposed) {
            throw new ResourceDisposedException("Resource has already been disposed: " + resourceName);
        }
    }
}