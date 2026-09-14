package net.chiretallyn.jing_zero.util;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/**
 * Simple utility that reads a TrueType font (TTF) from the classpath (or an absolute path)
 * and renders a grid of basic glyphs (ASCII printable characters) to a PNG file.
 *
 * <p>It is deliberately straightforward – the goal is to replace the old Mojang
 * "font‑atlas" generation code with something that can be run during development
 * to verify that a TTF loads correctly.  The rendering uses the standard Java2D
 * pipeline (no native libraries) so it works anywhere the JVM runs.
 */
public final class TtfToPngExporter {

    private TtfToPngExporter() {}

    /**
     * Export the given TTF resource to a PNG containing a grid of printable ASCII characters.
     *
     * @param ttfResourcePath class‑path resource path (e.g. "assets/jing_zero/font/ConcertOne-Regular.ttf")
     * @param outputPngPath   filesystem path where the PNG should be written
     * @param fontSize        size of the rendered glyphs (in points)
     * @throws IOException if reading the TTF or writing the PNG fails
     */
    public static void export(String ttfResourcePath, String outputPngPath, int fontSize) throws IOException {
        // Load font bytes from class‑path (or absolute file if not found)
        Font font;
        try (InputStream is = TtfToPngExporter.class.getClassLoader().getResourceAsStream(ttfResourcePath)) {
            if (is != null) {
                font = Font.createFont(Font.TRUETYPE_FONT, is).deriveFont((float) fontSize);
            } else {
                // Fall back to file system path
                Path p = Path.of(ttfResourcePath);
                font = Font.createFont(Font.TRUETYPE_FONT, p.toFile()).deriveFont((float) fontSize);
            }
        } catch (Exception e) {
            throw new IOException("Failed to load TTF from " + ttfResourcePath, e);
        }

        // Printable ASCII range 32‑126 (95 characters)
        final int cols = 16; // 16 columns → 6 rows (last row partially filled)
        final int rows = (int) Math.ceil(95 / (double) cols);
        // Determine cell size using FontMetrics
        BufferedImage tmp = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gTmp = tmp.createGraphics();
        gTmp.setFont(font);
        FontMetrics fm = gTmp.getFontMetrics();
        int cellW = fm.charWidth('W') + 8; // generous padding
        int cellH = fm.getHeight() + 8;
        gTmp.dispose();

        BufferedImage image = new BufferedImage(cols * cellW, rows * cellH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(font);
        g.setColor(new Color(0, 0, 0, 0));
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.setColor(Color.WHITE);

        int ch = 32; // space
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols && ch <= 126; c++) {
                int x = c * cellW + 4;
                int y = r * cellH + fm.getAscent() + 4;
                g.drawString(Character.toString((char) ch), x, y);
                ch++;
            }
        }
        g.dispose();

        Path out = Path.of(outputPngPath);
        Files.createDirectories(out.getParent());
        ImageIO.write(image, "png", out.toFile());
    }
}
