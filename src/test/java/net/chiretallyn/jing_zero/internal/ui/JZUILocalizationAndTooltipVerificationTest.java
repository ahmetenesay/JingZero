package net.chiretallyn.jing_zero.internal.ui;

import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.video.JZMenuChrome;
import net.chiretallyn.jing_zero.ui.video.JZRichTooltipRenderer;
import net.chiretallyn.jing_zero.ui.video.JZRichTooltipRenderer.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Verification Suite for JingZero 10-Language Localization, 2x4 Category Grid Chrome,
 * and Rich Tooltip Markdown Grayscale Table & Diagram Parser.
 */
public final class JZUILocalizationAndTooltipVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero UI Localization, 2x4 Tab Grid & Rich Tooltip Verification Suite");
        System.out.println("================================================================================");

        runTest("10-Language Dictionary Load & 100% Key Parity", JZUILocalizationAndTooltipVerificationTest::testTenLanguageParity);
        runTest("All Screen Keys Exist Across All 10 Languages", JZUILocalizationAndTooltipVerificationTest::testScreenKeyCompleteness);
        runTest("Language Normalization & Regional Mapping", JZUILocalizationAndTooltipVerificationTest::testLanguageNormalization);
        runTest("2x4 Video Category Grid Geometry & 1x3 Audio Layout", JZUILocalizationAndTooltipVerificationTest::testCategoryGridGeometry);
        runTest("Markdown Pipe Table, --:--:-- Hints, ASCII Diagram & Bullet Parsing", JZUILocalizationAndTooltipVerificationTest::testRichTooltipParsing);
        runTest("Strict Grayscale Color Contract & Viewport Placement", JZUILocalizationAndTooltipVerificationTest::testGrayscaleAndPlacement);
        runTest("Beveled Stone Button Textures & Aspect-Ratio Selection", JZUILocalizationAndTooltipVerificationTest::testButtonTextures);
        runTest("Technical Terms, Work Strategy, DH 1-16 Scaling & Video Mutual Exclusion",
                JZUILocalizationAndTooltipVerificationTest::testTechnicalTermsWorkStrategyAndEngineContracts);

        System.out.println("================================================================================");
        System.out.printf("  TEST RESULTS: Passed: %d | Failed: %d\n", passed, failed);
        System.out.println("================================================================================");
        if (failed > 0) {
            throw new RuntimeException("JZUILocalizationAndTooltipVerificationTest FAILED with " + failed + " failures!");
        }
    }

    private static void runTest(String name, Runnable r) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            r.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED: " + t.getMessage());
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void testTenLanguageParity() {
        assertEquals(10, JZLocale.SUPPORTED_LANGUAGES.size(), "Must support 10 languages");
        Map<String, String> en = JZLocale.getDictionary("en_us");
        assertTrue(en.size() >= 250, "en_us dictionary should contain >= 250 entries, got " + en.size());

        for (String lang : JZLocale.SUPPORTED_LANGUAGES) {
            Map<String, String> dict = JZLocale.getDictionary(lang);
            assertEquals(en.size(), dict.size(), "Key count mismatch for " + lang);
            for (String key : en.keySet()) {
                assertTrue(dict.containsKey(key), "Missing key '" + key + "' in " + lang);
                String val = dict.get(key);
                assertTrue(val != null && !val.isBlank(), "Blank value for '" + key + "' in " + lang);
            }
            for (String key : dict.keySet()) {
                assertTrue(en.containsKey(key), "Extra unmapped key '" + key + "' in " + lang);
            }
        }
    }

    private static void testScreenKeyCompleteness() {
        Set<String> required = new HashSet<>();
        for (int i = 0; i < 8; i++) {
            required.add("jz.video.cat." + i);
            required.add("jz.video.cat_overview." + i);
        }
        for (int i = 0; i < 3; i++) {
            required.add("jz.audio.cat." + i);
            required.add("jz.audio.cat_overview." + i);
        }
        // Scan Video & Audio screens for all explicit "jz.*" keys and trOptions prefixes
        Path[] sources = {
                Path.of("src/main/java/net/chiretallyn/jing_zero/ui/video/JZVideoSettingsScreen.java"),
                Path.of("src/main/java/net/chiretallyn/jing_zero/ui/audio/JZAudioSettingsScreen.java"),
                Path.of("src/main/java/net/chiretallyn/jing_zero/ui/video/JZMenuChrome.java")
        };
        Pattern literalKey = Pattern.compile("\"(jz\\.[a-z0-9_.]+)\"");
        Pattern optCall = Pattern.compile("(?:dropdownOpt|switchOpt|sliderOpt)\\([^,]+,[^,]+,\\s*\"([a-z0-9_]+)\"");
        Pattern trOptsCall = Pattern.compile("trOptions\\(\"([^\"]+)\",\\s*(\\d+)\\)");
        try {
            for (Path p : sources) {
                String text = Files.readString(p);
                Matcher m = literalKey.matcher(text);
                while (m.find()) {
                    String k = m.group(1);
                    if (!k.endsWith(".") && !k.startsWith("jz.video.val.") && !k.startsWith("jz.audio.val.")) {
                        required.add(k);
                    }
                }
                boolean isAudio = p.toString().contains("Audio");
                Matcher om = optCall.matcher(text);
                while (om.find()) {
                    String prefix = (isAudio ? "jz.audio.opt." : "jz.video.opt.") + om.group(1);
                    required.add(prefix);
                    required.add(prefix + ".desc");
                }
                Matcher tm = trOptsCall.matcher(text);
                while (tm.find()) {
                    String pref = tm.group(1);
                    int cnt = Integer.parseInt(tm.group(2));
                    for (int i = 0; i < cnt; i++) {
                        required.add(pref + "." + i);
                    }
                }
            }
        } catch (Exception e) {
            throw new AssertionError("Failed reading source files: " + e.getMessage(), e);
        }

        for (String lang : JZLocale.SUPPORTED_LANGUAGES) {
            Map<String, String> dict = JZLocale.getDictionary(lang);
            for (String req : required) {
                assertTrue(dict.containsKey(req), "Missing required screen key '" + req + "' in " + lang);
            }
        }
    }

    private static void testLanguageNormalization() {
        assertEquals("en_us", JZLocale.normalizeLanguage("en_GB"), "en_GB -> en_us");
        assertEquals("tr_tr", JZLocale.normalizeLanguage("tr_TR"), "tr_TR -> tr_tr");
        assertEquals("de_de", JZLocale.normalizeLanguage("de-AT"), "de-AT -> de_de");
        assertEquals("fr_fr", JZLocale.normalizeLanguage("fr_ca"), "fr_ca -> fr_fr");
        assertEquals("es_es", JZLocale.normalizeLanguage("es_mx"), "es_mx -> es_es");
        assertEquals("pt_br", JZLocale.normalizeLanguage("pt_pt"), "pt_pt -> pt_br");
        assertEquals("ru_ru", JZLocale.normalizeLanguage("uk_ua"), "uk_ua -> ru_ru");
        assertEquals("ja_jp", JZLocale.normalizeLanguage("ja_JP"), "ja_JP -> ja_jp");
        assertEquals("ko_kr", JZLocale.normalizeLanguage("ko_KR"), "ko_KR -> ko_kr");
        assertEquals("zh_cn", JZLocale.normalizeLanguage("zh_tw"), "zh_tw -> zh_cn");
        assertEquals("en_us", JZLocale.normalizeLanguage("it_it"), "fallback it_it -> en_us");
    }

    private static void testCategoryGridGeometry() {
        assertTrue(JZMenuChrome.useTwoColumnCategories(8), "8 categories should use 2 columns");
        assertTrue(!JZMenuChrome.useTwoColumnCategories(3), "3 categories should use 1 column");

        int leftW = 220;
        List<int[]> rects = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            int[] r = JZMenuChrome.computeCategoryBounds(i, 8, leftW);
            assertTrue(r[0] >= 8 && r[0] + r[2] <= leftW - 8, "Tab " + i + " X out of bounds");
            rects.add(r);
        }
        // Row 0 & Row 3 check (2 cols x 4 rows)
        assertEquals(rects.get(0)[1], rects.get(1)[1], "Tabs 0 and 1 must share row 0 Y");
        assertEquals(rects.get(6)[1], rects.get(7)[1], "Tabs 6 and 7 must share row 3 Y");
        assertTrue(rects.get(1)[0] >= rects.get(0)[0] + rects.get(0)[2], "Cols 0 and 1 must not overlap");
    }

    private static void testRichTooltipParsing() {
        String sample = """
                High-level overview paragraph.
                • Bullet item one
                • Bullet item two
                ```
                [Stage A] ──> [Stage B] ──> [Output]
                ```
                | Preset | Scale | Cost |
                | :---=95#12 | :---: | ---:=60#22 |
                | Quality | 67% | Low |
                | Ultra | 77% | High |
                """;
        List<Block> blocks = JZRichTooltipRenderer.parseBlocks(sample);
        assertEquals(5, blocks.size(), "Expected Paragraph + 2 Bullets + Diagram + Table");
        assertTrue(blocks.get(0) instanceof ParagraphBlock, "Block 0 must be ParagraphBlock");
        assertTrue(blocks.get(1) instanceof BulletBlock, "Block 1 must be BulletBlock");
        assertTrue(blocks.get(2) instanceof BulletBlock, "Block 2 must be BulletBlock");
        assertTrue(blocks.get(3) instanceof DiagramBlock, "Block 3 must be DiagramBlock");
        assertTrue(blocks.get(4) instanceof TableBlock, "Block 4 must be TableBlock");

        TableBlock tbl = (TableBlock) blocks.get(4);
        assertEquals(3, tbl.headers().size(), "Table must have 3 columns");
        assertEquals(2, tbl.rows().size(), "Table must have 2 data rows");
        assertEquals(ColAlign.LEFT, tbl.specs().get(0).align(), "Col 0 align");
        assertEquals(95, tbl.specs().get(0).minWidthPx(), "Col 0 minWidth hint");
        assertEquals(-12, tbl.specs().get(0).colDarknessOffset(), "Col 0 shade offset");
        assertEquals(ColAlign.CENTER, tbl.specs().get(1).align(), "Col 1 align");
        assertEquals(ColAlign.RIGHT, tbl.specs().get(2).align(), "Col 2 align");
        assertEquals(60, tbl.specs().get(2).minWidthPx(), "Col 2 minWidth hint");

        assertTrue(JZRichTooltipRenderer.isSeparatorLine("--:--:--"), "Compact --:--:-- separator supported");
        assertTrue(JZRichTooltipRenderer.isSeparatorLine("| :--- | :---: | ---: |"), "Standard pipe separator supported");

        TooltipLayout layout = JZRichTooltipRenderer.computeLayout(sample, 400, 200, 960, 540, new TextMeasurer() {
            @Override
            public float measure(String text, boolean bold) {
                return text == null ? 0f : text.length() * (bold ? 5.8f : 5.2f);
            }

            @Override
            public List<String> wrap(String text, float maxWidth) {
                return List.of(text);
            }
        });
        assertTrue(layout.width() > 200f && layout.height() > 80f, "Dynamic layout size must be positive");
    }

    private static void testGrayscaleAndPlacement() {
        int[] grays = {
                JZRichTooltipRenderer.GRAY_BALLOON_BG,
                JZRichTooltipRenderer.GRAY_BALLOON_BORDER,
                JZRichTooltipRenderer.GRAY_HEADER_BASE,
                JZRichTooltipRenderer.GRAY_ROW_EVEN,
                JZRichTooltipRenderer.GRAY_ROW_ODD,
                JZRichTooltipRenderer.GRAY_TABLE_GRID,
                JZRichTooltipRenderer.GRAY_TABLE_OUTER,
                JZRichTooltipRenderer.shiftGrayscale(JZRichTooltipRenderer.GRAY_ROW_ODD, -10)
        };
        for (int argb : grays) {
            int r = (argb >>> 16) & 0xFF;
            int g = (argb >>> 8) & 0xFF;
            int b = argb & 0xFF;
            assertTrue(r == g && g == b, "All table/tooltip colors must be pure grayscale (R==G==B), got " + Integer.toHexString(argb));
        }

        // Bottom-right corner cursor -> should flip left/up to remain inside screen bounds
        float[] pos = JZRichTooltipRenderer.chooseFreeSidePosition(940, 520, 260, 160, 960, 540);
        assertTrue(pos[0] >= 8f && pos[0] + 260f <= 952f, "Flipped tooltip X stays inside viewport");
        assertTrue(pos[1] >= 8f && pos[1] + 160f <= 532f, "Flipped tooltip Y stays inside viewport");

        HoverTracker tracker = new HoverTracker();
        tracker.update("optA", "descA", 200, 200);
        assertTrue(!tracker.isReadyToShow(), "Tooltip must NOT appear before 0.3 seconds");
        assertEquals(300_000_000L, JZRichTooltipRenderer.HOVER_DELAY_NANOS, "Hover delay must be 0.3s");
        assertEquals(300_000_000L, JZRichTooltipRenderer.FADE_DURATION_NANOS, "Fade duration must be 0.3s");
        assertTrue(JZRichTooltipRenderer.CURSOR_OFFSET_PX <= 5.0f, "Tooltip must sit snug beside cursor");
        tracker.clear();
        assertEquals(null, tracker.getActiveContent(), "Cleared tracker must have null content");
    }

    private static void testButtonTextures() {
        assertEquals(net.chiretallyn.jing_zero.ui.JZButtonTextures.STONE_1X1,
                net.chiretallyn.jing_zero.ui.JZButtonTextures.selectForDimensions(20, 20), "20x20 -> 1x1");
        assertEquals(net.chiretallyn.jing_zero.ui.JZButtonTextures.STONE_5X4,
                net.chiretallyn.jing_zero.ui.JZButtonTextures.selectForDimensions(125, 100), "5:4 -> 5x4");
        assertEquals(net.chiretallyn.jing_zero.ui.JZButtonTextures.STONE_3X2,
                net.chiretallyn.jing_zero.ui.JZButtonTextures.selectForDimensions(150, 100), "3:2 -> 3x2");
        assertEquals(net.chiretallyn.jing_zero.ui.JZButtonTextures.STONE_16X9,
                net.chiretallyn.jing_zero.ui.JZButtonTextures.selectForDimensions(160, 90), "16:9 -> 16x9");
        assertEquals(net.chiretallyn.jing_zero.ui.JZButtonTextures.STONE_21X9,
                net.chiretallyn.jing_zero.ui.JZButtonTextures.selectForDimensions(210, 90), "21:9 -> 21x9");
        assertEquals(net.chiretallyn.jing_zero.ui.JZButtonTextures.STONE_8X1,
                net.chiretallyn.jing_zero.ui.JZButtonTextures.selectForDimensions(200, 20), "200x20 -> 8x1");

        String[] files = {
                "stone_button_1x1.png", "stone_button_5x4.png", "stone_button_3x2.png",
                "stone_button_16x9.png", "stone_button_21x9.png", "stone_button_8x1.png",
                "acacia_diamond_button.png", "spruce_copper_button.png"
        };
        for (String f : files) {
            Path p = Path.of("src/main/resources/assets/jing_zero/textures/button", f);
            assertTrue(Files.isRegularFile(p), "Expected button texture on disk: " + p);
        }
    }

    private static void testTechnicalTermsWorkStrategyAndEngineContracts() {
        // 1. Technical proper nouns preserved across all 10 languages
        String[] reqKeys = {
                "jz.options.work_strategy", "jz.options.physics",
                "jz.work.title", "jz.work.opt.strategy", "jz.physics.title"
        };
        for (String lang : JZLocale.SUPPORTED_LANGUAGES) {
            Map<String, String> dict = JZLocale.getDictionary(lang);
            assertTrue(dict.get("jz.video.val.aa.4").contains("FMCAA"),
                    "FMCAA proper name must be preserved in " + lang);
            assertTrue(dict.get("jz.video.opt.aa_mode.desc").contains("FMCAA"),
                    "FMCAA must be preserved in aa_mode.desc for " + lang);
            assertTrue(dict.get("jz.video.val.rgss.1").contains("RGSS")
                            && dict.get("jz.video.val.rgss.2").contains("RGSS"),
                    "RGSS proper name must be preserved in " + lang);
            assertTrue(dict.get("jz.audio.opt.exclusive").contains("WASAPI"),
                    "WASAPI proper name must be preserved in " + lang);
            assertTrue(dict.get("jz.video.val.upscale.0").contains("DLSS")
                            && dict.get("jz.video.val.upscale.1").contains("XeSS")
                            && dict.get("jz.video.val.upmode.6").contains("DLAA")
                            && dict.get("jz.video.val.upmode.6").contains("XeAA"),
                    "DLSS/XeSS/DLAA/XeAA proper names must be preserved in " + lang);
            assertTrue(dict.get("jz.work.cat_overview.0").contains("tbbbind_2_5")
                            && dict.get("jz.work.strategy.tbbbind").contains("tbbbind_2_5"),
                    "tbbbind_2_5 proper name must be preserved in " + lang);
            for (String k : reqKeys) {
                assertTrue(dict.containsKey(k) && !dict.get(k).isBlank(), "Missing " + k + " in " + lang);
            }
        }

        // 2. Work Strategy selection helper (Soft OS vs tbbbind_2_5)
        assertEquals(-1, net.chiretallyn.jing_zero.threading.TbbTaskArena.selectCoreTypeForStrategy(0, true, true, 7),
                "Soft OS strategy leaves coreType=-1 when OS soft hinting available");
        assertEquals(7, net.chiretallyn.jing_zero.threading.TbbTaskArena.selectCoreTypeForStrategy(1, true, true, 7),
                "tbbbind_2_5 strategy uses hardware coreType when explicitly selected");

        // 3. Distant Horizons 1-16 linear polygon budget (L1=32 .. L16=512 polys per 64x64 chunk)
        assertEquals(32, net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.resolveMaxPolysPerDhMacroChunk(1),
                "DH level 1 must be 32 polys");
        assertEquals(512, net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.resolveMaxPolysPerDhMacroChunk(16),
                "DH level 16 must be 512 polys");
        int prev = 0;
        for (int lvl = 1; lvl <= 16; lvl++) {
            int p = net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.resolveMaxPolysPerDhMacroChunk(lvl);
            assertTrue(p > prev, "DH poly count must increase strictly linearly across levels 1-16");
            prev = p;
        }
    }
}
