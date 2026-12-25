package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.security.ServerThreatShield;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundResourcePackPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts untrusted server packets ({@code custom_payload}, {@code resource_pack}, and system/disguised chat)
 * to block oversized payload DoS, streamed executables/bytecode, SSRF resource-pack URLs, and Log4Shell/JNDI lookups.
 */
@Mixin(value = ClientPacketListener.class, remap = false)
public abstract class ClientPacketSecurityMixin {

    @Inject(method = {"handleResourcePack", "m_5587_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onServerResourcePackPacket(ClientboundResourcePackPacket packet, CallbackInfo ci) {
        if (packet == null) return;
        if (!ServerThreatShield.validateResourcePackUrl(packet.getUrl())) {
            ci.cancel();
            return;
        }
        if (packet.getPrompt() != null && ServerThreatShield.containsJndiOrLookupExploit(packet.getPrompt().getString())) {
            ServerThreatShield.neutralizeExploitLookups(packet.getPrompt().getString());
            ci.cancel();
        }
    }

    @Inject(method = {"handleCustomPayload", "m_7413_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onCustomPayloadPacket(ClientboundCustomPayloadPacket packet, CallbackInfo ci) {
        if (packet == null) return;
        FriendlyByteBuf buf = packet.getInternalData();
        if (buf == null) return;
        int readable = buf.readableBytes();
        int rIdx = buf.readerIndex();
        byte[] sample = null;
        if (readable > 0) {
            final int maxFullPeek = 65_536;
            if (readable <= maxFullPeek) {
                sample = new byte[readable];
                buf.getBytes(rIdx, sample);
            } else {
                // Inspect first 60 KB + last 4 KB so embedded binaries/JNDI in head or tail cannot slip past
                final int headLen = 61_440;
                final int tailLen = 4_096;
                sample = new byte[headLen + tailLen];
                buf.getBytes(rIdx, sample, 0, headLen);
                buf.getBytes(rIdx + readable - tailLen, sample, headLen, tailLen);
            }
        }
        String channel = packet.getIdentifier() != null ? packet.getIdentifier().toString() : "unknown";
        if (!ServerThreatShield.allowCustomPayload(channel, sample, readable)) {
            ci.cancel();
        }
    }

    @Inject(method = {"handleSystemChat", "m_213990_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onSystemChatPacket(ClientboundSystemChatPacket packet, CallbackInfo ci) {
        if (packet != null && packet.content() != null) {
            String raw = packet.content().getString();
            if (ServerThreatShield.containsJndiOrLookupExploit(raw)) {
                ServerThreatShield.neutralizeExploitLookups(raw);
                ci.cancel();
            }
        }
    }

    @Inject(method = {"handleDisguisedChat", "m_7039_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onDisguisedChatPacket(ClientboundDisguisedChatPacket packet, CallbackInfo ci) {
        if (packet != null && packet.message() != null) {
            String raw = packet.message().getString();
            if (ServerThreatShield.containsJndiOrLookupExploit(raw)) {
                ServerThreatShield.neutralizeExploitLookups(raw);
                ci.cancel();
            }
        }
    }
}
