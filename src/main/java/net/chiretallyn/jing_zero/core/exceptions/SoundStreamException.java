package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code SoundStreamException}. */
public class SoundStreamException extends JingZeroException {
    public SoundStreamException(String message) { super("jing_zero_core", 0, "SoundStreamException", message, null); }
    public SoundStreamException(String message, Throwable cause) { super("jing_zero_core", 0, "SoundStreamException", message, cause); }
    public SoundStreamException(int code, String message) { super("jing_zero_core", code, "SoundStreamException", message, null); }
    public SoundStreamException(int code, String message, Throwable cause) { super("jing_zero_core", code, "SoundStreamException", message, cause); }
}