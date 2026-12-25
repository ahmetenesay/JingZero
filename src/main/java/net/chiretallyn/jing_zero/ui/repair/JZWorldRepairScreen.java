package net.chiretallyn.jing_zero.ui.repair;

import net.chiretallyn.jing_zero.repair.DataRepairAiCoordinator;
import net.chiretallyn.jing_zero.repair.DataRepairAiCoordinator.UnknownModDataAction;
import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.JZUiAnimator;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <h1>JZWorldRepairScreen</h1>
 * Unified 2-step Skia World &amp; Chunk Repair screen styled strictly with {@link JZVideoPalette}
 * over the standard Minecraft dirt background:
 * <ol>
 *   <li><b>Step 1 — Unified Setup Panel:</b> Displays corruption &amp; missing-mod telemetry cards,
 *       the unknown-mod data policy selector (<b>Archive &amp; Backup</b> vs. <b>Delete</b>),
 *       report toggle, quarantine notice, and Start/Cancel actions all in one single panel.</li>
 *   <li><b>Step 2 — Progress &amp; Completion:</b> Live animated shimmer progress bar, active file/step
 *       label, compact 2-line live log, real-time counters, and seamless in-place completion summary
 *       with Enter World / Open Backup Folder / Back actions.</li>
 * </ol>
 */
public final class JZWorldRepairScreen extends Screen {

    private static final int COL_EMERALD = 0xFF34D399;
    private static final int COL_AMBER = 0xFFF5B841;
    private static final int COL_CORAL = 0xFFF87171;
    private static final int COL_CYAN = 0xFF4FD1FF;
    private static final int COL_TEXT_BRIGHT = 0xFFDCE6F2;
    private static final int COL_TEXT_MUTED = 0xFF94A3B8;

    private final Screen parentScreen;
    private final String worldName;
    private final DataRepairAiCoordinator.WorldCorruptionReport report;
    private final Runnable onProceedToWorld;
    private final AtomicInteger modEntriesLiveCount = new AtomicInteger(0);
    private final AtomicLong nanLiveCount = new AtomicLong(0L);
    private final AtomicReference<String> logLine0 = new AtomicReference<>("");
    private final AtomicReference<String> logLine1 = new AtomicReference<>("");

    private final AtomicInteger processedCount = new AtomicInteger(0);
    private final AtomicInteger totalCount = new AtomicInteger(1);
    private final AtomicInteger repairedLiveCount = new AtomicInteger(0);
    private final AtomicInteger failedLiveCount = new AtomicInteger(0);
    private volatile Stage stage = Stage.SETUP;
    private volatile boolean completed = false;
    private final AtomicReference<String> currentLabel = new AtomicReference<>("");
    private UnknownModDataAction modAction = UnknownModDataAction.ARCHIVE;
    private boolean saveReport = true;
    private final AtomicReference<DataRepairAiCoordinator.WorldRepairSummary> finalSummary = new AtomicReference<>(null);

    private float visualProgress = 0.0f;
    private float shimmerPhase = 0.0f;
    private float hoverStart = 0.0f;
    private float hoverCancel = 0.0f;
    private float hoverArchive = 0.0f;
    private float hoverDelete = 0.0f;
    private float hoverEnter = 0.0f;
    private float hoverOpenFolder = 0.0f;
    private float hoverBack = 0.0f;
    private float hoverReport = 0.0f;
    private long lastFrameNanos = 0L;

    // Cached interactive hit boxes (recomputed each frame for exact click parity)
    private final float[] rectArchive = new float[4];
    private final float[] rectDelete = new float[4];
    private final float[] rectReport = new float[4];
    private final float[] rectStart = new float[4];
    private final float[] rectCancel = new float[4];
    private final float[] rectEnter = new float[4];
    private final float[] rectOpenFolder = new float[4];
    private final float[] rectBack = new float[4];

    public JZWorldRepairScreen(
            Screen parentScreen,
            String worldName,
            DataRepairAiCoordinator.WorldCorruptionReport report,
            Runnable onProceedToWorld) {
        super(Component.literal(JZLocale.tr("jz.repair.title")));
        this.parentScreen = parentScreen;
        this.worldName = (worldName != null && !worldName.isBlank()) ? worldName : "World";
        this.report = report;
        this.onProceedToWorld = onProceedToWorld;
    }

    private static boolean hit(float[] r, double mx, double my) {
        return r[2] > 0f && r[3] > 0f
                && mx >= r[0] && mx <= r[0] + r[2]
                && my >= r[1] && my <= r[1] + r[3];
    }

    private static void setRect(float[] r, float x, float y, float w, float h) {
        r[0] = x;
        r[1] = y;
        r[2] = w;
        r[3] = h;
    }

    private static String middleTruncate(String s, int maxChars) {
        if (s == null || s.length() <= maxChars || maxChars < 8) {
            return s != null ? s : "";
        }
        int keepLeft = (maxChars - 3) / 2;
        int keepRight = maxChars - 3 - keepLeft;
        return s.substring(0, keepLeft) + "..." + s.substring(s.length() - keepRight);
    }

    private void pushLog(String line) {
        if (line == null || line.isBlank()) return;
        String prev = logLine1.get();
        if (!line.equals(prev)) {
            logLine0.set(prev);
            logLine1.set(line);
        }
    }

    private void startRepair() {
        if (stage != Stage.SETUP) return;
        stage = Stage.PROGRESS;
        completed = false;
        visualProgress = 0.0f;
        processedCount.set(0);
        int estTotal = Math.max(1, report.damagedFiles().size() + (report.hasMissingModData() ? 1 : 0));
        totalCount.set(estTotal);
        repairedLiveCount.set(0);
        failedLiveCount.set(0);
        modEntriesLiveCount.set(0);
        nanLiveCount.set(0L);
        logLine0.set("");
        logLine1.set(JZLocale.tr("jz.repair.log.started"));

        final UnknownModDataAction chosenAction = this.modAction;
        final boolean chosenReport = this.saveReport;

        Thread worker = new Thread(() -> {
            DataRepairAiCoordinator.WorldRepairSummary summary =
                    DataRepairAiCoordinator.getInstance().repairWorldFolderWithProgress(
                            report, chosenAction, chosenReport,
                            (done, total, rep, fail, modEntries, nanFixed, label) -> {
                                processedCount.set(done);
                                totalCount.set(Math.max(1, total));
                                repairedLiveCount.set(rep);
                                failedLiveCount.set(fail);
                                modEntriesLiveCount.set(modEntries);
                                nanLiveCount.set(nanFixed);
                                String cleanLabel = label != null ? label : "";
                                currentLabel.set(cleanLabel);
                                if (!cleanLabel.isEmpty()) {
                                    pushLog(cleanLabel + "  •  " + JZLocale.tr("jz.repair.log.counts_short", rep, fail));
                                }
                            });
            finalSummary.set(summary);
            if (summary != null) {
                pushLog(summary.unknownModDataArchived()
                        ? JZLocale.tr("jz.repair.log.mod_archived", summary.missingModNamespacesHandled())
                        : (summary.missingModNamespacesHandled() > 0
                        ? JZLocale.tr("jz.repair.log.mod_deleted", summary.missingModNamespacesHandled())
                        : JZLocale.tr("jz.repair.summary.done")));
            }
            if (this.minecraft != null) {
                this.minecraft.execute(() -> {
                    visualProgress = 1.0f;
                    completed = true;
                });
            } else {
                completed = true;
            }
        }, "JingZero-WorldRepairWorker");
        worker.setDaemon(true);
        worker.start();
    }

    private void openQuarantineFolder() {
        try {
            Path dir = (finalSummary.get() != null && finalSummary.get().quarantineDir() != null)
                    ? finalSummary.get().quarantineDir()
                    : (report.worldFolder() != null ? report.worldFolder().resolve("jingzero_quarantine") : null);
            if (dir != null) {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                }
                Util.getPlatform().openFile(dir.toFile());
            }
        } catch (Throwable ignored) {
        }
    }

    private void enterWorld() {
        if (onProceedToWorld != null) {
            onProceedToWorld.run();
        } else {
            onClose();
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (stage == Stage.SETUP) {
            if (hit(rectArchive, mouseX, mouseY)) {
                modAction = UnknownModDataAction.ARCHIVE;
                return true;
            }
            if (hit(rectDelete, mouseX, mouseY)) {
                modAction = UnknownModDataAction.DELETE;
                return true;
            }
            if (hit(rectReport, mouseX, mouseY)) {
                saveReport = !saveReport;
                return true;
            }
            if (hit(rectStart, mouseX, mouseY)) {
                startRepair();
                return true;
            }
            if (hit(rectCancel, mouseX, mouseY)) {
                onClose();
                return true;
            }
        } else if (stage == Stage.PROGRESS && completed) {
            if (hit(rectEnter, mouseX, mouseY)) {
                enterWorld();
                return true;
            }
            if (hit(rectOpenFolder, mouseX, mouseY)) {
                openQuarantineFolder();
                return true;
            }
            if (hit(rectBack, mouseX, mouseY)) {
                onClose();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (stage == Stage.SETUP) {
            if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_A) {
                modAction = UnknownModDataAction.ARCHIVE;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_D) {
                modAction = UnknownModDataAction.DELETE;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                startRepair();
                return true;
            }
        } else if (stage == Stage.PROGRESS && completed) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                enterWorld();
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Keep standard Minecraft dirt background behind the unified window
        renderBackground(g);

        long now = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastFrameNanos, now);
        lastFrameNanos = now;
        shimmerPhase = (shimmerPhase + dtSec * 1.15f) % 1.0f;

        if (stage == Stage.PROGRESS) {
            float target = completed
                    ? 1.0f
                    : (float) processedCount.get() / (float) Math.max(1, totalCount.get());
            visualProgress = JZUiAnimator.approach(visualProgress, Math.max(0.0f, Math.min(1.0f, target)), dtSec, 10.0f);
        }

        float cardW = Math.min(548.0f, Math.max(320.0f, this.width - 24.0f));
        float desiredH = (stage == Stage.SETUP) ? 298.0f : 236.0f;
        float cardH = Math.min(desiredH, Math.max(198.0f, this.height - 16.0f));
        float left = (this.width - cardW) * 0.5f;
        float top = (this.height - cardH) * 0.5f;

        // Reset hit boxes
        setRect(rectArchive, 0, 0, 0, 0);
        setRect(rectDelete, 0, 0, 0, 0);
        setRect(rectReport, 0, 0, 0, 0);
        setRect(rectStart, 0, 0, 0, 0);
        setRect(rectCancel, 0, 0, 0, 0);
        setRect(rectEnter, 0, 0, 0, 0);
        setRect(rectOpenFolder, 0, 0, 0, 0);
        setRect(rectBack, 0, 0, 0, 0);

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            renderSkiaPanel(skia, left, top, cardW, cardH, mouseX, mouseY, dtSec);
        } else {
            renderFallbackPanel(g, Math.round(left), Math.round(top), Math.round(cardW), Math.round(cardH), mouseX, mouseY);
        }
    }

    private void renderSkiaPanel(
            Skia2DRenderer skia, float left, float top, float cardW, float cardH,
            int mouseX, int mouseY, float dtSec) {
        float right = left + cardW;
        float bottom = top + cardH;
        float padX = 16.0f;
        float innerW = cardW - padX * 2.0f;

        // Soft ambient dirt dim veil + outer shadow + Dark Diamond Blue shell
        skia.drawVectorRect(0, 0, this.width, this.height, 0x5500000F);
        skia.drawVectorCard(left, top, cardW, cardH, 9.0f,
                JZVideoPalette.PALETTE_000722, JZVideoPalette.PALETTE_655D53, 1.35f, true);
        skia.drawVectorRoundRectOutline(left + 1.5f, top + 1.5f, cardW - 3.0f, cardH - 3.0f, 8.0f,
                JZVideoPalette.PALETTE_003464, 0.9f);

        // Header strip
        float headerH = 44.0f;
        skia.drawVectorRoundRect(left + 2.0f, top + 2.0f, cardW - 4.0f, headerH, 7.0f, JZVideoPalette.PALETTE_001D45);
        skia.drawVectorRect(left + 2.0f, top + headerH - 6.0f, cardW - 4.0f, 8.0f, JZVideoPalette.PALETTE_001D45);
        int topAccent = (stage == Stage.PROGRESS && completed) ? COL_EMERALD : COL_CYAN;
        skia.drawVectorRoundRect(left + 10.0f, top + 1.0f, cardW - 20.0f, 2.5f, 1.25f, topAccent);
        skia.drawVectorLine(left + 12.0f, top + headerH + 2.0f, right - 12.0f, top + headerH + 2.0f, JZVideoPalette.PALETTE_655D53, 1.0f);

        // Header vector emblem (shield/warning/check)
        float iconCx = left + padX + 12.0f;
        float iconCy = top + 24.0f;
        int emblemColor = (stage == Stage.PROGRESS && completed) ? COL_EMERALD
                : (stage == Stage.PROGRESS ? COL_CYAN : COL_AMBER);
        skia.drawVectorCircle(iconCx, iconCy, 12.0f, JZVideoPalette.PALETTE_00082E, emblemColor, 1.4f);
        if (stage == Stage.PROGRESS && completed) {
            skia.drawVectorLine(iconCx - 4.5f, iconCy + 0.2f, iconCx - 1.2f, iconCy + 3.5f, COL_EMERALD, 2.0f);
            skia.drawVectorLine(iconCx - 1.2f, iconCy + 3.5f, iconCx + 5.0f, iconCy - 3.6f, COL_EMERALD, 2.0f);
        } else if (stage == Stage.PROGRESS) {
            float ang = shimmerPhase * (float) (Math.PI * 2.0);
            float dx = (float) Math.cos(ang) * 5.2f;
            float dy = (float) Math.sin(ang) * 5.2f;
            skia.drawVectorCircle(iconCx + dx, iconCy + dy, 2.1f, COL_CYAN, 0, 0f);
            skia.drawVectorCircle(iconCx - dx, iconCy - dy, 1.6f, JZVideoPalette.PALETTE_17458F, 0, 0f);
        } else {
            skia.drawVectorLine(iconCx, iconCy - 5.0f, iconCx, iconCy + 1.2f, COL_AMBER, 2.0f);
            skia.drawVectorCircle(iconCx, iconCy + 4.4f, 1.35f, COL_AMBER, 0, 0f);
        }

        // Title & world name badge chip
        float titleX = left + padX + 31.0f;
        String title = skia.truncateToWidth(JZLocale.tr("jz.repair.title"), Math.max(100.0f, cardW - 228.0f), true);
        skia.drawText(title, titleX, top + 10.0f, COL_TEXT_BRIGHT, true, true);

        String worldBadgeText = skia.truncateToWidth(worldName, 160.0f, false);
        float badgeW = Math.min(180.0f, skia.measureTextWidth(worldBadgeText, false) + 14.0f);
        skia.drawVectorCard(titleX, top + 24.0f, badgeW, 14.0f, 3.5f,
                JZVideoPalette.PALETTE_000E3C, JZVideoPalette.PALETTE_003D7C, 0.9f, false);
        skia.drawText(worldBadgeText, titleX + 7.0f, top + 27.0f, JZVideoPalette.PALETTE_8D8477, false, true);

        // Right-aligned compact 2-step indicator
        float stepPillH = 16.0f;
        String s1Text = "1. " + JZLocale.tr("jz.repair.step.setup");
        String s2Text = "2. " + JZLocale.tr("jz.repair.step.progress");
        float s1W = Math.max(58.0f, skia.measureTextWidth(s1Text, true) + 14.0f);
        float s2W = Math.max(58.0f, skia.measureTextWidth(s2Text, true) + 14.0f);
        float s2X = right - padX - s2W;
        float s1X = s2X - 10.0f - s1W;
        float sY = top + 16.0f;
        boolean onStep1 = (stage == Stage.SETUP);

        skia.drawVectorCard(s1X, sY, s1W, stepPillH, 4.0f,
                onStep1 ? JZVideoPalette.PALETTE_00285F : JZVideoPalette.PALETTE_000B2D,
                onStep1 ? COL_CYAN : COL_EMERALD, onStep1 ? 1.2f : 0.9f, false);
        skia.drawCenteredText(s1Text, s1X + s1W * 0.5f, sY + 4.0f,
                onStep1 ? COL_TEXT_BRIGHT : COL_EMERALD, true, true);

        skia.drawVectorLine(s1X + s1W + 2.0f, sY + stepPillH * 0.5f, s2X - 2.0f, sY + stepPillH * 0.5f,
                onStep1 ? JZVideoPalette.PALETTE_655D53 : COL_CYAN, 1.2f);

        skia.drawVectorCard(s2X, sY, s2W, stepPillH, 4.0f,
                !onStep1 ? (completed ? 0xFF0B352D : JZVideoPalette.PALETTE_00285F) : JZVideoPalette.PALETTE_00082E,
                !onStep1 ? (completed ? COL_EMERALD : COL_CYAN) : JZVideoPalette.PALETTE_585349,
                !onStep1 ? 1.2f : 0.85f, false);
        skia.drawCenteredText(s2Text, s2X + s2W * 0.5f, sY + 4.0f,
                !onStep1 ? (completed ? COL_EMERALD : COL_TEXT_BRIGHT) : COL_TEXT_MUTED, true, true);

        if (stage == Stage.SETUP) {
            renderSetupBodySkia(skia, left + padX, top + headerH + 10.0f, innerW, bottom - (top + headerH + 10.0f),
                    mouseX, mouseY, dtSec);
        } else {
            renderProgressBodySkia(skia, left + padX, top + headerH + 12.0f, innerW, bottom - (top + headerH + 12.0f),
                    mouseX, mouseY, dtSec);
        }
    }

    private void renderSetupBodySkia(
            Skia2DRenderer skia, float x, float y, float w, float availH,
            int mouseX, int mouseY, float dtSec) {
        // 1. Short contextual headline
        String headline = report.hasMissingModData() && report.hasCorruption()
                ? JZLocale.tr("jz.repair.setup.both")
                : (report.hasMissingModData()
                ? JZLocale.tr("jz.repair.setup.mods_only")
                : JZLocale.tr("jz.repair.confirm.line1"));
        skia.drawText(skia.truncateToWidth(headline, w, false), x + 2.0f, y, COL_AMBER, true, true);

        // 2. 4-card telemetry stats row
        float statY = y + 16.0f;
        float statGap = 8.0f;
        float statW = (w - statGap * 3.0f) * 0.25f;
        float statH = 42.0f;
        drawMetricCard(skia, x, statY, statW, statH,
                String.valueOf(report.corruptedChunksDetected()), JZLocale.tr("jz.repair.metric.chunks"),
                report.corruptedChunksDetected() > 0 ? COL_AMBER : COL_TEXT_MUTED);
        drawMetricCard(skia, x + (statW + statGap), statY, statW, statH,
                String.valueOf(report.corruptedDatFiles()), JZLocale.tr("jz.repair.metric.dats"),
                report.corruptedDatFiles() > 0 ? COL_CORAL : COL_TEXT_MUTED);
        drawMetricCard(skia, x + (statW + statGap) * 2.0f, statY, statW, statH,
                String.valueOf(report.damagedFiles().size()), JZLocale.tr("jz.repair.metric.files"),
                !report.damagedFiles().isEmpty() ? COL_CYAN : COL_TEXT_MUTED);
        int modCount = report.missingModNamespaces().size();
        drawMetricCard(skia, x + (statW + statGap) * 3.0f, statY, statW, statH,
                String.valueOf(modCount), JZLocale.tr("jz.repair.metric.missing_mods"),
                modCount > 0 ? COL_AMBER : COL_EMERALD);

        // 3. Unknown / Missing Mod Data Policy Section (inline inside same panel!)
        float modSecY = statY + statH + 12.0f;
        String modHeader = JZLocale.tr("jz.repair.mods.header");
        skia.drawText(modHeader, x + 2.0f, modSecY, COL_TEXT_BRIGHT, true, true);
        if (report.hasMissingModData()) {
            List<String> nsList = report.missingModNamespaces();
            String nsPreview = String.join(", ", nsList.subList(0, Math.min(3, nsList.size())));
            if (nsList.size() > 3) nsPreview += " +" + (nsList.size() - 3);
            String badge = nsPreview + " (" + report.unknownModEntriesCount() + ")";
            float bw = Math.min(w * 0.55f, skia.measureTextWidth(badge, false) + 12.0f);
            skia.drawVectorCard(x + w - bw, modSecY - 2.0f, bw, 13.5f, 3.0f,
                    JZVideoPalette.PALETTE_001352, COL_AMBER, 0.85f, false);
            skia.drawCenteredText(skia.truncateToWidth(badge, bw - 8.0f, false),
                    x + w - bw * 0.5f, modSecY + 1.0f, COL_AMBER, false, true);
        } else {
            String noneText = JZLocale.tr("jz.repair.mods.none");
            skia.drawText(skia.truncateToWidth(noneText, w * 0.55f, false),
                    x + w - skia.measureTextWidth(skia.truncateToWidth(noneText, w * 0.55f, false), false),
                    modSecY, COL_EMERALD, false, true);
        }

        float optY = modSecY + 16.0f;
        float optGap = 10.0f;
        float optW = (w - optGap) * 0.5f;
        float optH = Math.min(68.0f, Math.max(52.0f, availH - 134.0f));

        // Option A: Archive & Backup (Recommended)
        setRect(rectArchive, x, optY, optW, optH);
        boolean hovArch = hit(rectArchive, mouseX, mouseY);
        hoverArchive = JZUiAnimator.approach(hoverArchive, hovArch ? 1.0f : 0.0f, dtSec, 15.0f);
        drawRadioOptionCard(skia, x, optY, optW, optH,
                modAction == UnknownModDataAction.ARCHIVE, hoverArchive,
                JZLocale.tr("jz.repair.mods.archive.title"),
                JZLocale.tr("jz.repair.mods.archive.desc"),
                true);

        // Option B: Delete
        float delX = x + optW + optGap;
        setRect(rectDelete, delX, optY, optW, optH);
        boolean hovDel = hit(rectDelete, mouseX, mouseY);
        hoverDelete = JZUiAnimator.approach(hoverDelete, hovDel ? 1.0f : 0.0f, dtSec, 15.0f);
        drawRadioOptionCard(skia, delX, optY, optW, optH,
                modAction == UnknownModDataAction.DELETE, hoverDelete,
                JZLocale.tr("jz.repair.mods.delete.title"),
                JZLocale.tr("jz.repair.mods.delete.desc"),
                false);

        // 4. Compact report toggle + quarantine notice row
        float utilY = optY + optH + 10.0f;
        String repLabel = JZLocale.tr("jz.repair.opt.save_report");
        float repW = Math.min(w * 0.48f, skia.measureTextWidth(repLabel, false) + 28.0f);
        float repH = 20.0f;
        setRect(rectReport, x, utilY, repW, repH);
        hoverReport = JZUiAnimator.approach(hoverReport, hit(rectReport, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);
        skia.drawVectorCard(x, utilY, repW, repH, 4.0f,
                JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B2D, JZVideoPalette.PALETTE_001352, JZUiAnimator.smoothstep(hoverReport)),
                saveReport ? COL_CYAN : JZVideoPalette.PALETTE_655D53, 0.9f, false);
        // Checkbox square
        float cbX = x + 6.0f;
        float cbY = utilY + 4.5f;
        skia.drawVectorCard(cbX, cbY, 11.0f, 11.0f, 2.5f,
                saveReport ? JZVideoPalette.PALETTE_003D7C : JZVideoPalette.PALETTE_00082E,
                saveReport ? COL_CYAN : JZVideoPalette.PALETTE_7A7164, 1.0f, false);
        if (saveReport) {
            skia.drawVectorLine(cbX + 2.4f, cbY + 5.6f, cbX + 4.6f, cbY + 7.9f, COL_TEXT_BRIGHT, 1.6f);
            skia.drawVectorLine(cbX + 4.6f, cbY + 7.9f, cbX + 8.6f, cbY + 3.0f, COL_TEXT_BRIGHT, 1.6f);
        }
        skia.drawText(skia.truncateToWidth(repLabel, repW - 24.0f, false), x + 21.0f, utilY + 6.0f, COL_TEXT_BRIGHT, false, true);

        // Quarantine info note (right of checkbox)
        float qX = x + repW + 10.0f;
        float qW = Math.max(40.0f, (x + w) - qX);
        String qText = skia.truncateToWidth(JZLocale.tr("jz.repair.confirm.quarantine_short"), qW - 6.0f, false);
        skia.drawText(qText, qX + (qW - skia.measureTextWidth(qText, false)), utilY + 6.0f, 0xFF7DD3FC, false, true);

        // 5. Action Buttons row (bottom, crisp centered Skia text)
        float btnH = 24.0f;
        float btnY = y + availH - btnH - 12.0f;
        float btnW = Math.min(180.0f, (w - 14.0f) * 0.5f);
        float startX = x + w * 0.5f - btnW - 7.0f;
        float cancelX = x + w * 0.5f + 7.0f;

        setRect(rectStart, startX, btnY, btnW, btnH);
        setRect(rectCancel, cancelX, btnY, btnW, btnH);
        hoverStart = JZUiAnimator.approach(hoverStart, hit(rectStart, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);
        hoverCancel = JZUiAnimator.approach(hoverCancel, hit(rectCancel, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);

        drawSkiaButton(skia, startX, btnY, btnW, btnH, JZLocale.tr("jz.repair.btn.start"), hoverStart, true);
        drawSkiaButton(skia, cancelX, btnY, btnW, btnH, JZLocale.tr("jz.repair.btn.cancel"), hoverCancel, false);
    }

    private void renderProgressBodySkia(
            Skia2DRenderer skia, float x, float y, float w, float availH,
            int mouseX, int mouseY, float dtSec) {
        // 1. Animated progress bar with shimmer sweep
        float barH = 20.0f;
        float barY = y + 6.0f;
        skia.drawVectorCard(x, barY, w, barH, 6.0f,
                JZVideoPalette.PALETTE_000B2D, completed ? COL_EMERALD : JZVideoPalette.PALETTE_003D7C, 1.15f, false);

        float clampedP = Math.max(0.0f, Math.min(1.0f, visualProgress));
        float innerBarW = Math.max(0.0f, (w - 4.0f) * clampedP);
        if (innerBarW > 2.0f) {
            int fillCol = completed ? 0xFF10B981 : JZVideoPalette.PALETTE_17458F;
            skia.drawVectorRoundRect(x + 2.0f, barY + 2.0f, innerBarW, barH - 4.0f, 4.5f, fillCol);
            if (!completed && innerBarW > 28.0f) {
                float shimW = Math.min(64.0f, innerBarW * 0.45f);
                float shimX = x + 2.0f + (innerBarW - shimW) * shimmerPhase;
                skia.drawVectorRoundRect(shimX, barY + 2.0f, shimW, barH - 4.0f, 4.0f, 0x484FD1FF);
            }
        }
        int pct = Math.round(clampedP * 100.0f);
        String barText = completed ? ("100%  •  " + JZLocale.tr("jz.repair.summary.done")) : (pct + "%");
        skia.drawCenteredText(barText, x + w * 0.5f, barY + 6.0f, 0xFFFFFFFF, true, true);

        if (!completed) {
            // Live active file label
            String activeFile = middleTruncate(currentLabel.get(), 58);
            String procText = JZLocale.tr("jz.repair.progress.file", activeFile.isEmpty() ? "..." : activeFile);
            skia.drawText(skia.truncateToWidth(procText, w, false), x + 2.0f, barY + barH + 10.0f, COL_TEXT_BRIGHT, false, true);

            // Live 4-card counters
            float cY = barY + barH + 28.0f;
            float gap = 8.0f;
            float cW = (w - gap * 3.0f) * 0.25f;
            float cH = 38.0f;
            drawMetricCard(skia, x, cY, cW, cH,
                    String.valueOf(repairedLiveCount.get()), JZLocale.tr("jz.repair.live.repaired"), COL_EMERALD);
            drawMetricCard(skia, x + (cW + gap), cY, cW, cH,
                    String.valueOf(failedLiveCount.get()), JZLocale.tr("jz.repair.live.failed"),
                    failedLiveCount.get() > 0 ? COL_CORAL : COL_TEXT_MUTED);
            drawMetricCard(skia, x + (cW + gap) * 2.0f, cY, cW, cH,
                    String.valueOf(modEntriesLiveCount.get()), JZLocale.tr("jz.repair.live.mod_entries"), COL_AMBER);
            drawMetricCard(skia, x + (cW + gap) * 3.0f, cY, cW, cH,
                    String.valueOf(nanLiveCount.get()), JZLocale.tr("jz.repair.live.nan"), COL_CYAN);

            // Compact 2-line live log strip
            float logY = cY + cH + 12.0f;
            float logH = Math.max(32.0f, availH - (logY - y) - 14.0f);
            skia.drawVectorCard(x, logY, w, logH, 5.0f,
                    JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_585349, 0.9f, false);
            String l0 = logLine0.get();
            String l1 = logLine1.get();
            if (!l0.isEmpty()) {
                skia.drawText(skia.truncateToWidth(l0, w - 16.0f, false), x + 8.0f, logY + 6.0f, COL_TEXT_MUTED, false, true);
            }
            skia.drawText(skia.truncateToWidth(l1.isEmpty() ? "..." : l1, w - 16.0f, false),
                    x + 8.0f, logY + (l0.isEmpty() ? 10.0f : 19.0f), 0xFF7DD3FC, false, true);
        } else {
            // Seamless completion summary inside Step 2!
            DataRepairAiCoordinator.WorldRepairSummary s = finalSummary.get();
            float cY = barY + barH + 14.0f;
            float gap = 8.0f;
            float cW = (w - gap * 3.0f) * 0.25f;
            float cH = 44.0f;
            if (s != null) {
                drawMetricCard(skia, x, cY, cW, cH,
                        s.repairedChunks() + "/" + s.totalChunks(), JZLocale.tr("jz.repair.metric.salvaged"), COL_EMERALD);
                drawMetricCard(skia, x + (cW + gap), cY, cW, cH,
                        String.valueOf(s.repairedDatFiles()), JZLocale.tr("jz.repair.metric.dats_fixed"), COL_CYAN);
                drawMetricCard(skia, x + (cW + gap) * 2.0f, cY, cW, cH,
                        String.valueOf(s.nanScrubbed()), JZLocale.tr("jz.repair.live.nan"), COL_CYAN);
                drawMetricCard(skia, x + (cW + gap) * 3.0f, cY, cW, cH,
                        s.elapsedMs() + " ms", JZLocale.tr("jz.repair.metric.elapsed"),
                        s.unrecoverableChunks() > 0 ? COL_AMBER : JZVideoPalette.PALETTE_8D8477);

                // Outcome badge line (missing mods + optional level.dat_old warning)
                float noteY = cY + cH + 10.0f;
                StringBuilder note = new StringBuilder();
                if (s.missingModNamespacesHandled() > 0) {
                    note.append(s.unknownModDataArchived()
                            ? JZLocale.tr("jz.repair.done.mod_archived", s.missingModNamespacesHandled(), s.unknownModEntriesHandled())
                            : JZLocale.tr("jz.repair.done.mod_deleted", s.missingModNamespacesHandled(), s.unknownModEntriesHandled()));
                } else {
                    note.append(JZLocale.tr("jz.repair.confirm.quarantine_short"));
                }
                if (s.usedLevelDatOldFallback()) {
                    note.append("  •  ").append(JZLocale.tr("jz.repair.done.level_old"));
                }
                int noteCol = s.usedLevelDatOldFallback() ? COL_AMBER : 0xFF7DD3FC;
                skia.drawCenteredText(skia.truncateToWidth(note.toString(), w, false),
                        x + w * 0.5f, noteY, noteCol, false, true);
            }

            // 3 action buttons: Enter World | Open Backup Folder | Back to Menu
            float btnH = 24.0f;
            float btnY = y + availH - btnH - 12.0f;
            float btnGap = 8.0f;
            float btnW = (w - btnGap * 2.0f) / 3.0f;
            float b0 = x;
            float b1 = x + btnW + btnGap;
            float b2 = x + (btnW + btnGap) * 2.0f;

            setRect(rectEnter, b0, btnY, btnW, btnH);
            setRect(rectOpenFolder, b1, btnY, btnW, btnH);
            setRect(rectBack, b2, btnY, btnW, btnH);
            hoverEnter = JZUiAnimator.approach(hoverEnter, hit(rectEnter, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);
            hoverOpenFolder = JZUiAnimator.approach(hoverOpenFolder, hit(rectOpenFolder, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);
            hoverBack = JZUiAnimator.approach(hoverBack, hit(rectBack, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);

            drawSkiaButton(skia, b0, btnY, btnW, btnH, JZLocale.tr("jz.repair.btn.enter"), hoverEnter, true);
            drawSkiaButton(skia, b1, btnY, btnW, btnH, JZLocale.tr("jz.repair.btn.open_backup"), hoverOpenFolder, false);
            drawSkiaButton(skia, b2, btnY, btnW, btnH, JZLocale.tr("jz.repair.btn.back"), hoverBack, false);
        }
    }

    private void drawMetricCard(
            Skia2DRenderer skia, float x, float y, float w, float h,
            String value, String label, int accentColor) {
        skia.drawVectorCard(x, y, w, h, 5.0f,
                JZVideoPalette.PALETTE_000E3C, JZVideoPalette.PALETTE_003464, 1.0f, false);
        skia.drawVectorRoundRect(x + 8.0f, y + 1.0f, w - 16.0f, 1.8f, 0.9f, accentColor);
        skia.drawCenteredBlackText(skia.truncateToWidth(value, w - 8.0f, true),
                x + w * 0.5f, y + 9.0f, accentColor, true);
        skia.drawCenteredText(skia.truncateToWidth(label, w - 6.0f, false),
                x + w * 0.5f, y + h - 14.0f, COL_TEXT_MUTED, false, true);
    }

    private void drawRadioOptionCard(
            Skia2DRenderer skia, float x, float y, float w, float h,
            boolean selected, float hoverAnim,
            String title, String desc, boolean recommended) {
        float ht = JZUiAnimator.smoothstep(hoverAnim);
        int fill = selected
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_001D45, JZVideoPalette.PALETTE_00285F, ht * 0.6f)
                : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B2D, JZVideoPalette.PALETTE_001352, ht);
        int border = selected
                ? (recommended ? COL_CYAN : COL_AMBER)
                : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_585349, JZVideoPalette.PALETTE_003D7C, ht);
        skia.drawVectorCard(x, y, w, h, 6.0f, fill, border, selected ? 1.45f : 1.0f, false);

        // Radio circle
        float rCx = x + 13.0f;
        float rCy = y + 14.5f;
        skia.drawVectorCircle(rCx, rCy, 5.5f, JZVideoPalette.PALETTE_00082E,
                selected ? (recommended ? COL_CYAN : COL_AMBER) : JZVideoPalette.PALETTE_7A7164, 1.2f);
        if (selected) {
            skia.drawVectorCircle(rCx, rCy, 2.7f, recommended ? COL_CYAN : COL_AMBER, 0, 0f);
        }

        // Title + wrapped description (max 2-3 short lines inside card)
        float textX = x + 24.0f;
        float textW = Math.max(40.0f, w - 32.0f);
        skia.drawText(skia.truncateToWidth(title, textW, true), textX, y + 9.5f,
                selected ? COL_TEXT_BRIGHT : JZVideoPalette.PALETTE_8D8477, true, true);

        List<String> lines = skia.wrapLines(desc, w - 20.0f);
        int maxLines = Math.max(1, (int) ((h - 26.0f) / 10.5f));
        for (int i = 0; i < Math.min(lines.size(), maxLines); i++) {
            skia.drawText(lines.get(i), x + 10.0f, y + 25.0f + i * 10.5f,
                    selected ? 0xFFB8C7DB : COL_TEXT_MUTED, false, true);
        }
    }

    private void drawSkiaButton(
            Skia2DRenderer skia, float x, float y, float w, float h,
            String label, float hoverAnim, boolean primary) {
        float ht = JZUiAnimator.smoothstep(hoverAnim);
        int baseFill = primary ? JZVideoPalette.PALETTE_00285F : JZVideoPalette.PALETTE_000B45;
        int hovFill = primary ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_001D45;
        int baseBorder = primary ? JZVideoPalette.PALETTE_003D7D : JZVideoPalette.PALETTE_696259;
        int hovBorder = primary ? COL_CYAN : JZVideoPalette.PALETTE_8D8477;
        skia.drawVectorCard(x, y, w, h, 5.0f,
                JZUiAnimator.lerpArgb(baseFill, hovFill, ht),
                JZUiAnimator.lerpArgb(baseBorder, hovBorder, ht),
                1.0f + 0.55f * ht, false);
        skia.drawCenteredText(skia.truncateToWidth(label, w - 12.0f, true),
                x + w * 0.5f, y + (h - 8.0f) * 0.5f,
                primary ? 0xFFFFFFFF : JZVideoPalette.PALETTE_8D8477, true, true);
    }

    private void renderFallbackPanel(GuiGraphics g, int left, int top, int cardW, int cardH, int mouseX, int mouseY) {
        int right = left + cardW;
        int bottom = top + cardH;
        int cx = left + cardW / 2;
        g.fill(left, top, right, bottom, JZVideoPalette.PALETTE_000722);
        g.fill(left, top, right, top + 2, COL_CYAN);
        g.renderOutline(left, top, cardW, cardH, JZVideoPalette.PALETTE_655D53);
        g.drawCenteredString(this.font, JZLocale.tr("jz.repair.title"), cx, top + 12, COL_CYAN);
        g.drawCenteredString(this.font, worldName, cx, top + 26, COL_TEXT_BRIGHT);

        if (stage == Stage.SETUP) {
            String stats = JZLocale.tr("jz.repair.confirm.stats",
                    report.corruptedChunksDetected(), report.corruptedDatFiles(), report.damagedFiles().size());
            g.drawCenteredString(this.font, stats, cx, top + 56, COL_TEXT_MUTED);
            int btnW = (cardW - 36) / 2;
            int btnY = bottom - 34;
            setRect(rectArchive, left + 12, top + 90, btnW, 28);
            setRect(rectDelete, left + 24 + btnW, top + 90, btnW, 28);
            g.fill(left + 12, top + 90, left + 12 + btnW, top + 118,
                    modAction == UnknownModDataAction.ARCHIVE ? JZVideoPalette.PALETTE_00285F : JZVideoPalette.PALETTE_000B2D);
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.mods.archive.title"), left + 12 + btnW / 2, top + 100, COL_TEXT_BRIGHT);
            g.fill(left + 24 + btnW, top + 90, left + 24 + btnW * 2, top + 118,
                    modAction == UnknownModDataAction.DELETE ? JZVideoPalette.PALETTE_00285F : JZVideoPalette.PALETTE_000B2D);
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.mods.delete.title"), left + 24 + btnW + btnW / 2, top + 100, COL_TEXT_BRIGHT);

            setRect(rectStart, left + 12, btnY, btnW, 22);
            setRect(rectCancel, left + 24 + btnW, btnY, btnW, 22);
            g.fill(left + 12, btnY, left + 12 + btnW, btnY + 22, JZVideoPalette.PALETTE_00285F);
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.btn.start"), left + 12 + btnW / 2, btnY + 7, 0xFFFFFFFF);
            g.fill(left + 24 + btnW, btnY, left + 24 + btnW * 2, btnY + 22, JZVideoPalette.PALETTE_000B45);
            g.drawCenteredString(this.font, JZLocale.tr("jz.repair.btn.cancel"), left + 24 + btnW + btnW / 2, btnY + 7, JZVideoPalette.PALETTE_8D8477);
        } else {
            int barL = left + 20;
            int barR = right - 20;
            int barT = top + 64;
            g.fill(barL, barT, barR, barT + 18, JZVideoPalette.PALETTE_000B2D);
            int fw = Math.round((barR - barL - 2) * Math.max(0f, Math.min(1f, visualProgress)));
            if (fw > 0)
                g.fill(barL + 1, barT + 1, barL + 1 + fw, barT + 17, completed ? COL_EMERALD : JZVideoPalette.PALETTE_17458F);
            g.drawCenteredString(this.font, Math.round(visualProgress * 100f) + "%", cx, barT + 5, 0xFFFFFFFF);
            if (completed) {
                int btnW = (cardW - 40) / 3;
                int btnY = bottom - 34;
                setRect(rectEnter, left + 12, btnY, btnW, 22);
                setRect(rectOpenFolder, left + 20 + btnW, btnY, btnW, 22);
                setRect(rectBack, left + 28 + btnW * 2, btnY, btnW, 22);
                g.fill(left + 12, btnY, left + 12 + btnW, btnY + 22, JZVideoPalette.PALETTE_00285F);
                g.drawCenteredString(this.font, JZLocale.tr("jz.repair.btn.enter"), left + 12 + btnW / 2, btnY + 7, 0xFFFFFFFF);
                g.fill(left + 20 + btnW, btnY, left + 20 + btnW * 2, btnY + 22, JZVideoPalette.PALETTE_000B45);
                g.drawCenteredString(this.font, JZLocale.tr("jz.repair.btn.open_backup"), left + 20 + btnW + btnW / 2, btnY + 7, JZVideoPalette.PALETTE_8D8477);
                g.fill(left + 28 + btnW * 2, btnY, left + 28 + btnW * 3, btnY + 22, JZVideoPalette.PALETTE_000B45);
                g.drawCenteredString(this.font, JZLocale.tr("jz.repair.btn.back"), left + 28 + btnW * 2 + btnW / 2, btnY + 7, JZVideoPalette.PALETTE_8D8477);
            }
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return stage != Stage.PROGRESS || completed;
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parentScreen);
        }
    }

    private enum Stage {
        SETUP,
        PROGRESS
    }
}
