package net.chiretallyn.jing_zero.ui.security;

import net.chiretallyn.jing_zero.safety.security.JZSecurityConfig;
import net.chiretallyn.jing_zero.safety.security.RuntimeExecutionGuard;
import net.chiretallyn.jing_zero.safety.security.SecurityScanService;
import net.chiretallyn.jing_zero.safety.security.SecurityScanService.SecurityFinding;
import net.chiretallyn.jing_zero.safety.security.SecurityScanService.ThreatSeverity;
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

/**
 * Unified single-panel Skia Security Alert &amp; Quarantine Center styled strictly with
 * {@link JZVideoPalette} over the classic Minecraft dirt backdrop.
 */
public final class JZSecurityAlertScreen extends Screen {

    private static final int COL_CRITICAL = 0xFFF87171;
    private static final int COL_HIGH = 0xFFF5B841;
    private static final int COL_MEDIUM = 0xFF4FD1FF;
    private static final int COL_EMERALD = 0xFF34D399;
    private static final int COL_TEXT_BRIGHT = 0xFFDCE6F2;
    private static final int COL_TEXT_MUTED = 0xFF94A3B8;

    private final Screen parentScreen;
    private final float[] rectQuarantine = new float[4];
    private final float[] rectReport = new float[4];
    private final float[] rectIgnore = new float[4];
    private final float[] rectExit = new float[4];
    private final float[] rectTrustBox = new float[4];
    private int selectedIndex = 0;
    private boolean trustPermanently = false;
    private String statusBanner = "";
    private float hoverQuarantine = 0.0f;
    private float hoverReport = 0.0f;
    private float hoverIgnore = 0.0f;
    private float hoverExit = 0.0f;
    private float hoverTrustBox = 0.0f;
    private long lastFrameNanos = 0L;
    private float listX;
    private float listY;
    private float listW;
    private final float rowH = 22.0f;
    private int visibleRows = 4;
    private int listScroll = 0;

    public JZSecurityAlertScreen(Screen parentScreen) {
        super(Component.literal(JZLocale.tr("jz.security.title")));
        this.parentScreen = parentScreen;
    }

    private static void setRect(float[] r, float x, float y, float w, float h) {
        r[0] = x;
        r[1] = y;
        r[2] = w;
        r[3] = h;
    }

    private static boolean hit(float[] r, double mx, double my) {
        return r[2] > 0f && r[3] > 0f && mx >= r[0] && mx <= r[0] + r[2] && my >= r[1] && my <= r[1] + r[3];
    }

    private static int severityColor(ThreatSeverity sev) {
        if (sev == null) return COL_MEDIUM;
        return switch (sev) {
            case CRITICAL -> COL_CRITICAL;
            case HIGH -> COL_HIGH;
            case MEDIUM -> COL_MEDIUM;
            default -> COL_EMERALD;
        };
    }

    private void quarantineSelected() {
        List<SecurityFinding> pending = SecurityScanService.getInstance().getPendingFindings();
        if (pending.isEmpty()) {
            onClose();
            return;
        }
        int idx = Math.max(0, Math.min(selectedIndex, pending.size() - 1));
        SecurityFinding target = pending.get(idx);
        Path dst = SecurityScanService.getInstance().quarantineFinding(target);
        statusBanner = (dst != null)
                ? JZLocale.tr("jz.security.toast.quarantined", dst.getFileName().toString())
                : JZLocale.tr("jz.security.toast.dismissed");
        List<SecurityFinding> after = SecurityScanService.getInstance().getPendingFindings();
        if (after.isEmpty()) {
            onClose();
        } else {
            selectedIndex = Math.min(idx, after.size() - 1);
        }
    }

    private void openReportAndQuarantineDir() {
        try {
            Path rep = SecurityScanService.getInstance().exportSecurityReport();
            Path qRoot = JZSecurityConfig.resolveQuarantineRoot();
            if (!Files.exists(qRoot)) {
                Files.createDirectories(qRoot);
            }
            Util.getPlatform().openFile(qRoot.toFile());
            if (rep != null) {
                statusBanner = JZLocale.tr("jz.security.toast.report_saved", rep.getFileName().toString());
            }
        } catch (Throwable ignored) {
        }
    }

    private void ignoreSelected() {
        List<SecurityFinding> pending = SecurityScanService.getInstance().getPendingFindings();
        if (pending.isEmpty()) {
            onClose();
            return;
        }
        int idx = Math.max(0, Math.min(selectedIndex, pending.size() - 1));
        SecurityScanService.getInstance().dismissFinding(pending.get(idx), trustPermanently);
        List<SecurityFinding> after = SecurityScanService.getInstance().getPendingFindings();
        if (after.isEmpty()) {
            onClose();
        } else {
            selectedIndex = Math.min(idx, after.size() - 1);
        }
    }

    private void closeGameSafely() {
        SecurityScanService.getInstance().exportSecurityReport();
        if (this.minecraft != null) {
            this.minecraft.stop();
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        List<SecurityFinding> pending = SecurityScanService.getInstance().getPendingFindings();
        if (!pending.isEmpty() && listW > 0f
                && mouseX >= listX && mouseX <= listX + listW
                && mouseY >= listY && mouseY <= listY + visibleRows * rowH) {
            int clickedRow = listScroll + (int) ((mouseY - listY) / rowH);
            if (clickedRow >= 0 && clickedRow < pending.size()) {
                selectedIndex = clickedRow;
                return true;
            }
        }
        if (hit(rectTrustBox, mouseX, mouseY)) {
            trustPermanently = !trustPermanently;
            return true;
        }
        if (hit(rectQuarantine, mouseX, mouseY)) {
            quarantineSelected();
            return true;
        }
        if (hit(rectReport, mouseX, mouseY)) {
            openReportAndQuarantineDir();
            return true;
        }
        if (hit(rectIgnore, mouseX, mouseY)) {
            ignoreSelected();
            return true;
        }
        if (hit(rectExit, mouseX, mouseY)) {
            closeGameSafely();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        List<SecurityFinding> pending = SecurityScanService.getInstance().getPendingFindings();
        int maxScroll = Math.max(0, pending.size() - visibleRows);
        if (maxScroll > 0) {
            int step = delta > 0 ? -1 : 1;
            listScroll = Math.max(0, Math.min(maxScroll, listScroll + step));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        List<SecurityFinding> pending = SecurityScanService.getInstance().getPendingFindings();
        if (!pending.isEmpty()) {
            if (keyCode == GLFW.GLFW_KEY_UP) {
                selectedIndex = Math.max(0, selectedIndex - 1);
                if (selectedIndex < listScroll) listScroll = selectedIndex;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_DOWN) {
                selectedIndex = Math.min(pending.size() - 1, selectedIndex + 1);
                if (selectedIndex >= listScroll + visibleRows) listScroll = selectedIndex - visibleRows + 1;
                return true;
            }
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            quarantineSelected();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        List<SecurityFinding> pending = SecurityScanService.getInstance().getPendingFindings();
        if (pending.isEmpty()) {
            onClose();
            return;
        }
        selectedIndex = Math.max(0, Math.min(selectedIndex, pending.size() - 1));

        long now = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastFrameNanos, now);
        lastFrameNanos = now;

        float cardW = Math.min(572.0f, Math.max(340.0f, this.width - 24.0f));
        float cardH = Math.min(314.0f, Math.max(224.0f, this.height - 16.0f));
        float left = (this.width - cardW) * 0.5f;
        float top = (this.height - cardH) * 0.5f;

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            renderSkia(skia, pending, left, top, cardW, cardH, mouseX, mouseY, dtSec);
        } else {
            renderFallback(g, pending, Math.round(left), Math.round(top), Math.round(cardW), Math.round(cardH));
        }
    }

    private void renderSkia(
            Skia2DRenderer skia, List<SecurityFinding> pending,
            float left, float top, float cardW, float cardH,
            int mouseX, int mouseY, float dtSec) {
        float right = left + cardW;
        float bottom = top + cardH;
        float padX = 16.0f;
        float innerW = cardW - padX * 2.0f;
        SecurityFinding sel = pending.get(selectedIndex);
        int accent = severityColor(sel.severity());

        skia.drawVectorRect(0, 0, this.width, this.height, 0x6000000F);
        skia.drawVectorCard(left, top, cardW, cardH, 9.0f,
                JZVideoPalette.PALETTE_000722, JZVideoPalette.PALETTE_655D53, 1.35f, true);
        skia.drawVectorRoundRectOutline(left + 1.5f, top + 1.5f, cardW - 3.0f, cardH - 3.0f, 8.0f,
                JZVideoPalette.PALETTE_003464, 0.9f);

        // Header
        float headerH = 44.0f;
        skia.drawVectorRoundRect(left + 2.0f, top + 2.0f, cardW - 4.0f, headerH, 7.0f, JZVideoPalette.PALETTE_001D45);
        skia.drawVectorRect(left + 2.0f, top + headerH - 6.0f, cardW - 4.0f, 8.0f, JZVideoPalette.PALETTE_001D45);
        skia.drawVectorRoundRect(left + 10.0f, top + 1.0f, cardW - 20.0f, 2.5f, 1.25f, accent);
        skia.drawVectorLine(left + 12.0f, top + headerH + 2.0f, right - 12.0f, top + headerH + 2.0f, JZVideoPalette.PALETTE_655D53, 1.0f);

        // Shield emblem
        float icx = left + padX + 12.0f;
        float icy = top + 24.0f;
        skia.drawVectorCircle(icx, icy, 12.0f, JZVideoPalette.PALETTE_00082E, accent, 1.5f);
        skia.drawVectorLine(icx, icy - 5.2f, icx, icy + 1.2f, accent, 2.1f);
        skia.drawVectorCircle(icx, icy + 4.5f, 1.4f, accent, 0, 0f);

        float titleX = left + padX + 31.0f;
        skia.drawText(skia.truncateToWidth(JZLocale.tr("jz.security.title"), cardW - 210.0f, true),
                titleX, top + 10.0f, COL_TEXT_BRIGHT, true, true);

        String backendStatus = (SecurityScanService.getInstance().isWindowsAmsiActive() ? "AMSI: ON" : "AMSI: HEURISTIC")
                + (RuntimeExecutionGuard.checkJvmtiShieldActive() ? "  •  JVMTI C++20: ON" : "");
        skia.drawText(backendStatus, titleX, top + 26.0f, JZVideoPalette.PALETTE_8D8477, false, true);

        String countBadge = JZLocale.tr("jz.security.badge.count", pending.size());
        float cbW = Math.max(72.0f, skia.measureTextWidth(countBadge, true) + 16.0f);
        skia.drawVectorCard(right - padX - cbW, top + 14.0f, cbW, 18.0f, 4.5f,
                JZVideoPalette.PALETTE_000E3C, accent, 1.15f, false);
        skia.drawCenteredText(countBadge, right - padX - cbW * 0.5f, top + 19.0f, accent, true, true);

        // Findings List (top half of body)
        float bodyY = top + headerH + 10.0f;
        this.listX = left + padX;
        this.listY = bodyY;
        this.listW = innerW;
        this.visibleRows = Math.min(4, Math.max(2, (int) ((cardH - 208.0f) / rowH)));
        float listH = visibleRows * rowH + 4.0f;

        skia.drawVectorCard(listX, listY - 2.0f, listW, listH, 5.5f,
                JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_003464, 1.0f, false);

        for (int i = 0; i < visibleRows; i++) {
            int idx = listScroll + i;
            if (idx >= pending.size()) break;
            SecurityFinding f = pending.get(idx);
            float ry = listY + i * rowH;
            boolean isSel = (idx == selectedIndex);
            int fCol = severityColor(f.severity());
            if (isSel) {
                skia.drawVectorCard(listX + 2.0f, ry, listW - 4.0f, rowH - 1.0f, 4.0f,
                        JZVideoPalette.PALETTE_001D45, fCol, 1.1f, false);
            }
            String sevTag = "[" + f.severity().name() + "]";
            skia.drawText(sevTag, listX + 8.0f, ry + 6.5f, fCol, true, true);
            float tagW = skia.measureTextWidth(sevTag, true) + 14.0f;
            String line = f.sourceName() + "  —  " + f.summary();
            skia.drawText(skia.truncateToWidth(line, listW - tagW - 14.0f, isSel),
                    listX + tagW, ry + 6.5f, isSel ? COL_TEXT_BRIGHT : COL_TEXT_MUTED, isSel, true);
        }

        // Selected Finding Detail Card
        float detY = listY + listH + 6.0f;
        float detH = Math.max(66.0f, (bottom - 68.0f) - detY);
        skia.drawVectorCard(listX, detY, innerW, detH, 6.0f,
                JZVideoPalette.PALETTE_000E3C, JZVideoPalette.PALETTE_585349, 1.0f, false);
        String catTitle = sel.category().name() + "  •  " + sel.sourceName();
        skia.drawText(skia.truncateToWidth(catTitle, innerW - 16.0f, true),
                listX + 8.0f, detY + 7.0f, accent, true, true);

        List<String> wrapped = skia.wrapLines(sel.summary() + " — " + sel.technicalDetail(), innerW - 16.0f);
        int maxDetLines = Math.max(1, (int) ((detH - 24.0f) / 11.0f));
        for (int l = 0; l < Math.min(wrapped.size(), maxDetLines); l++) {
            skia.drawText(wrapped.get(l), listX + 8.0f, detY + 22.0f + l * 11.0f, COL_TEXT_BRIGHT, false, true);
        }

        // Trust SHA-256 checkbox + status toast strip
        float utilY = bottom - 58.0f;
        String trustLabel = JZLocale.tr("jz.security.opt.trust_sha");
        float trustW = Math.min(innerW * 0.54f, skia.measureTextWidth(trustLabel, false) + 28.0f);
        setRect(rectTrustBox, listX, utilY, trustW, 18.0f);
        hoverTrustBox = JZUiAnimator.approach(hoverTrustBox, hit(rectTrustBox, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);
        skia.drawVectorCard(listX, utilY, trustW, 18.0f, 4.0f,
                JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B2D, JZVideoPalette.PALETTE_001352, JZUiAnimator.smoothstep(hoverTrustBox)),
                trustPermanently ? COL_HIGH : JZVideoPalette.PALETTE_655D53, 0.9f, false);
        skia.drawVectorCard(listX + 5.0f, utilY + 3.5f, 11.0f, 11.0f, 2.5f,
                trustPermanently ? JZVideoPalette.PALETTE_003D7C : JZVideoPalette.PALETTE_00082E,
                trustPermanently ? COL_HIGH : JZVideoPalette.PALETTE_7A7164, 1.0f, false);
        if (trustPermanently) {
            skia.drawVectorLine(listX + 7.4f, utilY + 9.0f, listX + 9.6f, utilY + 11.4f, COL_TEXT_BRIGHT, 1.6f);
            skia.drawVectorLine(listX + 9.6f, utilY + 11.4f, listX + 13.5f, utilY + 6.5f, COL_TEXT_BRIGHT, 1.6f);
        }
        skia.drawText(skia.truncateToWidth(trustLabel, trustW - 22.0f, false),
                listX + 20.0f, utilY + 5.0f, COL_TEXT_BRIGHT, false, true);

        String rightInfo = !statusBanner.isEmpty() ? statusBanner : JZLocale.tr("jz.security.quarantine_hint");
        String rightTrunc = skia.truncateToWidth(rightInfo, innerW - trustW - 10.0f, false);
        skia.drawText(rightTrunc, right - padX - skia.measureTextWidth(rightTrunc, false),
                utilY + 5.0f, 0xFF7DD3FC, false, true);

        // 4 Action Buttons
        float btnY = bottom - 34.0f;
        float btnH = 23.0f;
        float gap = 7.0f;
        float btnW = (innerW - gap * 3.0f) * 0.25f;
        float b0 = listX;
        float b1 = b0 + btnW + gap;
        float b2 = b1 + btnW + gap;
        float b3 = b2 + btnW + gap;

        setRect(rectQuarantine, b0, btnY, btnW, btnH);
        setRect(rectReport, b1, btnY, btnW, btnH);
        setRect(rectIgnore, b2, btnY, btnW, btnH);
        setRect(rectExit, b3, btnY, btnW, btnH);

        hoverQuarantine = JZUiAnimator.approach(hoverQuarantine, hit(rectQuarantine, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);
        hoverReport = JZUiAnimator.approach(hoverReport, hit(rectReport, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);
        hoverIgnore = JZUiAnimator.approach(hoverIgnore, hit(rectIgnore, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);
        hoverExit = JZUiAnimator.approach(hoverExit, hit(rectExit, mouseX, mouseY) ? 1.0f : 0.0f, dtSec, 15.0f);

        drawButton(skia, b0, btnY, btnW, btnH, JZLocale.tr("jz.security.btn.quarantine"), hoverQuarantine, true, false);
        drawButton(skia, b1, btnY, btnW, btnH, JZLocale.tr("jz.security.btn.open_report"), hoverReport, false, false);
        drawButton(skia, b2, btnY, btnW, btnH, JZLocale.tr("jz.security.btn.ignore"), hoverIgnore, false, false);
        drawButton(skia, b3, btnY, btnW, btnH, JZLocale.tr("jz.security.btn.exit"), hoverExit, false, true);
    }

    private void drawButton(
            Skia2DRenderer skia, float x, float y, float w, float h,
            String label, float hovAnim, boolean primary, boolean danger) {
        float ht = JZUiAnimator.smoothstep(hovAnim);
        int baseFill = danger ? 0xFF3A0E16 : (primary ? JZVideoPalette.PALETTE_00285F : JZVideoPalette.PALETTE_000B45);
        int hovFill = danger ? 0xFF5C1522 : (primary ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_001D45);
        int baseBorder = danger ? COL_CRITICAL : (primary ? JZVideoPalette.PALETTE_003D7D : JZVideoPalette.PALETTE_696259);
        int hovBorder = danger ? 0xFFFF9B9B : (primary ? COL_MEDIUM : JZVideoPalette.PALETTE_8D8477);
        skia.drawVectorCard(x, y, w, h, 5.0f,
                JZUiAnimator.lerpArgb(baseFill, hovFill, ht),
                JZUiAnimator.lerpArgb(baseBorder, hovBorder, ht),
                1.0f + 0.5f * ht, false);
        skia.drawCenteredText(skia.truncateToWidth(label, w - 10.0f, true),
                x + w * 0.5f, y + (h - 8.0f) * 0.5f,
                (primary || danger) ? 0xFFFFFFFF : JZVideoPalette.PALETTE_8D8477, true, true);
    }

    private void renderFallback(GuiGraphics g, List<SecurityFinding> pending, int left, int top, int cardW, int cardH) {
        int cx = left + cardW / 2;
        SecurityFinding sel = pending.get(selectedIndex);
        g.fill(left, top, left + cardW, top + cardH, JZVideoPalette.PALETTE_000722);
        g.renderOutline(left, top, cardW, cardH, COL_CRITICAL);
        g.drawCenteredString(this.font, JZLocale.tr("jz.security.title"), cx, top + 12, COL_CRITICAL);
        g.drawCenteredString(this.font, sel.sourceName() + " — " + sel.summary(), cx, top + 48, COL_TEXT_BRIGHT);

        int btnY = top + cardH - 32;
        int btnW = (cardW - 44) / 4;
        setRect(rectQuarantine, left + 10, btnY, btnW, 20);
        setRect(rectReport, left + 18 + btnW, btnY, btnW, 20);
        setRect(rectIgnore, left + 26 + btnW * 2, btnY, btnW, 20);
        setRect(rectExit, left + 34 + btnW * 3, btnY, btnW, 20);
        g.fill(left + 10, btnY, left + 10 + btnW, btnY + 20, JZVideoPalette.PALETTE_00285F);
        g.drawCenteredString(this.font, JZLocale.tr("jz.security.btn.quarantine"), left + 10 + btnW / 2, btnY + 6, 0xFFFFFFFF);
        g.fill(left + 18 + btnW, btnY, left + 18 + btnW * 2, btnY + 20, JZVideoPalette.PALETTE_000B45);
        g.drawCenteredString(this.font, JZLocale.tr("jz.security.btn.open_report"), left + 18 + btnW + btnW / 2, btnY + 6, COL_TEXT_BRIGHT);
        g.fill(left + 26 + btnW * 2, btnY, left + 26 + btnW * 3, btnY + 20, JZVideoPalette.PALETTE_000B45);
        g.drawCenteredString(this.font, JZLocale.tr("jz.security.btn.ignore"), left + 26 + btnW * 2 + btnW / 2, btnY + 6, COL_TEXT_BRIGHT);
        g.fill(left + 34 + btnW * 3, btnY, left + 34 + btnW * 4, btnY + 20, 0xFF5C1522);
        g.drawCenteredString(this.font, JZLocale.tr("jz.security.btn.exit"), left + 34 + btnW * 3 + btnW / 2, btnY + 6, 0xFFFFFFFF);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parentScreen);
        }
    }
}
