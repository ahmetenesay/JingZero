package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.JZSoundAcousticsRegistry;
import net.chiretallyn.jing_zero.audio.WeatherAudioEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioChannelAccessor;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioDeviceManager;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioVoice;
import net.chiretallyn.jing_zero.physics.WeatherSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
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
        WeatherAudioEngine.getInstance().markNeedsRescan();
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
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_AUDIO, "SoundEngine::tick");
        try {
            if (JZAudioConfig.getInstance().consumeTopologyDirty()) {
                this.reload();
                return;
            }
            MiniaudioAudioEngine.getInstance().tick();
            WeatherAudioEngine.getInstance().tick(isGamePaused);
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_AUDIO, profT0, "SoundEngine::tick");
        }
    }

    @Inject(method = {"updateSource", "m_120270_"}, at = @At("HEAD"))
    private void onUpdateSourceHead(Camera camera, CallbackInfo ci) {
        if (camera == null || !camera.isInitialized()) return;
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_AUDIO, "EmbreeAcoustic::updateListener");
        try {
            Minecraft mc = Minecraft.getInstance();
            Vec3 pos = camera.getPosition();
            EmbreeAcousticEngine.getInstance().updateListener(mc != null ? mc.level : null, pos.x, pos.y, pos.z);
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_AUDIO, profT0, "EmbreeAcoustic::updateListener");
        }
    }

    @Unique
    private static MiniaudioAudioEngine.CategoryBus jingZero$mapCategoryBus(SoundSource src) {
        if (src == null) return MiniaudioAudioEngine.CategoryBus.MASTER;
        return switch (src) {
            case MASTER -> MiniaudioAudioEngine.CategoryBus.MASTER;
            case MUSIC -> MiniaudioAudioEngine.CategoryBus.MUSIC;
            case RECORDS -> MiniaudioAudioEngine.CategoryBus.RECORDS;
            case WEATHER -> MiniaudioAudioEngine.CategoryBus.WEATHER;
            case BLOCKS -> MiniaudioAudioEngine.CategoryBus.BLOCKS;
            case HOSTILE -> MiniaudioAudioEngine.CategoryBus.HOSTILE;
            case NEUTRAL -> MiniaudioAudioEngine.CategoryBus.NEUTRAL;
            case PLAYERS -> MiniaudioAudioEngine.CategoryBus.PLAYERS;
            case AMBIENT -> MiniaudioAudioEngine.CategoryBus.AMBIENT;
            case VOICE -> MiniaudioAudioEngine.CategoryBus.VOICE;
        };
    }

    @Unique
    private static LivingEntity jingZero$findNearestMatchingEmitter(
            List<LivingEntity> candidates, Vec3 origin, SoundSource src) {
        if (candidates == null || candidates.isEmpty()) return null;
        LivingEntity bestTyped = null;
        double bestTypedDistSq = Double.MAX_VALUE;
        LivingEntity bestAny = null;
        double bestAnyDistSq = Double.MAX_VALUE;

        for (int i = 0; i < candidates.size(); i++) {
            LivingEntity e = candidates.get(i);
            double dSq = e.position().add(0.0, e.getEyeHeight() * 0.5, 0.0).distanceToSqr(origin);
            if (dSq < bestAnyDistSq) {
                bestAnyDistSq = dSq;
                bestAny = e;
            }
            boolean typeMatch = switch (src) {
                case PLAYERS, VOICE -> e instanceof Player;
                case HOSTILE -> e instanceof Enemy;
                case NEUTRAL -> !(e instanceof Player) && !(e instanceof Enemy);
                default -> false;
            };
            if (typeMatch && dSq < bestTypedDistSq) {
                bestTypedDistSq = dSq;
                bestTyped = e;
            }
        }
        return (bestTyped != null) ? bestTyped : bestAny;
    }

    @Inject(method = {"play", "m_120312_"}, at = @At("HEAD"), cancellable = true)
    private void onPlayHead(SoundInstance sound, CallbackInfo ci) {
        if (sound == null || sound.getSource() != SoundSource.WEATHER) return;
        String path = (sound.getLocation() != null) ? sound.getLocation().getPath() : "";
        // Cancel vanilla instant duplicate thunder when WeatherSystem handles single 343 m/s delayed spatial thunder
        if (path.contains("lightning_bolt.thunder")
                && !WeatherSystem.isAllowingVanillaThunderFallback()
                && WeatherSystem.getInstance().isManagingThunderAudio()) {
            ci.cancel();
            return;
        }
        // Suppress vanilla choppy 0.5x pitch-shifted rain point spam when 96 kHz custom weather beds are active
        if (path.startsWith("ambient.weather.rain")
                && WeatherAudioEngine.getInstance().hasCustomRain()
                && MiniaudioAudioEngine.getInstance().isEngineReady()) {
            ci.cancel();
        }
    }

    @Inject(method = {"play", "m_120312_"}, at = @At("RETURN"))
    private void onPlayReturn(SoundInstance sound, CallbackInfo ci) {
        if (sound == null) return;
        ChannelAccess.ChannelHandle handle = this.instanceToChannel.get(sound);
        if (handle == null) return;

        SoundSource src = sound.getSource();
        MiniaudioAudioEngine.CategoryBus catBus = jingZero$mapCategoryBus(src);
        if (src == SoundSource.MUSIC) {
            handle.execute(ch -> {
                MiniaudioChannelAccessor acc = (MiniaudioChannelAccessor) ch;
                acc.jingZero$setCategoryBus(catBus);
                acc.jingZero$setBypassAcousticDsp(true);
            });
            return;
        }

        if (src == SoundSource.WEATHER) {
            String path = (sound.getLocation() != null) ? sound.getLocation().getPath() : "";
            MiniaudioVoice.AcousticProfile prof = (path.contains("thunder") || path.contains("lightning"))
                    ? MiniaudioVoice.AcousticProfile.WEATHER_THUNDER
                    : MiniaudioVoice.AcousticProfile.WEATHER_CONTINUOUS;
            handle.execute(ch -> {
                MiniaudioChannelAccessor acc = (MiniaudioChannelAccessor) ch;
                acc.jingZero$setCategoryBus(catBus);
                acc.jingZero$setAcousticProfile(prof);
            });
            return;
        }

        JZSoundAcousticsRegistry.SoundAcousticSpec acousticSpec = JZSoundAcousticsRegistry.resolve(sound.getLocation());
        handle.execute(ch -> {
            MiniaudioChannelAccessor acc = (MiniaudioChannelAccessor) ch;
            acc.jingZero$setCategoryBus(catBus);
            if (Math.abs(acousticSpec.gainMultiplier() - 1.0f) > 0.001f
                    || acousticSpec.maxDistance() > 0.0f
                    || acousticSpec.rolloff() > 0.0f) {
                acc.jingZero$setSoundAcoustics(acousticSpec.gainMultiplier(), acousticSpec.maxDistance(), acousticSpec.rolloff());
            }
        });

        JZAudioConfig cfg = JZAudioConfig.getInstance();
        if (cfg.maSoundConesEnabled && !sound.isRelative()
                && (src == SoundSource.PLAYERS || src == SoundSource.HOSTILE
                || src == SoundSource.NEUTRAL || src == SoundSource.VOICE)) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.level != null) {
                Vec3 origin = new Vec3(sound.getX(), sound.getY(), sound.getZ());
                List<LivingEntity> nearby = mc.level.getEntitiesOfClass(
                        LivingEntity.class, AABB.ofSize(origin, 2.5, 3.0, 2.5));
                LivingEntity best = jingZero$findNearestMatchingEmitter(nearby, origin, src);
                if (best != null) {
                    Vec3 look = best.getLookAngle();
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
        WeatherAudioEngine.getInstance().shutdown();
        EmbreeAcousticEngine.getInstance().clearWorldState();
    }
}
