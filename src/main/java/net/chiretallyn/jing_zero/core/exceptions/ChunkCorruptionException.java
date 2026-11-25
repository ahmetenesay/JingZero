package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code ChunkCorruptionException}. */
public class ChunkCorruptionException extends JingZeroException {
    public ChunkCorruptionException(String message) { super("jing_zero_core", 0, "ChunkCorruptionException", message, null); }
    public ChunkCorruptionException(String message, Throwable cause) { super("jing_zero_core", 0, "ChunkCorruptionException", message, cause); }
    public ChunkCorruptionException(int code, String message) { super("jing_zero_core", code, "ChunkCorruptionException", message, null); }
    public ChunkCorruptionException(int code, String message, Throwable cause) { super("jing_zero_core", code, "ChunkCorruptionException", message, cause); }
}