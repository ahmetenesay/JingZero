package malte0811.ferritecore;

import malte0811.ferritecore.impl.Deduplicator;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Clears transient FerriteCore model/predicate/quad deduplication caches when client resource packs reload.
 * Adapted from malte0811's FerriteCore (MIT License) for Forge 1.20.1 / JingZero.
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = "jing_zero", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class FerriteClientReloadHooks {
    private FerriteClientReloadHooks() {
    }

    @SubscribeEvent
    public static void onRegisterClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(Deduplicator.createReloadListener());
    }
}
