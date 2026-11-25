package net.chiretallyn.jing_zero.exceptions;

import java.lang.foreign.MemorySegment;
import java.util.Optional;

/** Thrown when a required native C/C++ symbol cannot be resolved via Panama {@code SymbolLookup}. */
public class SymbolLookupException extends JingZeroException {
    public SymbolLookupException(String message) { super("ffm", 0, "SYMBOL_NOT_FOUND", message, null); }
    public SymbolLookupException(String message, Throwable cause) { super("ffm", 0, "SYMBOL_NOT_FOUND", message, cause); }

    public static MemorySegment requirePresent(Optional<MemorySegment> lookup, String symbolName) {
        if (lookup == null || lookup.isEmpty() || lookup.get().equals(MemorySegment.NULL)) {
            throw new SymbolLookupException("Failed to resolve native symbol: " + symbolName);
        }
        return lookup.get();
    }
}