// Fixed Winsock in_addr struct (resolved Windows case-insensitive overwrite by IN_ADDR)

package net.chiretallyn.glfw.types;

import net.chiretallyn.glfw.*;
import net.chiretallyn.glfw.callbacks.*;
import net.chiretallyn.glfw.types.*;

import java.lang.foreign.*;

public class in_addr {

    private static final GroupLayout $LAYOUT = MemoryLayout.structLayout(
            MemoryLayout.unionLayout(
                    MemoryLayout.structLayout(
                            GLFW.C_CHAR.withName("s_b1"),
                            GLFW.C_CHAR.withName("s_b2"),
                            GLFW.C_CHAR.withName("s_b3"),
                            GLFW.C_CHAR.withName("s_b4")
                    ).withName("S_un_b"),
                    MemoryLayout.structLayout(
                            GLFW.C_SHORT.withName("s_w1"),
                            GLFW.C_SHORT.withName("s_w2")
                    ).withName("S_un_w"),
                    GLFW.C_INT.withName("S_addr")
            ).withName("S_un")
    ).withName("in_addr");

    in_addr() {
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
