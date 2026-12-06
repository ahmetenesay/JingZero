// Fixed Winsock linger struct (resolved Windows case-insensitive overwrite by LINGER)

package net.chiretallyn.glfw.types;

import net.chiretallyn.glfw.*;
import net.chiretallyn.glfw.callbacks.*;
import net.chiretallyn.glfw.types.*;

import java.lang.foreign.*;

public class linger {

    private static final GroupLayout $LAYOUT = MemoryLayout.structLayout(
            GLFW.C_SHORT.withName("l_onoff"),
            GLFW.C_SHORT.withName("l_linger")
    ).withName("linger");

    linger() {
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
