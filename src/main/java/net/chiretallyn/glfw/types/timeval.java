// Fixed Winsock timeval struct (resolved Windows case-insensitive overwrite by TIMEVAL)

package net.chiretallyn.glfw.types;

import net.chiretallyn.glfw.*;
import net.chiretallyn.glfw.callbacks.*;
import net.chiretallyn.glfw.types.*;

import java.lang.foreign.*;

public class timeval {

    private static final GroupLayout $LAYOUT = MemoryLayout.structLayout(
            GLFW.C_LONG.withName("tv_sec"),
            GLFW.C_LONG.withName("tv_usec")
    ).withName("timeval");

    timeval() {
    }

    public static final GroupLayout layout() {
        return $LAYOUT;
    }

    public static MemorySegment allocate(SegmentAllocator allocator) {
        return allocator.allocate(layout());
    }

    public static MemorySegment allocateArray(long elementCount, SegmentAllocator allocator) {
        return allocator.allocate(MemoryLayout.sequenceLayout(elementCount, layout()));
    }
}
