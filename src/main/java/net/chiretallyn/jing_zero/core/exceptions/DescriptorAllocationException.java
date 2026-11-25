package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code DescriptorAllocationException}. */
public class DescriptorAllocationException extends JingZeroException {
    public DescriptorAllocationException(String message) { super("jing_zero_core", 0, "DescriptorAllocationException", message, null); }
    public DescriptorAllocationException(String message, Throwable cause) { super("jing_zero_core", 0, "DescriptorAllocationException", message, cause); }
    public DescriptorAllocationException(int code, String message) { super("jing_zero_core", code, "DescriptorAllocationException", message, null); }
    public DescriptorAllocationException(int code, String message, Throwable cause) { super("jing_zero_core", code, "DescriptorAllocationException", message, cause); }
}