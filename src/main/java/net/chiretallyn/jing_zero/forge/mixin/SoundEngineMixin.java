package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioChannelAccessor;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioDeviceManager;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

/**
 * Integrates Minecraft's {@link SoundEngine} cleanly with {@link MiniaudioAudioEngine}
 * and {@link EmbreeAcousticEngine}:
 * <ul>
 *   <li>Strips legacy {@code "OpenAL Soft on "} device prefixes during library load.</li>
 *   <li>Drives Miniaudio per-tick smoothing, Doppler velocity, and bus rack DSP updates.</li>
 *   <li>Streams listener pose &amp; {@code ClientLevel} into Intel Embree 4 CPU ART.</li>
 *   <li>Bypasses room occlusion/reverb cleanly on pure music channels ({@link SoundSource#MUSIC}).</li>
 *   <li>Handles live speaker topology / device hot-reloads smoothly from {@code JZAudioSettingsScreen}.</li>
 * </ul>
 */
@Mixin(value = SoundEngine.class, remap = false)
public abstract class SoundEngineMixin {

    @Shadow(aliases = {"f_120218_"})
    @Final
    private Options options;
    @Shadow(aliases = {"f_120226_"})
    @Final
    private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;

    @Shadow(aliases = {"m_120239_"})
    public abstract void reload();

    @Inject(method = {"loadLibrary", "m_120323_"}, at = @At("HEAD"))
    private void onLoadLibraryHead(CallbackInfo ci) {
        if (options != null && options.soundDevice() != null) {
            String raw = options.soundDevice().get();
            String clean = MiniaudioDeviceManager.normalizeDeviceName(raw);
            // Sync config cleanly without invoking options.soundDevice().set() here, which would trigger
            // OptionInstance.onValueUpdate -> soundManager.reload() recursively inside loadLibrary().
            JZAudioConfig cfg = JZAudioConfig.getInstance();
            if (!clean.isEmpty()) {
                cfg.deviceName = clean;
            }
        }
    }

    @Inject(method = {"tick", "m_120302_"}, at = @At("HEAD"))
    private void onTickHead(boolean isGamePaused, CallbackInfo ci) {
        if (JZAudioConfig.getInstance().consumeTopologyDirty()) {
            this.reload();
            return;
        }
        MiniaudioAudioEngine.getInstance().tick();
    }

    @Inject(method = {"updateSource", "m_120270_"}, at = @At("HEAD"))
    private void onUpdateSourceHead(Camera camera, CallbackInfo ci) {
        if (camera == null || !camera.isInitialized()) return;
        Minecraft mc = Minecraft.getInstance();
        Vec3 pos = camera.getPosition();
        EmbreeAcousticEngine.getInstance().updateListener(mc != null ? mc.level : null, pos.x, pos.y, pos.z);
    }

    @Inject(method = {"play", "m_120312_"}, at = @At("RETURN"))
    private void onPlayReturn(SoundInstance sound, CallbackInfo ci) {
        if (sound == null) return;
        ChannelAccess.ChannelHandle handle = this.instanceToChannel.get(sound);
        if (handle == null) return;

        SoundSource src = sound.getSource();
        if (src == SoundSource.MUSIC) {
            handle.execute(ch -> ((MiniaudioChannelAccessor) ch).jingZero$setBypassAcousticDsp(true));
            return;
        }

        JZAudioConfig cfg = JZAudioConfig.getInstance();
        if (cfg.maSoundConesEnabled && !sound.isRelative()
                && (src == SoundSource.PLAYERS || src == SoundSource.HOSTILE
                || src == SoundSource.NEUTRAL || src == SoundSource.VOICE)) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.level != null) {
                Vec3 origin = new Vec3(sound.getX(), sound.getY(), sound.getZ());
                List<LivingEntity> nearby = mc.level.getEntitiesOfClass(
                        LivingEntity.class, AABB.ofSize(origin, 2.0, 2.5, 2.0));
                if (!nearby.isEmpty()) {
                    Vec3 look = nearby.get(0).getLookAngle();
                    final float dx = (float) look.x;
                    final float dy = (float) look.y;
                    final float dz = (float) look.z;
                    handle.execute(ch -> ((MiniaudioChannelAccessor) ch)
                            .jingZero$setDirectionalCone(dx, dy, dz, 100.0f, 220.0f, 0.55f));
                }
            }
        }
    }

    @Inject(method = {"destroy", "m_120304_"}, at = @At("HEAD"))
    private void onDestroyHead(CallbackInfo ci) {
        EmbreeAcousticEngine.getInstance().clearWorldState();
    }
}
