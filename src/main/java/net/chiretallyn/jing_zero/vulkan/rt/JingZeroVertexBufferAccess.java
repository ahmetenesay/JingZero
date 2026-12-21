package net.chiretallyn.jing_zero.vulkan.rt;

/**
 * Duck-typing bridge implemented by {@code VertexBufferMixin} so {@code LevelRendererMixin}
 * can register every loaded 360-degree chunk section's pre-baked {@link VulkanBLAS}
 * (solid, cutout, translucent) directly into the hardware {@link VulkanTLAS} — even for
 * chunks outside the camera frustum (cave roofs above the player, mountains/trees behind the camera).
 */
public interface JingZeroVertexBufferAccess {
    VulkanBLAS jingZero$getChunkBlas();
    int jingZero$getBakedVertexCount();
    int jingZero$getBakedIndexCount();

    void jingZero$releaseChunkBlas();

    boolean jingZero$processDeferredGpuBuild(int expectedGeneration);
}
