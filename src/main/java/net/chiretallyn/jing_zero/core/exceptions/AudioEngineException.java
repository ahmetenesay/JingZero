package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code AudioEngineException}. */
public class AudioEngineException extends JingZeroException {
    public AudioEngineException(String message) { super("jing_zero_core", 0, "AudioEngineException", message, null); }
    public AudioEngineException(String message, Throwable cause) { super("jing_zero_core", 0, "AudioEngineException", message, cause); }
    public AudioEngineException(int code, String message) { super("jing_zero_core", code, "AudioEngineException", message, null); }
    public AudioEngineException(int code, String message, Throwable cause) { super("jing_zero_core", code, "AudioEngineException", message, cause); }
}