package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.audio.SoundBuffer;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioSoundBuffer;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioSoundBufferAccessor;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import javax.annotation.Nullable;
import javax.sound.sampled.AudioFormat;
import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Eliminates {@code AL10.alGenBuffers} / {@code alBufferData} / {@code alDeleteBuffers}
 * from {@link SoundBuffer}, storing immutable off-heap PCM segments inside a Panama {@code Arena}
 * for zero-copy sharing across concurrent {@code MiniaudioVoice} instances.
 */
@Mixin(value = SoundBuffer.class, remap = false)
public abstract class SoundBufferMixin implements MiniaudioSoundBufferAccessor {

    @Shadow(aliases = {"f_83793_"})
    @Nullable
    private ByteBuffer data;

    @Shadow(aliases = {"f_83794_"})
    @Final
    private AudioFormat format;

    @Shadow(aliases = {"f_83795_"})
    private boolean hasAlBuffer;

    @Shadow(aliases = {"f_83796_"})
    private int alBuffer;

    @Unique
    @Nullable
    private MiniaudioSoundBuffer jingZero$maBuffer;

    @Unique
    @Nullable
    private Cleaner.Cleanable jingZero$cleanable;

    @Unique
    @Nullable
    private AtomicBoolean jingZero$releasedFlag;

    @Override
    @Nullable
    public synchronized MiniaudioSoundBuffer jingZero$getOrCreateMiniaudioBuffer() {
        if (this.jingZero$maBuffer == null || this.jingZero$maBuffer.isDisposed()) {
            if (this.data == null) {
                return null;
            }
            MiniaudioSoundBuffer created = MiniaudioSoundBuffer.create(this.data, this.format);
            this.jingZero$maBuffer = created;
            this.data = null;
            this.hasAlBuffer = (created != null);
            this.alBuffer = this.hasAlBuffer ? 1 : 0;
            if (created != null) {
                AtomicBoolean flag = new AtomicBoolean(false);
                this.jingZero$releasedFlag = flag;
                this.jingZero$cleanable = VulkanVramCleaner.getCleaner().register(this, () -> {
                    if (flag.compareAndSet(false, true)) {
                        created.release();
                    }
                });
            }
        }
        return this.jingZero$maBuffer;
    }

    /**
     * @author JingZero
     * @reason Upload PCM data to off-heap MiniaudioSoundBuffer instead of AL10 buffer
     */
    @Overwrite(aliases = {"m_83800_", "getAlBuffer"})
    OptionalInt getAlBuffer() {
        MiniaudioSoundBuffer buf = jingZero$getOrCreateMiniaudioBuffer();
        return buf != null ? OptionalInt.of(Math.max(1, this.alBuffer)) : OptionalInt.empty();
    }

    /**
     * @author JingZero
     * @reason Release reference to native MiniaudioSoundBuffer without OpenAL AL10
     */
    @Overwrite(aliases = {"m_83801_", "discardAlBuffer"})
    public synchronized void discardAlBuffer() {
        if (this.jingZero$cleanable != null) {
            this.jingZero$cleanable.clean();
            this.jingZero$cleanable = null;
        } else if (this.jingZero$maBuffer != null) {
            if (this.jingZero$releasedFlag == null || this.jingZero$releasedFlag.compareAndSet(false, true)) {
                this.jingZero$maBuffer.release();
            }
        }
        this.jingZero$maBuffer = null;
        this.jingZero$releasedFlag = null;
        this.hasAlBuffer = false;
        this.data = null;
    }

    /**
     * @author JingZero
     * @reason Return synthetic handle without OpenAL interaction
     */
    @Overwrite(aliases = {"m_83802_", "releaseAlBuffer"})
    public OptionalInt releaseAlBuffer() {
        OptionalInt res = getAlBuffer();
        this.hasAlBuffer = false;
        return res;
    }
}
