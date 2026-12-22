package me.steinborn.krypton.mixin.shared.network.pipeline.encryption;

import me.steinborn.krypton.mod.shared.network.ClientConnectionEncryptionExtension;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.login.ServerboundKeyPacket;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.crypto.SecretKey;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;

@Mixin(value = ServerLoginPacketListenerImpl.class, remap = false)
public class ServerLoginPacketListenerImplMixin {
    @Shadow(aliases = {"f_10013_"})
    @Final
    public Connection connection;

    @Unique
    private SecretKey krypton$capturedSecretKey;

    @Redirect(
            method = {"handleKey", "m_8072_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/login/ServerboundKeyPacket;getSecretKey(Ljava/security/PrivateKey;)Ljavax/crypto/SecretKey;")
    )
    private SecretKey krypton$captureSecretKey(ServerboundKeyPacket packet, PrivateKey privateKey) throws Exception {
        SecretKey key = packet.getSecretKey(privateKey);
        this.krypton$capturedSecretKey = key;
        return key;
    }

    @Inject(
            method = {"handleKey", "m_8072_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;setEncryptionKey(Ljavax/crypto/Cipher;Ljavax/crypto/Cipher;)V"),
            cancellable = true
    )
    public void handleKey$useKryptonEncryption(ServerboundKeyPacket packet, CallbackInfo ci) throws GeneralSecurityException {
        SecretKey key = this.krypton$capturedSecretKey;
        this.krypton$capturedSecretKey = null;
        if (key != null) {
            ((ClientConnectionEncryptionExtension) this.connection).setupEncryption(key);
            ci.cancel();
        }
    }
}
