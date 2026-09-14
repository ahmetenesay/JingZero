package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.EnchantmentTableParticle;
import net.minecraft.client.particle.TextureSheetParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EnchantmentTableParticle.class, remap = false)
public abstract class EnchantmentTableParticleMixin extends TextureSheetParticle {

    @Shadow(aliases = {"f_106461_", "xStart"}) private double xStart;
    @Shadow(aliases = {"f_106462_", "yStart"}) private double yStart;
    @Shadow(aliases = {"f_106460_", "zStart"}) private double zStart;

    protected EnchantmentTableParticleMixin(ClientLevel level, double x, double y, double z) {
        super(level, x, y, z);
    }

    @Inject(method = {"getLightColor", "m_6355_"}, at = @At("HEAD"), cancellable = true)
    private void onGetLightColor(float partialTick, CallbackInfoReturnable<Integer> cir) {
        // Full emissive luminous glow (0xF000F0 = 15728880 packed light: block 15, sky 15)
        cir.setReturnValue(0xF000F0);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onInit(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, CallbackInfo ci) {
        // 1. Color: Full RGB range (0.0 to 1.0 hue) with 10% to 50% saturation and high luminescence
        float hue = this.random.nextFloat();
        float saturation = 0.10f + this.random.nextFloat() * 0.40f; // 10% to 50% saturation
        float brightness = 0.88f + this.random.nextFloat() * 0.12f; // 88% to 100% brightness
        float[] rgb = hsvToRgb(hue, saturation, brightness);
        this.rCol = rgb[0];
        this.gCol = rgb[1];
        this.bCol = rgb[2];

        // 2. Lifetime: Extended to 42-58 ticks (~2.1 to 2.9 seconds) for smooth swirling vortex trajectory
        this.lifetime = 42 + this.random.nextInt(16);

        // 3. Scale: Crisp Göktürk runic legibility
        this.quadSize *= 1.30f;
    }

    @Inject(method = {"tick", "m_5989_"}, at = @At("HEAD"), cancellable = true)
    private void onTick(CallbackInfo ci) {
        ci.cancel();
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;

        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }

        float progress = 1.0F - (float) this.age / (float) this.lifetime;
        float yOffset = 1.0F - progress;
        yOffset = yOffset * yOffset * yOffset * yOffset;

        // Swirling vortex (girdap) trajectory towards the enchanting table:
        // Fluid inward spiral rotation around the table Y-axis (2.0 complete rotations)
        double angle = (1.0 - progress) * (Math.PI * 4.0);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);

        double curX = this.xd * progress;
        double curZ = this.zd * progress;
        double rotX = curX * cos - curZ * sin;
        double rotZ = curX * sin + curZ * cos;

        this.x = this.xStart + rotX;
        this.y = this.yStart + this.yd * (double) progress - (double) (yOffset * 1.2F);
        this.z = this.zStart + rotZ;
        this.setPos(this.x, this.y, this.z);
    }

    private static float[] hsvToRgb(float h, float s, float v) {
        float c = v * s;
        float x = c * (1.0f - Math.abs((h * 6.0f) % 2.0f - 1.0f));
        float m = v - c;
        float r = 0, g = 0, b = 0;
        int sector = (int) (h * 6.0f) % 6;
        switch (sector) {
            case 0 -> { r = c; g = x; b = 0; }
            case 1 -> { r = x; g = c; b = 0; }
            case 2 -> { r = 0; g = c; b = x; }
            case 3 -> { r = 0; g = x; b = c; }
            case 4 -> { r = x; g = 0; b = c; }
            case 5 -> { r = c; g = 0; b = x; }
        }
        return new float[]{r + m, g + m, b + m};
    }
}