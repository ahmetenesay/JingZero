package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.audio.Listener;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Routes 100% of Minecraft's {@link Listener} transforms and master gain directly to
 * {@link MiniaudioAudioEngine} (zero {@code org.lwjgl.openal.AL10}).
 */
@Mixin(value = Listener.class, remap = false)
public abstract class ListenerMixin {

    @Shadow(aliases = {"f_83733_"})
    private float gain;

    @Shadow(aliases = {"f_83734_"})
    private Vec3 position;

    /**
     * @author JingZero
     * @reason Update Miniaudio listener position instead of OpenAL AL10
     */
    @Overwrite(aliases = {"m_83739_", "setListenerPosition"})
    public void setListenerPosition(Vec3 position) {
        this.position = position;
        if (position != null) {
            MiniaudioAudioEngine.getInstance().setListenerPosition(
                    (float) position.x, (float) position.y, (float) position.z);
        }
    }

    /**
     * @author JingZero
     * @reason Update Miniaudio listener forward/up basis for multichannel VBAP panning
     */
    @Overwrite(aliases = {"m_252991_", "setListenerOrientation"})
    public void setListenerOrientation(Vector3f forward, Vector3f up) {
        if (forward != null && up != null) {
            MiniaudioAudioEngine.getInstance().setListenerOrientation(
                    forward.x(), forward.y(), forward.z(),
                    up.x(), up.y(), up.z()
            );
        }
    }

    /**
     * @author JingZero
     * @reason Update Miniaudio engine master gain without OpenAL
     */
    @Overwrite(aliases = {"m_83737_", "setGain"})
    public void setGain(float gain) {
        this.gain = gain;
        MiniaudioAudioEngine.getInstance().setMasterGain(gain);
    }

    /**
     * @author JingZero
     * @reason Reset Miniaudio listener state cleanly without OpenAL
     */
    @Overwrite(aliases = {"m_83745_", "reset"})
    public void reset() {
        this.gain = 1.0F;
        this.position = Vec3.ZERO;
        MiniaudioAudioEngine.getInstance().resetListener();
    }
}
