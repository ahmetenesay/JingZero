package net.chiretallyn.jing_zero.audio.miniaudio;

import javax.annotation.Nullable;

/**
 * Bridge interface implemented by {@code SoundBufferMixin} to supply zero-OpenAL off-heap
 * {@link MiniaudioSoundBuffer} handles directly to {@code ChannelMixin}.
 */
public interface MiniaudioSoundBufferAccessor {
    @Nullable
    MiniaudioSoundBuffer jingZero$getOrCreateMiniaudioBuffer();
}
