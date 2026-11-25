package net.chiretallyn.jing_zero.exceptions;

import java.lang.foreign.MemorySegment;

/** Thrown when a native {@link MemorySegment} access exceeds its byte bounds or is NULL. */
public class SegmentBoundsException extends JingZeroException {
    public SegmentBoundsException(String message) { super("ffm", 0, "SEGMENT_BOUNDS", message, null); }
    public SegmentBoundsException(String message, Throwable cause) { super("ffm", 0, "SEGMENT_BOUNDS", message, cause); }

    public static MemorySegment requireBounds(MemorySegment seg, long offset, long length, String context) {
        if (seg == null || seg.equals(MemorySegment.NULL)) {
            throw new SegmentBoundsException("NULL MemorySegment in " + context);
        }
        if (offset < 0L || length < 0L || offset > seg.byteSize() || length > seg.byteSize() - offset) {
            throw new SegmentBoundsException("Out-of-bounds access [" + offset + ".." + (offset + length)
                    + ") on segment of size " + seg.byteSize() + " in " + context);
        }
        return seg;
    }
}