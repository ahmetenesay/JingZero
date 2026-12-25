package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.security.SecurityScanService;
import net.chiretallyn.jing_zero.safety.security.ServerThreatShield;
import net.chiretallyn.jing_zero.ui.security.JZSecurityAlertScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.DownloadedPackSource;
import net.minecraft.server.packs.repository.PackSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;
import java.net.URL;
import java.util.concurrent.CompletableFuture;

/**
 * Audits server-pushed resource pack URLs and downloaded ZIP archives via {@link ServerThreatShield}
 * (Zip-Slip, Zip-Bomb, embedded executable/script/bytecode check, and Windows AMSI scan) before mounting.
 */
@Mixin(value = DownloadedPackSource.class, remap = false)
public abstract class DownloadedPackSourceSecurityMixin {

    private static void presentAlertIfPossible() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && !SecurityScanService.getInstance().getPendingFindings().isEmpty()) {
            mc.execute(() -> {
                if (!(mc.screen instanceof JZSecurityAlertScreen)) {
                    mc.setScreen(new JZSecurityAlertScreen(mc.screen));
                }
            });
        }
    }

    @Inject(method = {"downloadAndSelectResourcePack", "m_246254_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$validateServerPackUrl(
            URL url, String hash, boolean clearScreenAfterStop, CallbackInfoReturnable<CompletableFuture<?>> cir) {
        if (url == null || !ServerThreatShield.validateResourcePackUrl(url.toString())) {
            presentAlertIfPossible();
            cir.setReturnValue(CompletableFuture.completedFuture(null));
        }
    }

    @Inject(method = {"setServerPack", "m_247526_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$auditDownloadedServerPackZip(
            File file, PackSource packSource, CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        if (file != null && !ServerThreatShield.inspectResourcePackArchive(file.toPath(), file.getName())) {
            presentAlertIfPossible();
            cir.setReturnValue(CompletableFuture.completedFuture(null));
        }
    }
}
