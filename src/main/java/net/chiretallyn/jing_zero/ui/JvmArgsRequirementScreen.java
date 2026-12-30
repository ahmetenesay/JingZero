package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.core.jvm.JvmTopologyArgAdvisor;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.nio.file.Path;
import java.util.List;

/**
 * <h1>JvmArgsRequirementScreen</h1>
 * Mandatory classic Minecraft dirt-background gate shown at startup whenever the JVM was launched
 * without JingZero's required core + CPU-topology-tuned JVM arguments.
 * <p>
 * Displays the probed CPU topology (P/E/LP-E cores, cache hierarchy, SIMD tier, RAM), lists missing
 * flags, persists {@code config/jing_zero_jvm_args.cache}, offers one-click clipboard copy, and
 * refuses to enter the main menu until relaunched with the required arguments.
 */
public final class JvmArgsRequirementScreen extends Screen {

    private final JvmTopologyArgAdvisor.AuditResult audit;
    private Button copyButton;
    private long copiedBannerUntilMs = 0L;

    public JvmArgsRequirementScreen(JvmTopologyArgAdvisor.AuditResult audit) {
        super(Component.literal("JingZero — Zorunlu JVM Argümanları"));
        this.audit = (audit != null) ? audit : JvmTopologyArgAdvisor.getInstance().auditCurrentRuntime();
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        int btnY = this.height - 32;
        int btnW = 148;
        int gap = 10;
        int totalW = btnW * 3 + gap * 2;
        int startX = (this.width - totalW) / 2;

        this.copyButton = addRenderableWidget(Button.builder(
                        Component.literal("Argümanları Kopyala"),
                        btn -> {
                            if (this.minecraft != null) {
                                this.minecraft.keyboardHandler.setClipboard(audit.profile().singleLineArgs());
                            }
                            copiedBannerUntilMs = System.currentTimeMillis() + 3000L;
                        })
                .bounds(startX, btnY, btnW, 20)
                .build());

        addRenderableWidget(Button.builder(
                        Component.literal("Önbellek Klasörünü Aç"),
                        btn -> {
                            Path cacheFile = audit.cacheFile();
                            Path dir = (cacheFile != null && cacheFile.getParent() != null)
                                    ? cacheFile.getParent().toAbsolutePath()
                                    : Path.of("config").toAbsolutePath();
                            Util.getPlatform().openFile(dir.toFile());
                        })
                .bounds(startX + btnW + gap, btnY, btnW, 20)
                .build());

        addRenderableWidget(Button.builder(
                        Component.literal("Oyundan Çık"),
                        btn -> {
                            if (this.minecraft != null) {
                                this.minecraft.stop();
                            }
                        })
                .bounds(startX + (btnW + gap) * 2, btnY, btnW, 20)
                .build());
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        // Classic Minecraft tiled dirt background (options_background.png)
        this.renderDirtBackground(guiGraphics);

        if (this.copyButton != null) {
            boolean copied = System.currentTimeMillis() < copiedBannerUntilMs;
            this.copyButton.setMessage(Component.literal(copied ? "Kopyalandı ✓" : "Argümanları Kopyala"));
        }

        int panelW = Math.min(this.width - 32, 540);
        int innerW = Math.max(120, panelW - 16);
        int panelX = (this.width - panelW) / 2;
        int y = 14;

        // Title & mandatory gate notice (wrapped cleanly for narrow viewports)
        guiGraphics.drawCenteredString(this.font,
                "§6§lJingZero — Zorunlu JVM Argümanı Denetimi", this.width / 2, y, 0xFFFFCC44);
        y += 13;
        List<FormattedCharSequence> subLines = this.font.split(
                Component.literal("§cOyun zorunlu JingZero ve işlemci topolojisine özel JVM argümanları verilmeden başlatılamaz."),
                innerW);
        for (FormattedCharSequence line : subLines) {
            guiGraphics.drawCenteredString(this.font, line, this.width / 2, y, 0xFFFF7766);
            y += 10;
        }
        y += 4;

        // Hardware Topology Summary Box (dynamically wrapped so NO line ever overflows!)
        JvmTopologyArgAdvisor.TopologySnapshot topo = audit.profile().topology();
        List<FormattedCharSequence> topoLines = new java.util.ArrayList<>();
        topoLines.addAll(this.font.split(Component.literal(
                "§eAlgılanan Donanım: §f" + topo.cpuName() + " §7[" + topo.coreTopologySummary() + "]"), innerW));
        topoLines.addAll(this.font.split(Component.literal(
                "§eSIMD / Önbellek / RAM: §f" + topo.simdTier()
                        + "  |  L2: " + (topo.l2Bytes() / (1024L * 1024L)) + " MB"
                        + "  |  L3: " + (topo.l3Bytes() / (1024L * 1024L)) + " MB"
                        + "  |  Hat: " + topo.cacheLineBytes() + "B"
                        + "  |  RAM: " + topo.totalRamGb() + " GB"), innerW));
        topoLines.addAll(this.font.split(Component.literal(
                "§eTopoloji Hesabı: §b" + audit.profile().dynamicParameters()), innerW));
        int topoBoxH = 12 + topoLines.size() * 11;
        guiGraphics.fill(panelX, y, panelX + panelW, y + topoBoxH, 0xC810141C);
        guiGraphics.renderOutline(panelX, y, panelW, topoBoxH, 0xFF7B7368);
        for (int i = 0; i < topoLines.size(); i++) {
            guiGraphics.drawString(this.font, topoLines.get(i), panelX + 8, y + 6 + i * 11, 0xFFEAEAEA, true);
        }
        y += topoBoxH + 8;

        // Missing flags panel
        int missingCount = audit.missingMandatoryArgs().size();
        String missingLine = "Eksik Zorunlu Argümanlar (" + missingCount + "): "
                + String.join("  ", audit.missingMandatoryArgs());
        List<FormattedCharSequence> missingWrapped = this.font.split(Component.literal(missingLine), innerW);
        int missShow = Math.min(missingWrapped.size(), 4);
        int missBoxH = 12 + missShow * 10;
        guiGraphics.fill(panelX, y, panelX + panelW, y + missBoxH, 0xC8261010);
        guiGraphics.renderOutline(panelX, y, panelW, missBoxH, 0xFFAA4444);
        for (int i = 0; i < missShow; i++) {
            guiGraphics.drawString(this.font, missingWrapped.get(i), panelX + 8, y + 6 + i * 10, 0xFFFFB0A0, false);
        }
        y += missBoxH + 8;

        // Cache file path note (wrapped safely above buttons)
        String cachePathStr = (audit.cacheFile() != null)
                ? audit.cacheFile().toAbsolutePath().toString()
                : "config/jing_zero_jvm_args.cache";
        List<FormattedCharSequence> cacheLines = this.font.split(
                Component.literal("§7Önbellek dosyası kaydedildi: §f" + cachePathStr), innerW);
        int cacheBlockH = cacheLines.size() * 10;
        int cacheStartY = this.height - 36 - cacheBlockH;

        // Full Recommended Copyable JVM Args Box
        int argsBoxH = Math.max(48, (cacheStartY - 6) - y);
        guiGraphics.fill(panelX, y, panelX + panelW, y + argsBoxH, 0xDC0A0D14);
        guiGraphics.renderOutline(panelX, y, panelW, argsBoxH, 0xFF8D8477);
        guiGraphics.drawString(this.font,
                "§aÖnerilen Tam JVM Argüman Listesi (Başlatıcıya yapıştırın):",
                panelX + 8, y + 6, 0xFFB8F0A8, true);

        List<FormattedCharSequence> argLines = this.font.split(
                Component.literal(audit.profile().singleLineArgs()), innerW);
        int maxArgLines = Math.max(1, (argsBoxH - 22) / 10);
        for (int i = 0; i < Math.min(argLines.size(), maxArgLines); i++) {
            guiGraphics.drawString(this.font, argLines.get(i), panelX + 8, y + 19 + i * 10, 0xFFE6E6E6, false);
        }

        for (int i = 0; i < cacheLines.size(); i++) {
            guiGraphics.drawCenteredString(this.font, cacheLines.get(i),
                    this.width / 2, cacheStartY + i * 10, 0xFFCCCCCC);
        }

        super.render(guiGraphics, mouseX, mouseY, partialTick);
    }
}
