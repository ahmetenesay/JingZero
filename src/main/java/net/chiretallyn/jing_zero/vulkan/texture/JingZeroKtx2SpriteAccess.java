package net.chiretallyn.jing_zero.vulkan.texture;

/**
 * Direct Minesharp KTX2 PBR extension contract injected into Minecraft's
 * {@link net.minecraft.client.renderer.texture.TextureAtlasSprite} via
 * {@link net.chiretallyn.jing_zero.forge.mixin.TextureAtlasSpriteMixin}.
 * <p>
 * Connects vanilla sprite UV queries ({@code getU0()}, {@code getU1()}, {@code getV0()},
 * {@code getV1()}, {@code getU(double)}, {@code getV(double)}) directly to Minesharp's
 * 6-face 5-channel 1K KTX2 slice table and normalized {@code [0.0 .. 1.0]} UV space for
 * block models, sub-block slabs/stairs/panes, breaking particles ({@code TerrainParticle}),
 * and UI/item rendering paths.
 */
public interface JingZeroKtx2SpriteAccess {

    ThreadLocal<Boolean> LOCAL_KTX2_UV_MODE = ThreadLocal.withInitial(() -> Boolean.FALSE);
    ThreadLocal<JingZeroKtx2SpriteAccess> LAST_QUERIED_SPRITE = new ThreadLocal<>();

    static boolean isLocalKtx2UvModeActive() {
        return Boolean.TRUE.equals(LOCAL_KTX2_UV_MODE.get());
    }

    static void setLocalKtx2UvModeActive(boolean active) {
        LOCAL_KTX2_UV_MODE.set(active ? Boolean.TRUE : Boolean.FALSE);
    }

    static JingZeroKtx2SpriteAccess getLastQueriedSprite() {
        return LAST_QUERIED_SPRITE.get();
    }

    void jingZero$bindKtx2Entry(VulkanPbrMaterialManager.AtlasSpriteKtx2Entry entry);

    VulkanPbrMaterialManager.AtlasSpriteKtx2Entry jingZero$getKtx2Entry();

    boolean jingZero$hasKtx2Material();

    float jingZero$getRawAtlasU0();

    float jingZero$getRawAtlasU1();

    float jingZero$getRawAtlasV0();

    float jingZero$getRawAtlasV1();

    float jingZero$normalizeU(float u);

    float jingZero$normalizeV(float v);
}
