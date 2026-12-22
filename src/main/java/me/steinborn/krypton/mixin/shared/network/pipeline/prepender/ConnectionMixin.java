package me.steinborn.krypton.mixin.shared.network.pipeline.prepender;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelPipeline;
import me.steinborn.krypton.mod.shared.network.pipeline.MinecraftVarintPrepender;
import net.minecraft.network.Connection;
import net.minecraft.network.Varint21LengthFieldPrepender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = Connection.class, remap = false)
public class ConnectionMixin {
    @Redirect(
            method = {"configureSerialization", "m_264299_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lio/netty/channel/ChannelPipeline;addLast(Ljava/lang/String;Lio/netty/channel/ChannelHandler;)Lio/netty/channel/ChannelPipeline;"
            )
    )
    private static ChannelPipeline configureSerialization$useKryptonPrepender(ChannelPipeline pipeline, String name, ChannelHandler handler) {
        if ("prepender".equals(name) && handler instanceof Varint21LengthFieldPrepender) {
            return pipeline.addLast(name, MinecraftVarintPrepender.INSTANCE);
        }
        return pipeline.addLast(name, handler);
    }
}
