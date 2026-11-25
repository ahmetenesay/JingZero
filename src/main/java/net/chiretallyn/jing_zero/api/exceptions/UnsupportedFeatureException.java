package net.chiretallyn.jing_zero.api.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Modding API / Core boundary exception {@code UnsupportedFeatureException}. */
public class UnsupportedFeatureException extends JingZeroException {
    public UnsupportedFeatureException(String message) { super("jing_zero_api", 0, "UnsupportedFeatureException", message, null); }
    public UnsupportedFeatureException(String message, Throwable cause) { super("jing_zero_api", 0, "UnsupportedFeatureException", message, cause); }
    public UnsupportedFeatureException(int code, String message) { super("jing_zero_api", code, "UnsupportedFeatureException", message, null); }
}