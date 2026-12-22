package me.steinborn.krypton.mod.shared;

import com.velocitypowered.natives.util.Natives;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public final class KryptonSharedInitializer {
    private static final Logger LOGGER = LogManager.getLogger(KryptonSharedInitializer.class);
    private static boolean initialized = false;

    static {
        // By default, Netty allocates 16MiB arenas for the PooledByteBufAllocator. This is too much
        // memory for Minecraft, which imposes a maximum packet size of 2MiB! We'll use 4MiB as a more
        // sane default.
        if (System.getProperty("io.netty.allocator.maxOrder") == null) {
            System.setProperty("io.netty.allocator.maxOrder", "9");
        }
    }

    private KryptonSharedInitializer() {
    }

    public static synchronized void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        LOGGER.info("Krypton (JingZero port) initialized: compression={}, encryption={}",
                Natives.compress.getLoadedVariant(), Natives.cipher.getLoadedVariant());
    }
}
