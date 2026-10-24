package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.minecraft.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.util.concurrent.ExecutorService;

/**
 * Directly patches Minecraft's {@link Util} worker pools at bytecode level, routing
 * background world generation, chunk mesh building, DFU, and async IO tasks
 * directly to Intel oneTBB work-stealing {@link net.chiretallyn.jing_zero.threading.TbbTaskArena}s.
 * <p>
 * Zero call interception or callback indirection: directly overwrites target methods.
 */
@Mixin(value = Util.class, remap = false)
public abstract class UtilMixin {

    /**
     * @author JingZero
     * @reason Route Minecraft background execution directly to Intel oneTBB Background Task Arena
     */
    @Overwrite(aliases = {"m_13745_", "backgroundExecutor"})
    public static ExecutorService backgroundExecutor() {
        return TbbThreadingBridge.getBackgroundExecutor();
    }

    /**
     * @author JingZero
     * @reason Route Minecraft IO pool directly to Intel oneTBB IO Task Arena
     */
    @Overwrite(aliases = {"m_13758_", "ioPool"})
    public static ExecutorService ioPool() {
        return TbbThreadingBridge.getIoExecutor();
    }
}
