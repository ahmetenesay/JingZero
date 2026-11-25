package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code ChunkStorageException}. */
public class ChunkStorageException extends JingZeroException {
    public ChunkStorageException(String message) { super("jing_zero_core", 0, "ChunkStorageException", message, null); }
    public ChunkStorageException(String message, Throwable cause) { super("jing_zero_core", 0, "ChunkStorageException", message, cause); }
    public ChunkStorageException(int code, String message) { super("jing_zero_core", code, "ChunkStorageException", message, null); }
    public ChunkStorageException(int code, String message, Throwable cause) { super("jing_zero_core", code, "ChunkStorageException", message, cause); }
}