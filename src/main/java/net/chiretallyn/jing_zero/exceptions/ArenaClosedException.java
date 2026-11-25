package net.chiretallyn.jing_zero.exceptions;

import java.lang.foreign.Arena;

/** Thrown when native FFM code accesses a closed or invalid {@link Arena}. */
public class ArenaClosedException extends JingZeroException {
    public ArenaClosedException(String message) { super("ffm", 0, "ARENA_CLOSED", message, null); }
    public ArenaClosedException(String message, Throwable cause) { super("ffm", 0, "ARENA_CLOSED", message, cause); }

    public static Arena requireAlive(Arena arena, String context) {
        if (arena == null) {
            throw new ArenaClosedException("Null Arena passed to " + context);
        }
        if (!arena.scope().isAlive()) {
            throw new ArenaClosedException("Arena scope already closed in " + context);
        }
        return arena;
    }
}