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
    private static volatile ByteBuffer mapBuffer = JZMemoryEngine.createDirectByteBuffer(32 * 1024 * 1024); // 32MB direct

    private VulkanGlBridge() {}

    public static int nextId() {
        return ID_GENERATOR.getAndIncrement();
    }

    public static synchronized ByteBuffer getDummyMapBuffer() {
        if (mapBuffer == null) {
            mapBuffer = JZMemoryEngine.createDirectByteBuffer(32 * 1024 * 1024);
        }
        mapBuffer.clear();
        return mapBuffer;
    }
}
