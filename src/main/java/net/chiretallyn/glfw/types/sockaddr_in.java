// Fixed Winsock sockaddr_in struct (resolved Windows case-insensitive overwrite by SOCKADDR_IN)

package net.chiretallyn.glfw.types;

import net.chiretallyn.glfw.*;
import net.chiretallyn.glfw.callbacks.*;
import net.chiretallyn.glfw.types.*;

import java.lang.foreign.*;

public class sockaddr_in {

    private static final GroupLayout $LAYOUT = MemoryLayout.structLayout(
            GLFW.C_SHORT.withName("sin_family"),
            GLFW.C_SHORT.withName("sin_port"),
            in_addr.layout().withName("sin_addr"),
            MemoryLayout.sequenceLayout(8, GLFW.C_CHAR).withName("sin_zero")
    ).withName("sockaddr_in");

    sockaddr_in() {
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
