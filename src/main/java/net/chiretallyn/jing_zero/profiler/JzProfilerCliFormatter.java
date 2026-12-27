package net.chiretallyn.jing_zero.profiler;

import net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * Formats in-game {@code /jz} terminal command outputs as colorful, readable CLI cards
 * using {@code §} formatting codes and box/glyph separators.
 * <ul>
 *   <li>In-game chat parses codes into styled {@link MutableComponent} spans via {@link #toComponent(String)}.</li>
 *   <li>Console logs strip formatting codes via {@link #stripFormatting(String)} so Log4j stays spotless.</li>
 * </ul>
 */
public final class JzProfilerCliFormatter {

    private static final String DOUBLE_RULE = "==========================================";
    private static final String SINGLE_RULE = "------------------------------------------";
    private static final int BAR_WIDTH = 10;

    private JzProfilerCliFormatter() {
    }

    /**
     * Strips Minecraft {@code §x} formatting codes for clean plain-text Log4j console output.
     */
    public static String stripFormatting(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7' && i + 1 < text.length()) {
                char code = text.charAt(i + 1);
                if (ChatFormatting.getByCode(code) != null) {
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    /**
     * Parses a {@code §}-formatted string into a proper styled Minecraft {@link MutableComponent}
     * (safe on both vanilla chat and custom Skia/Vulkan text renderers).
     */
    public static MutableComponent toComponent(String formatted) {
        MutableComponent root = Component.empty();
        if (formatted == null || formatted.isEmpty()) {
            return root;
        }
        ChatFormatting color = ChatFormatting.WHITE;
        boolean bold = false;
        boolean italic = false;
        boolean underlined = false;
        boolean strikethrough = false;
        boolean obfuscated = false;

        StringBuilder buf = new StringBuilder(formatted.length());
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '\u00a7' && i + 1 < formatted.length()) {
                ChatFormatting fmt = ChatFormatting.getByCode(formatted.charAt(i + 1));
                if (fmt != null) {
                    if (!buf.isEmpty()) {
                        root.append(styledChunk(buf.toString(), color, bold, italic, underlined, strikethrough, obfuscated));
                        buf.setLength(0);
                    }
                    if (fmt == ChatFormatting.RESET) {
                        color = ChatFormatting.WHITE;
                        bold = italic = underlined = strikethrough = obfuscated = false;
                    } else if (fmt.isColor()) {
                        color = fmt;
                        bold = italic = underlined = strikethrough = obfuscated = false;
                    } else {
                        switch (fmt) {
                            case BOLD -> bold = true;
                            case ITALIC -> italic = true;
                            case UNDERLINE -> underlined = true;
                            case STRIKETHROUGH -> strikethrough = true;
                            case OBFUSCATED -> obfuscated = true;
                            default -> {
                            }
                        }
                    }
                    i++;
                    continue;
                }
            }
            buf.append(c);
        }
        if (!buf.isEmpty()) {
            root.append(styledChunk(buf.toString(), color, bold, italic, underlined, strikethrough, obfuscated));
        }
        return root;
    }

    private static MutableComponent styledChunk(String text, ChatFormatting color,
                                                boolean bold, boolean italic, boolean underlined,
                                                boolean strikethrough, boolean obfuscated) {
        MutableComponent part = Component.literal(text).withStyle(color);
        if (bold) part.withStyle(ChatFormatting.BOLD);
        if (italic) part.withStyle(ChatFormatting.ITALIC);
        if (underlined) part.withStyle(ChatFormatting.UNDERLINE);
        if (strikethrough) part.withStyle(ChatFormatting.STRIKETHROUGH);
        if (obfuscated) part.withStyle(ChatFormatting.OBFUSCATED);
        return part;
    }

    /**
     * Renders the full {@code /jz profiler status} dashboard card.
     */
    public static String formatStatusCard(
            long pid,
            Path outDir,
            boolean vtuneNative, boolean vtuneCli, boolean vtuneRec, boolean vtuneBusy,
            boolean advisorNative, boolean advisorCli, boolean advisorRec, boolean advisorBusy,
            boolean nvtxNative, boolean nsysCli, boolean nvtxRec,
            boolean ncuCli) {

        int activeCount = (vtuneRec ? 1 : 0) + (advisorRec ? 1 : 0) + (nvtxRec ? 1 : 0);
        String javaVer = System.getProperty("java.version", "?");
        String recBadge = activeCount > 0
                ? "\u00a7e\u25cf " + activeCount + "/3 KAYITTA"
                : "\u00a7a\u25cb 0/3 HAZIR";

        StringBuilder sb = new StringBuilder(1024);
        sb.append("\u00a78").append(DOUBLE_RULE).append('\n');
        sb.append("\u00a76\u00a7l  \u25c6 JINGZERO PROFILER KONTROL PANELI  ").append(recBadge).append('\n');
        sb.append("\u00a78").append(DOUBLE_RULE).append('\n');

        sb.append("\u00a77  \u25b8 PID: \u00a7f\u00a7l").append(pid)
                .append(" \u00a78\u2502 \u00a77Java: \u00a7f").append(javaVer)
                .append('\n');
        sb.append("\u00a77  \u25b8 Çıktı: \u00a7e").append(shortenPath(outDir)).append('\n');
        sb.append("\u00a78").append(SINGLE_RULE).append('\n');

        sb.append("\u00a7f\u00a7l  ARAÇ      \u00a78\u2502 \u00a7f\u00a7lNATIVE \u00a78\u2502 \u00a7f\u00a7lCLI    \u00a78\u2502 \u00a7f\u00a7lDURUM\n");
        sb.append(formatToolRow("\u00a7b", "VTune  ", vtuneNative, vtuneCli, vtuneRec, vtuneBusy)).append('\n');
        sb.append(formatToolRow("\u00a7d", "Advisor", advisorNative, advisorCli, advisorRec, advisorBusy)).append('\n');
        sb.append(formatToolRow("\u00a7a", "NVTX   ", nvtxNative, nsysCli, nvtxRec, false)).append('\n');
        sb.append("\u00a73  \u25b8 NsightC \u00a78\u2502 \u00a77ncu: ")
                .append(ncuCli ? "\u00a7a\u2713 OK" : "\u00a7c\u2717 YOK")
                .append(" \u00a78(CUDA/Compute)\n");

        appendGpuSnapshot(sb);

        sb.append("\u00a78").append(SINGLE_RULE).append('\n');
        sb.append("\u00a77  \u25b8 \u00a7f/jz profiler \u00a7b<vtune|advisor|nvtx> \u00a7a<start|stop>\n");
        sb.append("\u00a77  \u25b8 \u00a7f/jz profiler \u00a7estatus\n");
        sb.append("\u00a78").append(DOUBLE_RULE);
        return sb.toString();
    }

    private static String formatToolRow(String toolColor, String paddedName,
                                        boolean nativeOn, boolean cliOk, boolean rec, boolean busy) {
        String natBadge = nativeOn ? "\u00a7a\u25cf ON " : "\u00a78\u25cb off";
        String cliBadge = cliOk ? "\u00a7a\u2713 OK " : "\u00a7c\u2717 YOK";
        String stBadge;
        if (rec) {
            stBadge = "\u00a7e\u25cf REC";
        } else if (busy) {
            stBadge = "\u00a76\u25cc BUSY";
        } else {
            stBadge = "\u00a77\u25cb idle";
        }
        return toolColor + "  \u25b8 " + paddedName
                + " \u00a78\u2502 " + natBadge
                + " \u00a78\u2502 " + cliBadge
                + " \u00a78\u2502 " + stBadge;
    }

    private static void appendGpuSnapshot(StringBuilder sb) {
        try {
            VulkanGpuProfiler gp = VulkanGpuProfiler.getInstance();
            VulkanGpuProfiler.GpuPass[] passes = VulkanGpuProfiler.GpuPass.values();
            double totalMs = gp.getEmaMs(VulkanGpuProfiler.GpuPass.TOTAL_FRAME);
            if (totalMs <= 0.005) {
                return;
            }
            double fps = 1000.0 / totalMs;
            String fpsColor = (fps >= 60.0) ? "\u00a7a" : (fps >= 30.0 ? "\u00a7e" : "\u00a7c");

            sb.append("\u00a78").append(SINGLE_RULE).append('\n');
            sb.append("\u00a7d\u00a7l  \u26a1 GPU PASS (VkQueryPool) \u00a78\u2502 ")
                    .append(fpsColor).append(String.format(Locale.ROOT, "%.2f ms", totalMs))
                    .append(" \u00a77(").append(fpsColor).append(String.format(Locale.ROOT, "%.1f FPS", fps))
                    .append("\u00a77)\n");

            VulkanGpuProfiler.GpuPass[] sorted = Arrays.copyOf(passes, passes.length);
            Arrays.sort(sorted, (a, b) -> Double.compare(gp.getEmaMs(b), gp.getEmaMs(a)));
            int shown = 0;
            for (VulkanGpuProfiler.GpuPass pass : sorted) {
                if (pass == VulkanGpuProfiler.GpuPass.TOTAL_FRAME) continue;
                double ms = gp.getEmaMs(pass);
                if (ms < 0.02) continue;
                double pct = Math.min(100.0, (ms / totalMs) * 100.0);
                String barColor = pct >= 50.0 ? "\u00a7c" : (pct >= 15.0 ? "\u00a7e" : "\u00a7b");
                sb.append("    ").append(renderBar(pct, barColor))
                        .append(" \u00a7f").append(pass.label)
                        .append(" \u00a78: ").append(barColor).append(String.format(Locale.ROOT, "%.2f ms", ms))
                        .append(" \u00a77(").append(String.format(Locale.ROOT, "%.0f%%", pct)).append(")\n");
                if (++shown >= 4) break;
            }
        } catch (Throwable ignored) {
        }
    }

    private static String renderBar(double pct, String fillColor) {
        int filled = (int) Math.round(Math.max(0.0, Math.min(100.0, pct)) / (100.0 / BAR_WIDTH));
        if (pct > 0.0 && filled == 0) filled = 1;
        return fillColor + "\u2588".repeat(filled) + "\u00a78" + "\u2591".repeat(BAR_WIDTH - filled);
    }

    /**
     * Compact boxed notification for capture lifecycle events.
     */
    public static String card(String titleColor, String icon, String title, String... detailLines) {
        StringBuilder sb = new StringBuilder(384);
        sb.append("\u00a78").append(DOUBLE_RULE).append('\n');
        sb.append(titleColor).append("\u00a7l  ").append(icon).append(' ').append(title).append('\n');
        if (detailLines != null && detailLines.length > 0) {
            sb.append("\u00a78").append(SINGLE_RULE).append('\n');
            for (String line : detailLines) {
                if (line != null && !line.isEmpty()) {
                    sb.append("  \u00a77\u25b8 ").append(line).append('\n');
                }
            }
        }
        sb.append("\u00a78").append(DOUBLE_RULE);
        return sb.toString();
    }

    public static String started(String toolName, String... detailLines) {
        return card("\u00a7a", "\u25cf", toolName.toUpperCase(Locale.ROOT) + " KAYDI BASLATILDI", detailLines);
    }

    public static String stopping(String toolName, String... detailLines) {
        return card("\u00a7e", "\u25cc", toolName.toUpperCase(Locale.ROOT) + " DURDURULUYOR...", detailLines);
    }

    public static String saved(String toolName, String... detailLines) {
        return card("\u00a7a", "\u2713", toolName.toUpperCase(Locale.ROOT) + " KAYDEDILDI", detailLines);
    }

    public static String warning(String title, String... detailLines) {
        return card("\u00a7e", "\u26a0", title, detailLines);
    }

    public static String error(String title, String... detailLines) {
        return card("\u00a7c", "\u2717", title, detailLines);
    }

    public static String kv(String key, String valueColor, String value) {
        return "\u00a77" + key + ": " + valueColor + value;
    }

    public static String shortenPath(Path p) {
        if (p == null) return "-";
        String s = p.toString();
        if (s.length() <= 52) return s;
        Path file = p.getFileName();
        Path parent = p.getParent();
        if (parent != null && parent.getFileName() != null && file != null) {
            return "...\\" + parent.getFileName() + "\\" + file;
        }
        return "..." + s.substring(s.length() - 48);
    }
}
