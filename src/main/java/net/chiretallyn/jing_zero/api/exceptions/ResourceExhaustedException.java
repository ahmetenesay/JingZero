package net.chiretallyn.jing_zero.api.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Modding API / Core boundary exception {@code ResourceExhaustedException}. */
public class ResourceExhaustedException extends JingZeroException {
    public ResourceExhaustedException(String message) { super("jing_zero_api", 0, "ResourceExhaustedException", message, null); }
    public ResourceExhaustedException(String message, Throwable cause) { super("jing_zero_api", 0, "ResourceExhaustedException", message, cause); }
    public ResourceExhaustedException(int code, String message) { super("jing_zero_api", code, "ResourceExhaustedException", message, null); }
}