package net.chiretallyn.jing_zero.audio.miniaudio;

import com.mojang.blaze3d.audio.Channel;

import java.lang.reflect.Constructor;

/**
 * Bridge interface implemented by {@code ChannelMixin} so {@code LibraryMixin} and
 * {@code SoundEngineMixin} can attach/configure {@link MiniaudioVoice} instances cleanly.
 */
public interface MiniaudioChannelAccessor {

    void jingZero$bindVoice(MiniaudioVoice voice);

    void jingZero$setBypassAcousticDsp(boolean bypass);

    void jingZero$setCategoryBus(MiniaudioAudioEngine.CategoryBus bus);

    void jingZero$setAcousticProfile(MiniaudioVoice.AcousticProfile profile);

    void jingZero$setDirectionalCone(
            float dirX, float dirY, float dirZ,
            float innerAngleDeg, float outerAngleDeg, float outerGain);

    void jingZero$setSoundAcoustics(float gainMultiplier, float maxDistance, float rolloff);

    final class Factory {
        private static final Constructor<Channel> CTOR = resolve();

        private Factory() {
        }

        private static Constructor<Channel> resolve() {
            try {
                Constructor<Channel> ctor = Channel.class.getDeclaredConstructor(int.class);
                ctor.setAccessible(true);
                return ctor;
            } catch (Throwable t) {
                throw new ExceptionInInitializerError(t);
            }
        }

        public static Channel newChannelInstance(int sourceId) {
            try {
                return CTOR.newInstance(sourceId);
            } catch (Throwable t) {
                throw new RuntimeException("Failed instantiating Miniaudio Channel wrapper", t);
            }
        }
    }
}
