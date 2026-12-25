package net.chiretallyn.jing_zero.safety.security;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Offline Vulnerable Library (CVE) Auditor for 3rd-party mod JARs and shaded/Jar-in-Jar dependencies.
 * <p>
 * Reads {@code META-INF/maven/**&#47;pom.properties} and {@code META-INF/MANIFEST.MF} coordinates
 * inside {@code mods/*.jar} and matches them against {@code assets/jing_zero/security/known_cves.json}
 * with zero network traffic and zero false-positives on Minecraft 1.20.1's base runtime.
 */
public final class LibraryCveAuditor {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-CveAuditor");
    private static volatile List<CveRule> cachedRules = null;

    private LibraryCveAuditor() {
    }

    public static List<CveRule> getRules() {
        List<CveRule> local = cachedRules;
        if (local != null) {
            return local;
        }
        List<CveRule> loaded = new ArrayList<>();
        try (InputStream in = LibraryCveAuditor.class.getResourceAsStream("/assets/jing_zero/security/known_cves.json")) {
            if (in != null) {
                JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                JsonArray arr = root.getAsJsonArray("rules");
                if (arr != null) {
                    for (JsonElement el : arr) {
                        if (!el.isJsonObject()) continue;
                        JsonObject o = el.getAsJsonObject();
                        SecurityScanService.ThreatSeverity sev = SecurityScanService.ThreatSeverity.HIGH;
                        try {
                            sev = SecurityScanService.ThreatSeverity.valueOf(o.get("severity").getAsString());
                        } catch (Exception ignored) {
                        }
                        loaded.add(new CveRule(
                                o.get("group").getAsString(),
                                o.get("artifact").getAsString(),
                                o.get("below_version").getAsString(),
                                o.get("cve").getAsString(),
                                sev,
                                o.get("summary").getAsString()
                        ));
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[CveAuditor] Failed loading known_cves.json: {}", t.getMessage());
        }
        cachedRules = List.copyOf(loaded);
        return cachedRules;
    }

    public static List<SecurityScanService.SecurityFinding> auditJar(Path jarPath, String sha256) {
        List<SecurityScanService.SecurityFinding> findings = new ArrayList<>();
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            return findings;
        }
        List<CveRule> rules = getRules();
        if (rules.isEmpty()) {
            return findings;
        }
        try (InputStream fis = Files.newInputStream(jarPath)) {
            auditZipStream(fis, jarPath.getFileName().toString(), jarPath, sha256, rules, findings, 0);
        } catch (Throwable t) {
            LOGGER.debug("[CveAuditor] Error auditing {}: {}", jarPath.getFileName(), t.getMessage());
        }
        return findings;
    }

    private static void auditZipStream(
            InputStream rawIn,
            String label,
            Path rootJar,
            String sha256,
            List<CveRule> rules,
            List<SecurityScanService.SecurityFinding> out,
            int depth) throws IOException {
        if (depth > 2) return;
        ZipInputStream zis = new ZipInputStream(rawIn);
        ZipEntry entry;
        while ((entry = zis.getNextEntry()) != null) {
            if (entry.isDirectory()) continue;
            String name = entry.getName();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("meta-inf/maven/") && lower.endsWith("/pom.properties")) {
                byte[] bytes = readSmall(zis, 65_536);
                Properties props = new Properties();
                props.load(new ByteArrayInputStream(bytes));
                String groupId = props.getProperty("groupId", "").trim();
                String artifactId = props.getProperty("artifactId", "").trim();
                String version = props.getProperty("version", "").trim();
                evaluateCoordinate(groupId, artifactId, version, label, rootJar, sha256, rules, out);
            } else if (lower.equals("meta-inf/manifest.mf")) {
                byte[] bytes = readSmall(zis, 131_072);
                Manifest mf = new Manifest(new ByteArrayInputStream(bytes));
                Attributes attrs = mf.getMainAttributes();
                String title = firstNonBlank(
                        attrs.getValue("Implementation-Title"),
                        attrs.getValue("Bundle-SymbolicName"),
                        attrs.getValue("Automatic-Module-Name"));
                String ver = firstNonBlank(
                        attrs.getValue("Implementation-Version"),
                        attrs.getValue("Bundle-Version"));
                if (title != null && ver != null) {
                    evaluateManifestCoordinate(title, ver, label, rootJar, sha256, rules, out);
                }
            } else if (lower.endsWith(".jar") && depth < 2) {
                byte[] nested = readSmall(zis, 16 * 1024 * 1024);
                if (nested.length > 0) {
                    auditZipStream(new ByteArrayInputStream(nested), label + "!/" + name, rootJar, sha256, rules, out, depth + 1);
                }
            }
        }
    }

    public static SecurityScanService.SecurityFinding checkSingleCoordinate(
            String groupId, String artifactId, String version, String sourceLabel) {
        List<SecurityScanService.SecurityFinding> out = new ArrayList<>(1);
        evaluateCoordinate(groupId, artifactId, version, sourceLabel, null, "", getRules(), out);
        return out.isEmpty() ? null : out.get(0);
    }

    private static void evaluateCoordinate(
            String groupId,
            String artifactId,
            String version,
            String label,
            Path rootJar,
            String sha256,
            List<CveRule> rules,
            List<SecurityScanService.SecurityFinding> out) {
        if (artifactId.isEmpty() || version.isEmpty()) return;
        for (CveRule r : rules) {
            if (r.artifact().equalsIgnoreCase(artifactId)
                    && (groupId.isEmpty() || r.group().equalsIgnoreCase(groupId))) {
                if (compareVersions(version, r.belowVersion()) < 0) {
                    out.add(SecurityScanService.createFinding(
                            SecurityScanService.ThreatCategory.VULNERABLE_LIBRARY_CVE,
                            r.severity(),
                            label + " (" + r.group() + ":" + r.artifact() + ":" + version + ")",
                            rootJar,
                            sha256,
                            r.cve() + " — " + r.summary(),
                            "Detected version " + version + " < safe threshold " + r.belowVersion()));
                }
            }
        }
    }

    private static void evaluateManifestCoordinate(
            String title,
            String version,
            String label,
            Path rootJar,
            String sha256,
            List<CveRule> rules,
            List<SecurityScanService.SecurityFinding> out) {
        String normTitle = title.toLowerCase(Locale.ROOT);
        for (CveRule r : rules) {
            if (normTitle.equals(r.artifact().toLowerCase(Locale.ROOT))
                    || normTitle.equals((r.group() + "." + r.artifact()).toLowerCase(Locale.ROOT))) {
                if (compareVersions(version, r.belowVersion()) < 0) {
                    out.add(SecurityScanService.createFinding(
                            SecurityScanService.ThreatCategory.VULNERABLE_LIBRARY_CVE,
                            r.severity(),
                            label + " (" + r.artifact() + ":" + version + ")",
                            rootJar,
                            sha256,
                            r.cve() + " — " + r.summary(),
                            "Manifest version " + version + " < safe threshold " + r.belowVersion()));
                }
            }
        }
    }

    /**
     * Compares two dotted numeric version strings (stripping qualifiers like {@code -jre}, {@code .Final}, {@code -SNAPSHOT}).
     */
    public static int compareVersions(String v1, String v2) {
        int[] a = parseNumericParts(v1);
        int[] b = parseNumericParts(v2);
        int max = Math.max(a.length, b.length);
        for (int i = 0; i < max; i++) {
            int x = (i < a.length) ? a[i] : 0;
            int y = (i < b.length) ? b[i] : 0;
            if (x != y) {
                return Integer.compare(x, y);
            }
        }
        return 0;
    }

    private static int[] parseNumericParts(String v) {
        if (v == null || v.isBlank()) return new int[]{0};
        String[] tokens = v.trim().split("[._\\-+]");
        List<Integer> nums = new ArrayList<>(tokens.length);
        for (String t : tokens) {
            if (t.isEmpty()) continue;
            int digitsEnd = 0;
            while (digitsEnd < t.length() && Character.isDigit(t.charAt(digitsEnd))) {
                digitsEnd++;
            }
            if (digitsEnd > 0) {
                try {
                    nums.add(Integer.parseInt(t.substring(0, digitsEnd)));
                } catch (NumberFormatException ignored) {
                }
            } else {
                break;
            }
        }
        if (nums.isEmpty()) return new int[]{0};
        int[] res = new int[nums.size()];
        for (int i = 0; i < nums.size(); i++) res[i] = nums.get(i);
        return res;
    }

    private static String firstNonBlank(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private static byte[] readSmall(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(maxBytes, 4096));
        byte[] buf = new byte[4096];
        int rem = maxBytes;
        while (rem > 0) {
            int r = in.read(buf, 0, Math.min(buf.length, rem));
            if (r < 0) break;
            baos.write(buf, 0, r);
            rem -= r;
        }
        return baos.toByteArray();
    }

    public record CveRule(
            String group,
            String artifact,
            String belowVersion,
            String cve,
            SecurityScanService.ThreatSeverity severity,
            String summary
    ) {
    }
}
