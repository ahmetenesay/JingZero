package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.memory.JZMemoryEngine;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * <h1>VulkanGlBridge</h1>
 * Off-heap holder and state coordinator for virtual OpenGL emulation under Pure Vulkan 1.4.
 * Dispenses atomic resource IDs and provides safe dummy direct buffers to Blaze3D callers.
 */
public final class VulkanGlBridge {

    private static final AtomicInteger ID_GENERATOR = new AtomicInteger(100);
    private static final ByteBuffer DUMMY_MAP_BUFFER = JZMemoryEngine.createDirectByteBuffer(65536);

    private VulkanGlBridge() {}

    public static int nextId() {
        return ID_GENERATOR.getAndIncrement();
    }

    public static ByteBuffer getDummyMapBuffer() {
        return DUMMY_MAP_BUFFER;
    }
}
