package me.steinborn.krypton.mixin.shared.network.pipeline.encryption;

import com.velocitypowered.natives.encryption.VelocityCipher;
import com.velocitypowered.natives.util.Natives;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import me.steinborn.krypton.mod.shared.misc.KryptonPipelineEvent;
import me.steinborn.krypton.mod.shared.network.ClientConnectionEncryptionExtension;
import me.steinborn.krypton.mod.shared.network.pipeline.MinecraftCipherDecoder;
import me.steinborn.krypton.mod.shared.network.pipeline.MinecraftCipherEncoder;
import net.minecraft.network.CipherDecoder;
import net.minecraft.network.CipherEncoder;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import javax.crypto.SecretKey;
import java.security.GeneralSecurityException;

@Mixin(value = Connection.class, remap = false)
public class ConnectionMixin implements ClientConnectionEncryptionExtension {
    @Shadow(aliases = {"f_129468_"})
    private Channel channel;

    @Unique
    private boolean kryptonEncryptionEnabled = false;

    @Unique
    private static boolean krypton$isMinecraftEncryption(ChannelHandler handler) {
        return handler instanceof CipherDecoder || handler instanceof CipherEncoder;
    }

    @Override
    public void setupEncryption(SecretKey key) throws GeneralSecurityException {
        if (this.kryptonEncryptionEnabled) {
            return;
        }

        if (krypton$isMinecraftEncryption(this.channel.pipeline().get("decrypt"))) {
            this.channel.pipeline().remove("decrypt");
        }
        if (krypton$isMinecraftEncryption(this.channel.pipeline().get("encrypt"))) {
            this.channel.pipeline().remove("encrypt");
        }

        if (key == null) {
            return;
        }

        byte[] iv = key.getEncoded();
        VelocityCipher decryption = Natives.cipher.get().forDecryption(key, iv);
        VelocityCipher encryption = Natives.cipher.get().forEncryption(key, iv);

        this.channel.pipeline().addBefore("splitter", "decrypt", new MinecraftCipherDecoder(decryption));
        this.channel.pipeline().addBefore("prepender", "encrypt", new MinecraftCipherEncoder(encryption));
        this.channel.pipeline().fireUserEventTriggered(KryptonPipelineEvent.ENCRYPTION_ENABLED);

        this.kryptonEncryptionEnabled = true;
    }
}
