package net.chiretallyn.jing_zero.api.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Modding API / Core boundary exception {@code SerializationException}. */
public class SerializationException extends JingZeroException {
    public SerializationException(String message) { super("jing_zero_api", 0, "SerializationException", message, null); }
    public SerializationException(String message, Throwable cause) { super("jing_zero_api", 0, "SerializationException", message, cause); }
    public SerializationException(int code, String message) { super("jing_zero_api", code, "SerializationException", message, null); }
}