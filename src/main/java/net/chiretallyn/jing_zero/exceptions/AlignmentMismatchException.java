package net.chiretallyn.jing_zero.exceptions;

import java.lang.foreign.MemorySegment;

/** Thrown when a native pointer/segment violates required power-of-two byte alignment. */
public class AlignmentMismatchException extends JingZeroException {
    public AlignmentMismatchException(String message) { super("ffm", 0, "ALIGNMENT_MISMATCH", message, null); }
    public AlignmentMismatchException(String message, Throwable cause) { super("ffm", 0, "ALIGNMENT_MISMATCH", message, cause); }

    public static MemorySegment requireAligned(MemorySegment seg, long alignment, String context) {
        if (seg == null || seg.equals(MemorySegment.NULL)) {
            throw new AlignmentMismatchException("NULL segment cannot satisfy alignment " + alignment + " in " + context);
        }
        if (alignment <= 0L || (alignment & (alignment - 1L)) != 0L) {
            throw new AlignmentMismatchException("Invalid non-power-of-two alignment " + alignment + " in " + context);
        }
        long addr = seg.address();
        if ((addr & (alignment - 1L)) != 0L) {
            throw new AlignmentMismatchException(String.format(
                    "Address 0x%X is not %d-byte aligned in %s", addr, alignment, context));
        }
        return seg;
    }
}