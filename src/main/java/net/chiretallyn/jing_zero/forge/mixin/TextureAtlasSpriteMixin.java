package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Redirects and instruments {@link TextureAtlasSprite} UV queries ({@code getU0}, {@code getU1},
 * {@code getV0}, {@code getV1}, {@code getU(double)}, {@code getV(double)}, {@code getUOffset},
 * {@code getVOffset}) so vanilla block models, breaking particles ({@code TerrainParticle}),
 * fluid renderers, and UI/item paths connect directly to Minesharp's 1K KTX2 PBR slices.
 */
@Mixin(value = TextureAtlasSprite.class, remap = false)
public abstract class TextureAtlasSpriteMixin implements JingZeroKtx2SpriteAccess {

    @Shadow(aliases = {"f_118351_"})
    @Final
    private float u0;

    @Shadow(aliases = {"f_118352_"})
    @Final
    private float u1;

    @Shadow(aliases = {"f_118353_"})
    @Final
    private float v0;

    @Shadow(aliases = {"f_118354_"})
    @Final
    private float v1;

    @Unique
    private volatile VulkanPbrMaterialManager.AtlasSpriteKtx2Entry jingZero$ktx2Entry = null;

    @Override
    public void jingZero$bindKtx2Entry(VulkanPbrMaterialManager.AtlasSpriteKtx2Entry entry) {
        this.jingZero$ktx2Entry = entry;
    }

    @Override
    public VulkanPbrMaterialManager.AtlasSpriteKtx2Entry jingZero$getKtx2Entry() {
        return this.jingZero$ktx2Entry;
    }

    @Override
    public boolean jingZero$hasKtx2Material() {
        return this.jingZero$ktx2Entry != null
                && this.jingZero$ktx2Entry.binding() != null
                && this.jingZero$ktx2Entry.binding().has5ChannelArray();
    }

    @Override
    public float jingZero$getRawAtlasU0() {
        return this.u0;
    }

    @Override
    public float jingZero$getRawAtlasU1() {
        return this.u1;
    }

    @Override
    public float jingZero$getRawAtlasV0() {
        return this.v0;
    }

    @Override
    public float jingZero$getRawAtlasV1() {
        return this.v1;
    }

    @Override
    public float jingZero$normalizeU(float u) {
        float span = this.u1 - this.u0;
        if (span <= 1e-6f) return 0.0f;
        if (u >= this.u0 - 1e-4f && u <= this.u1 + 1e-4f) {
            return Math.max(0.0f, Math.min(1.0f, (u - this.u0) / span));
        }
        return Math.max(0.0f, Math.min(1.0f, u));
    }

    @Override
    public float jingZero$normalizeV(float v) {
        float span = this.v1 - this.v0;
        if (span <= 1e-6f) return 0.0f;
        if (v >= this.v0 - 1e-4f && v <= this.v1 + 1e-4f) {
            return Math.max(0.0f, Math.min(1.0f, (v - this.v0) / span));
        }
        return Math.max(0.0f, Math.min(1.0f, v));
    }

    /**
     * @author JingZero
     * @reason Track active Minesharp KTX2 sprite and redirect U0 in direct KTX2 local UV mode
     */
    @Overwrite(aliases = {"m_118409_", "getU0"})
    public float getU0() {
        LAST_QUERIED_SPRITE.set(this);
        if (JingZeroKtx2SpriteAccess.isLocalKtx2UvModeActive() && jingZero$hasKtx2Material()) {
            return 0.0f;
        }
        return this.u0;
    }

    /**
     * @author JingZero
     * @reason Track active Minesharp KTX2 sprite and redirect U1 in direct KTX2 local UV mode
     */
    @Overwrite(aliases = {"m_118410_", "getU1"})
    public float getU1() {
        LAST_QUERIED_SPRITE.set(this);
        if (JingZeroKtx2SpriteAccess.isLocalKtx2UvModeActive() && jingZero$hasKtx2Material()) {
            return 1.0f;
        }
        return this.u1;
    }

    /**
     * @author JingZero
     * @reason Track active Minesharp KTX2 sprite and redirect V0 in direct KTX2 local UV mode
     */
    @Overwrite(aliases = {"m_118411_", "getV0"})
    public float getV0() {
        LAST_QUERIED_SPRITE.set(this);
        if (JingZeroKtx2SpriteAccess.isLocalKtx2UvModeActive() && jingZero$hasKtx2Material()) {
            return 0.0f;
        }
        return this.v0;
    }

    /**
     * @author JingZero
     * @reason Track active Minesharp KTX2 sprite and redirect V1 in direct KTX2 local UV mode
     */
    @Overwrite(aliases = {"m_118412_", "getV1"})
    public float getV1() {
        LAST_QUERIED_SPRITE.set(this);
        if (JingZeroKtx2SpriteAccess.isLocalKtx2UvModeActive() && jingZero$hasKtx2Material()) {
            return 1.0f;
        }
        return this.v1;
    }

    /**
     * @author JingZero
     * @reason Redirect sub-sprite U interpolation (0..16 domain used by BakedQuad, FaceBakery, and TerrainParticle)
     */
    @Overwrite(aliases = {"m_118367_", "getU"})
    public float getU(double offset0To16) {
        LAST_QUERIED_SPRITE.set(this);
        float norm = (float) (offset0To16 / 16.0);
        if (JingZeroKtx2SpriteAccess.isLocalKtx2UvModeActive() && jingZero$hasKtx2Material()) {
            return Math.max(0.0f, Math.min(1.0f, norm));
        }
        return this.u0 + (this.u1 - this.u0) * norm;
    }

    /**
     * @author JingZero
     * @reason Redirect sub-sprite V interpolation (0..16 domain used by BakedQuad, FaceBakery, and TerrainParticle)
     */
    @Overwrite(aliases = {"m_118393_", "getV"})
    public float getV(double offset0To16) {
        LAST_QUERIED_SPRITE.set(this);
        float norm = (float) (offset0To16 / 16.0);
        if (JingZeroKtx2SpriteAccess.isLocalKtx2UvModeActive() && jingZero$hasKtx2Material()) {
            return Math.max(0.0f, Math.min(1.0f, norm));
        }
        return this.v0 + (this.v1 - this.v0) * norm;
    }

    /**
     * @author JingZero
     * @reason Redirect inverse U offset lookup (atlas UV -> 0..16 domain)
     */
    @Overwrite(aliases = {"m_174727_", "getUOffset"})
    public float getUOffset(float u) {
        LAST_QUERIED_SPRITE.set(this);
        if (JingZeroKtx2SpriteAccess.isLocalKtx2UvModeActive() && jingZero$hasKtx2Material()) {
            return Math.max(0.0f, Math.min(16.0f, u * 16.0f));
        }
        float f = this.u1 - this.u0;
        return f > 1e-6f ? ((u - this.u0) / f * 16.0f) : 0.0f;
    }

    /**
     * @author JingZero
     * @reason Redirect inverse V offset lookup (atlas UV -> 0..16 domain)
     */
    @Overwrite(aliases = {"m_174737_", "getVOffset"})
    public float getVOffset(float v) {
        LAST_QUERIED_SPRITE.set(this);
        if (JingZeroKtx2SpriteAccess.isLocalKtx2UvModeActive() && jingZero$hasKtx2Material()) {
            return Math.max(0.0f, Math.min(16.0f, v * 16.0f));
        }
        float f = this.v1 - this.v0;
        return f > 1e-6f ? ((v - this.v0) / f * 16.0f) : 0.0f;
    }
}
