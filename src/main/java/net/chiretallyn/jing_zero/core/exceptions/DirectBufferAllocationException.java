package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code DirectBufferAllocationException}. */
public class DirectBufferAllocationException extends JingZeroException {
    public DirectBufferAllocationException(String message) { super("jing_zero_core", 0, "DirectBufferAllocationException", message, null); }
    public DirectBufferAllocationException(String message, Throwable cause) { super("jing_zero_core", 0, "DirectBufferAllocationException", message, cause); }
    public DirectBufferAllocationException(int code, String message) { super("jing_zero_core", code, "DirectBufferAllocationException", message, null); }
    public DirectBufferAllocationException(int code, String message, Throwable cause) { super("jing_zero_core", code, "DirectBufferAllocationException", message, cause); }
}