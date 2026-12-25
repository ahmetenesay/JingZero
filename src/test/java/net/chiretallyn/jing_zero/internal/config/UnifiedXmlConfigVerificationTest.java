package net.chiretallyn.jing_zero.internal.config;

import net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Headless verification suite for {@link JZUnifiedXmlConfig}:
 * multi-section persistence, XML tag/entry fallback, special character escaping,
 * legacy {@code .properties} migration, and XXE rejection.
 */
public final class UnifiedXmlConfigVerificationTest {

    static void main(String[] args) throws Exception {
        Path tempDir = Files.createTempDirectory("jz_xml_cfg_test_");
        Path xmlPath = tempDir.resolve("jing_zero.xml");
        try {
            JZUnifiedXmlConfig.overrideConfigPathForTest(xmlPath);

            // 1. Write multiple sections without clobbering
            Map<String, String> video = new LinkedHashMap<>();
            video.put("resolutionIndex", "2");
            video.put("exposure", "1.15");
            video.put("dhLodEnabled", "true");
            JZUnifiedXmlConfig.writeSection("video", video);

            Map<String, String> mc = new LinkedHashMap<>();
            mc.put("autoJump", "false");
            mc.put("key_key.forward", "key.keyboard.w");
            mc.put("resourcePacks", "[\"vanilla\",\"mod_resources\"]");
            mc.put("bad:key name", "a & b < c > d");
            Map<String, String> mcAttrs = new LinkedHashMap<>();
            mcAttrs.put("dataVersion", "3465");
            JZUnifiedXmlConfig.writeSection("minecraft", mc, mcAttrs);

            // 2. Reload from disk and verify exact round-trip
            JZUnifiedXmlConfig.reload();
            assertEq("2", JZUnifiedXmlConfig.readSection("video").get("resolutionIndex"), "video.resolutionIndex");
            assertEq("true", JZUnifiedXmlConfig.readSection("video").get("dhLodEnabled"), "video.dhLodEnabled");
            assertEq("3465", JZUnifiedXmlConfig.readSectionAttributes("minecraft").get("dataVersion"), "minecraft@dataVersion");
            assertEq("false", JZUnifiedXmlConfig.readSection("minecraft").get("autoJump"), "minecraft.autoJump");
            assertEq("key.keyboard.w", JZUnifiedXmlConfig.readSection("minecraft").get("key_key.forward"), "minecraft.key_key.forward");
            assertEq("[\"vanilla\",\"mod_resources\"]", JZUnifiedXmlConfig.readSection("minecraft").get("resourcePacks"), "minecraft.resourcePacks");
            assertEq("a & b < c > d", JZUnifiedXmlConfig.readSection("minecraft").get("bad:key name"), "minecraft.specialKey");

            String rawXml = Files.readString(xmlPath, StandardCharsets.UTF_8);
            assertTrue(rawXml.contains("<jingZeroConfig version=\"1\">"), "root tag");
            assertTrue(rawXml.contains("<resolutionIndex>2</resolutionIndex>"), "element tag");
            assertTrue(rawXml.contains("<minecraft dataVersion=\"3465\">"), "section attribute");
            assertTrue(rawXml.contains("<entry key=\"bad:key name\">a &amp; b &lt; c &gt; d</entry>"), "escaped entry fallback");

            // 3. Legacy .properties migration
            Path legacy = tempDir.resolve("jing_zero_audio.properties");
            Files.writeString(legacy, "deviceName=Test Headset\nartRayCount=8\n", StandardCharsets.UTF_8);
            Map<String, String> audio = JZUnifiedXmlConfig.readSectionWithLegacyFallback("audio", legacy);
            assertEq("Test Headset", audio.get("deviceName"), "migrated audio.deviceName");
            assertEq("8", audio.get("artRayCount"), "migrated audio.artRayCount");
            assertTrue(JZUnifiedXmlConfig.hasSection("audio"), "hasSection audio after migration");
            assertEq("2", JZUnifiedXmlConfig.readSection("video").get("resolutionIndex"), "video intact after migration");

            // 4. XXE rejection
            Path xxeXml = tempDir.resolve("xxe.xml");
            Files.writeString(xxeXml,
                    "<?xml version=\"1.0\"?><!DOCTYPE jingZeroConfig [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                            + "<jingZeroConfig version=\"1\"><video><secret>&xxe;</secret></video></jingZeroConfig>",
                    StandardCharsets.UTF_8);
            JZUnifiedXmlConfig.overrideConfigPathForTest(xxeXml);
            assertTrue(!JZUnifiedXmlConfig.hasSection("video"), "XXE payload must be rejected");

            System.out.println("ALL 4 UNIFIED XML CONFIG VERIFICATION CHECKS PASSED.");
        } finally {
            try {
                Files.deleteIfExists(xmlPath);
            } catch (Exception ignored) {
            }
            try {
                Files.deleteIfExists(tempDir.resolve("jing_zero_audio.properties"));
            } catch (Exception ignored) {
            }
            try {
                Files.deleteIfExists(tempDir.resolve("xxe.xml"));
            } catch (Exception ignored) {
            }
            try {
                Files.deleteIfExists(tempDir);
            } catch (Exception ignored) {
            }
        }
    }

    private static void assertEq(String expected, String actual, String label) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void assertTrue(boolean cond, String label) {
        if (!cond) {
            throw new AssertionError("Assertion failed: " + label);
        }
    }
}
