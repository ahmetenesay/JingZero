package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code SwapchainOutOfDateException}. */
public class SwapchainOutOfDateException extends JingZeroException {
    public SwapchainOutOfDateException(String message) { super("jing_zero_core", 0, "SwapchainOutOfDateException", message, null); }
    public SwapchainOutOfDateException(String message, Throwable cause) { super("jing_zero_core", 0, "SwapchainOutOfDateException", message, cause); }
    public SwapchainOutOfDateException(int code, String message) { super("jing_zero_core", code, "SwapchainOutOfDateException", message, null); }
    public SwapchainOutOfDateException(int code, String message, Throwable cause) { super("jing_zero_core", code, "SwapchainOutOfDateException", message, cause); }
}