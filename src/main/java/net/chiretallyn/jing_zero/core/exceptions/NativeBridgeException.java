package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code NativeBridgeException}. */
public class NativeBridgeException extends JingZeroException {
    public NativeBridgeException(String message) { super("jing_zero_core", 0, "NativeBridgeException", message, null); }
    public NativeBridgeException(String message, Throwable cause) { super("jing_zero_core", 0, "NativeBridgeException", message, cause); }
    public NativeBridgeException(int code, String message) { super("jing_zero_core", code, "NativeBridgeException", message, null); }
    public NativeBridgeException(int code, String message, Throwable cause) { super("jing_zero_core", code, "NativeBridgeException", message, cause); }
}