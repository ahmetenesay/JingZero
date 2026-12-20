package net.chiretallyn.jing_zero.ui.repair;

import net.chiretallyn.jing_zero.repair.DataRepairAiCoordinator;
import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <h1>JZWorldRepairScreen</h1>
 * Interactive 3-stage World &amp; Chunk Repair UI displayed when JingZero's pre-load forensic scan
 * detects corrupted {@code .dat} or {@code .mca} chunk data before entering a world:
 * <ol>
 *   <li><b>Confirm:</b> Informs the player that the world is corrupted and JingZero can repair it,
 *       asking whether to proceed.</li>
 *   <li><b>Repairing:</b> Live animated progress bar, current file/chunk label, and real-time counters.</li>
 *   <li><b>Summary:</b> Displays salvaged chunks / total chunks, repaired {@code .dat} files,
 *       scrubbed NaN count, and elapsed time with "Enter World" / "Back" actions.</li>
 * </ol>
 */
public final class JZWorldRepairScreen extends Screen {

    private final Screen parentScreen;
    private final String worldName;
    private final DataRepairAiCoordinator.WorldCorruptionReport report;
    private final Runnable onProceedToWorld;
    private final AtomicInteger processedCount = new AtomicInteger(0);
    private final AtomicInteger totalCount = new AtomicInteger(1);
    private final AtomicInteger repairedLiveCount = new AtomicInteger(0);
    private final AtomicInteger failedLiveCount = new AtomicInteger(0);
    private final AtomicReference<String> currentLabel = new AtomicReference<>("");
    private final AtomicReference<DataRepairAiCoordinator.WorldRepairSummary> finalSummary = new AtomicReference<>(null);
    private volatile Stage stage = Stage.CONFIRM;
    private float visualProgress = 0.0f;
    public JZWorldRepairScreen(
            Screen parentScreen,
            String worldName,
            DataRepairAiCoordinator.WorldCorruptionReport report,
            Runnable onProceedToWorld) {
        super(Component.literal(JZLocale.tr("jz.repair.title")));
        this.parentScreen = parentScreen;
        this.worldName = worldName != null ? worldName : "";
        this.report = report;
        this.onProceedToWorld = onProceedToWorld;
    }

    @Override
    protected void init() {
        rebuildButtons();
    }

    private void rebuildButtons() {
        clearWidgets();
        int cx = this.width / 2;
        int btnY = this.height / 2 + 64;
        int btnW = 154;
        int btnH = 22;

        if (stage == Stage.CONFIRM) {
            addRenderableWidget(Button.builder(Component.literal(JZLocale.tr("jz.repair.btn.start")), b -> startRepair())
                    .bounds(cx - btnW - 8, btnY, btnW, btnH).build());
            addRenderableWidget(Button.builder(Component.literal(JZLocale.tr("jz.repair.btn.cancel")), b -> onClose())
                    .bounds(cx + 8, btnY, btnW, btnH).build());
        } else if (stage == Stage.SUMMARY) {
            addRenderableWidget(Button.builder(Component.literal(JZLocale.tr("jz.repair.btn.enter")), b -> {
                if (onProceedToWorld != null) {
                    onProceedToWorld.run();
                } else {
                    onClose();
                }
            }).bounds(cx - btnW - 8, btnY, btnW, btnH).build());
            addRenderableWidget(Button.builder(Component.literal(JZLocale.tr("jz.repair.btn.back")), b -> onClose())
                    .bounds(cx + 8, btnY, btnW, btnH).build());
        }
    }

    private void startRepair() {
        if (stage != Stage.CONFIRM) return;
        stage = Stage.REPAIRING;
        visualProgress = 0.0f;
        processedCount.set(0);
        totalCount.set(Math.max(1, report.damagedFiles().size()));
        repairedLiveCount.set(0);
        failedLiveCount.set(0);
        rebuildButtons();

        Thread worker = new Thread(() -> {
            DataRepairAiCoordinator.WorldRepairSummary summary =
                    DataRepairAiCoordinator.getInstance().repairWorldFolderWithProgress(report,
                            (done, total, rep, fail, label) -> {
                                processedCount.set(done);
                                totalCount.set(Math.max(1, total));
                                repairedLiveCount.set(rep);
                                failedLiveCount.set(fail);
                                currentLabel.set(label != null ? label : "");
                            });
            finalSummary.set(summary);
            if (this.minecraft != null) {
                this.minecraft.execute(() -> {
                    stage = Stage.SUMMARY;
                    visualProgress = 1.0f;
                    rebuildButtons();
                });
            }
        }, "JingZero-WorldRepairWorker");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);

        int cardW = Math.min(460, this.width - 40);
        int cardH = 220;
        int left = (this.width - cardW) / 2;
        int top = (this.height - cardH) / 2 - 10;
        int right = left + cardW;
        int bottom = top + cardH;

        // Card backdrop & subtle border
        g.fill(left, top, right, bottom, 0xEC0C1420);
        g.fill(left, top, right, top + 2, 0xFF00C8FF);
        g.fill(left, bottom - 1, right, bottom, 0xFF284664);
        g.fill(left, top, left + 1, bottom, 0xFF284664);
        g.fill(right - 1, top, right, bottom, 0xFF284664);

        int cx = this.width / 2;
        g.drawCenteredString(this.font, JZLocale.tr("jz.repair.title"), cx, top + 14, 0xFF00E5FF);
        g.drawCenteredString(this.font, worldName, cx, top + 30, 0xFFDCE6F2);

        if (stage == Stage.CONFIRM) {
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.confirm.line1"), cx, top + 58, 0xFFFFCC66);
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.confirm.line2"), cx, top + 74, 0xFFE2E8F0);
            String stats = JZLocale.tr("jz.repair.confirm.stats",
                    report.corruptedChunksDetected(), report.corruptedDatFiles(), report.damagedFiles().size());
            g.drawCenteredString(this.font, stats, cx, top + 104, 0xFF94A3B8);
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.confirm.quarantine"), cx, top + 122, 0xFF64D2FF);
        } else if (stage == Stage.REPAIRING) {
            float target = (float) processedCount.get() / (float) Math.max(1, totalCount.get());
            visualProgress += (target - visualProgress) * 0.22f;
            int barL = left + 28;
            int barR = right - 28;
            int barT = top + 78;
            int barB = barT + 18;
            g.fill(barL, barT, barR, barB, 0xFF162233);
            int fillW = Math.max(0, Math.round((barR - barL - 2) * Math.max(0f, Math.min(1f, visualProgress))));
            if (fillW > 0) {
                g.fill(barL + 1, barT + 1, barL + 1 + fillW, barB - 1, 0xFF00B8FF);
            }
            int pct = Math.round(Math.max(0f, Math.min(1f, visualProgress)) * 100f);
            g.drawCenteredString(this.font, pct + "%", cx, barT + 5, 0xFFFFFFFF);
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.progress.file", currentLabel.get()), cx, barB + 14, 0xFFB0C4DE);
            g.drawCenteredString(this.font,
                    JZLocale.tr("jz.repair.progress.counts", repairedLiveCount.get(), failedLiveCount.get()),
                    cx, barB + 32, 0xFF7DD3FC);
        } else {
            DataRepairAiCoordinator.WorldRepairSummary s = finalSummary.get();
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.summary.done"), cx, top + 54, 0xFF4ADE80);
            if (s != null) {
                g.drawCenteredString(this.font,
                        JZLocale.tr("jz.repair.summary.chunks", s.repairedChunks(), s.totalChunks()),
                        cx, top + 78, 0xFFFFFFFF);
                g.drawCenteredString(this.font,
                        JZLocale.tr("jz.repair.summary.dats", s.repairedDatFiles(), s.nanScrubbed()),
                        cx, top + 96, 0xFFCBD5E1);
                g.drawCenteredString(this.font,
                        JZLocale.tr("jz.repair.summary.time", s.unrecoverableChunks(), s.elapsedMs()),
                        cx, top + 114, 0xFF94A3B8);
            }
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return stage != Stage.REPAIRING;
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parentScreen);
        }
    }

    private enum Stage {
        CONFIRM,
        REPAIRING,
        SUMMARY
    }
}
