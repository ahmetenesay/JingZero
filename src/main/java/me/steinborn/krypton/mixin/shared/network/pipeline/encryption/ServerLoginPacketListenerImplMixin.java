package me.steinborn.krypton.mixin.shared.network.pipeline.encryption;

import me.steinborn.krypton.mod.shared.network.ClientConnectionEncryptionExtension;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.login.ServerboundKeyPacket;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;

@Mixin(value = ServerLoginPacketListenerImpl.class, remap = false)
public class ServerLoginPacketListenerImplMixin {
    @Shadow(aliases = {"f_10013_"})
    @Final
    public Connection connection;

    @Inject(
            method = {"handleKey", "m_8072_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;setEncryptionKey(Ljavax/crypto/Cipher;Ljavax/crypto/Cipher;)V"),
            locals = LocalCapture.CAPTURE_FAILHARD,
            cancellable = true
    )
    public void handleKey$useKryptonEncryption(
            ServerboundKeyPacket packet,
            CallbackInfo ci,
            PrivateKey privateKey,
            SecretKey secretKey,
            Cipher decryptCipher,
            Cipher encryptCipher
    ) throws GeneralSecurityException {
        ((ClientConnectionEncryptionExtension) this.connection).setupEncryption(secretKey);
        ci.cancel();
    }
}
