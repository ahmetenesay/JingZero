package net.chiretallyn.jing_zero.safety.security;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Zero-ClassLoad Mod JAR, Nested JAR-in-JAR, JVM {@code .class} Constant Pool, Shell-String,
 * and Disguised Native Binary / Script Inspector.
 * <p>
 * Parses JVM {@code 0xCAFEBABE} constant pools directly in binary without loading untrusted classes,
 * scoring multi-signal malware behaviors (encoded shell execution, LOLBins, Fractureiser-style
 * credential/session theft, and disguised PE/ELF/Mach-O payloads) and forwarding suspicious buffers
 * directly to {@link WindowsAmsiBridge}.
 */
public final class JarAndBytecodeInspector {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-BytecodeInspector");

    private static final Set<String> DANGEROUS_SCRIPT_EXTENSIONS = Set.of(
            ".ps1", ".bat", ".cmd", ".vbs", ".vbe", ".hta", ".scr", ".pif", ".msi"
    );
    private static final Set<String> EXPECTED_NATIVE_EXTENSIONS = Set.of(
            ".dll", ".so", ".dylib", ".jnilib"
    );

    private static final int MAX_ENTRY_SCAN_BYTES = 16 * 1024 * 1024;

    private JarAndBytecodeInspector() {
    }

    public static List<SecurityScanService.SecurityFinding> inspectModJar(
            Path jarPath,
            String jarSha256,
            WindowsAmsiBridge amsiBridge) {
        List<SecurityScanService.SecurityFinding> findings = new ArrayList<>();
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            return findings;
        }
        String fileName = jarPath.getFileName().toString();
        if (SecurityScanService.isOwnCodeSource(jarPath)) {
            return findings;
        }

        try (InputStream fis = Files.newInputStream(jarPath)) {
            inspectZipStream(fis, fileName, jarPath, jarSha256, amsiBridge, findings, 0);
        } catch (Throwable t) {
            LOGGER.debug("[BytecodeInspector] Error inspecting {}: {}", fileName, t.getMessage());
        }
        return findings;
    }

    private static void inspectZipStream(
            InputStream rawIn,
            String containerLabel,
            Path rootJarPath,
            String rootSha256,
            WindowsAmsiBridge amsiBridge,
            List<SecurityScanService.SecurityFinding> outFindings,
            int nestingDepth) throws IOException {
        if (nestingDepth > 2 || outFindings.size() >= 12) {
            return;
        }
        ZipInputStream zis = new ZipInputStream(rawIn);
        ZipEntry entry;
        int entriesSeen = 0;
        while ((entry = zis.getNextEntry()) != null) {
            if (++entriesSeen > 32_768 || outFindings.size() >= 12) {
                break;
            }
            if (entry.isDirectory()) {
                continue;
            }
            String entryName = entry.getName();
            String lowerName = entryName.toLowerCase(Locale.ROOT);
            String fullLabel = containerLabel + "!/" + entryName;

            // Check Zip-Slip traversal inside mod archive
            if (entryName.contains("../") || entryName.contains("..\\") || entryName.startsWith("/")) {
                outFindings.add(SecurityScanService.createFinding(
                        SecurityScanService.ThreatCategory.EMBEDDED_NATIVE_OR_SCRIPT,
                        SecurityScanService.ThreatSeverity.HIGH,
                        fullLabel, rootJarPath, rootSha256,
                        "Archive path-traversal entry (" + entryName + ")",
                        "Mod archive contains relative parent traversal entry capable of arbitrary file overwrite on extraction."));
                continue;
            }

            // Nested Jar-in-Jar (Forge JarJar / META-INF/jars)
            if (lowerName.endsWith(".jar") && nestingDepth < 2) {
                byte[] nestedBytes = readBounded(zis, MAX_ENTRY_SCAN_BYTES);
                if (nestedBytes.length > 0) {
                    inspectZipStream(new ByteArrayInputStream(nestedBytes), fullLabel, rootJarPath,
                            rootSha256, amsiBridge, outFindings, nestingDepth + 1);
                }
                continue;
            }

            // Embedded scripts (.ps1, .bat, .vbs, .hta, .scr) inside a Java mod JAR
            String ext = extractExtension(lowerName);
            if (DANGEROUS_SCRIPT_EXTENSIONS.contains(ext)) {
                byte[] scriptBytes = readBounded(zis, 2 * 1024 * 1024);
                WindowsAmsiBridge.AmsiVerdict av = (amsiBridge != null && amsiBridge.isActive())
                        ? amsiBridge.scanBuffer(scriptBytes, fullLabel)
                        : WindowsAmsiBridge.AmsiVerdict.NOT_SCANNED;
                FallbackHeuristicScanner.HeuristicVerdict hv = FallbackHeuristicScanner.analyzeBuffer(scriptBytes, fullLabel);
                SecurityScanService.ThreatSeverity sev = av.malwareDetected()
                        ? SecurityScanService.ThreatSeverity.CRITICAL
                        : (hv.isSuspicious() ? hv.severity() : SecurityScanService.ThreatSeverity.HIGH);
                outFindings.add(SecurityScanService.createFinding(
                        av.malwareDetected() ? SecurityScanService.ThreatCategory.AMSI_MALWARE
                                : SecurityScanService.ThreatCategory.EMBEDDED_NATIVE_OR_SCRIPT,
                        sev, fullLabel, rootJarPath, rootSha256,
                        "Embedded OS script inside mod JAR (" + ext + ")",
                        av.malwareDetected()
                                ? "Windows AMSI flagged embedded script (AMSI_RESULT=" + av.rawAmsiResult() + ")."
                                : "Executable OS script packaged inside mod JAR: " + hv.summary()));
                continue;
            }

            if (lowerName.endsWith(".class")) {
                String internalClass = entryName.substring(0, entryName.length() - 6);
                // Do NOT skip classes inside 3rd-party mod JARs by spoofable package prefix (e.g. fake net/minecraft/*).
                // JingZero's own code-source JAR is already skipped via SecurityScanService.isOwnCodeSource(jarPath).
                byte[] classBytes = readBounded(zis, 4 * 1024 * 1024);
                inspectClassBytecode(classBytes, internalClass, fullLabel, rootJarPath, rootSha256, amsiBridge, outFindings);
            } else {
                // Sample header/content to catch disguised PE/ELF/Mach-O executables hidden as .png/.dat/.bin
                byte[] head = readBounded(zis, EXPECTED_NATIVE_EXTENSIONS.contains(ext) ? MAX_ENTRY_SCAN_BYTES : 65_536);
                String magic = FallbackHeuristicScanner.detectNativeExecutableMagic(head);
                if (magic != null) {
                    if (!EXPECTED_NATIVE_EXTENSIONS.contains(ext) && !lowerName.endsWith(".exe")) {
                        // Disguised native binary hidden under non-binary extension!
                        WindowsAmsiBridge.AmsiVerdict av = (amsiBridge != null && amsiBridge.isActive())
                                ? amsiBridge.scanBuffer(head, fullLabel)
                                : WindowsAmsiBridge.AmsiVerdict.NOT_SCANNED;
                        outFindings.add(SecurityScanService.createFinding(
                                av.malwareDetected() ? SecurityScanService.ThreatCategory.AMSI_MALWARE
                                        : SecurityScanService.ThreatCategory.EMBEDDED_NATIVE_OR_SCRIPT,
                                av.malwareDetected() ? SecurityScanService.ThreatSeverity.CRITICAL
                                        : SecurityScanService.ThreatSeverity.HIGH,
                                fullLabel, rootJarPath, rootSha256,
                                "Disguised " + magic + " hidden as '" + ext + "'",
                                "Entry header matches " + magic + " despite deceptive extension."));
                    } else if (lowerName.endsWith(".exe")) {
                        WindowsAmsiBridge.AmsiVerdict av = (amsiBridge != null && amsiBridge.isActive())
                                ? amsiBridge.scanBuffer(head, fullLabel)
                                : WindowsAmsiBridge.AmsiVerdict.NOT_SCANNED;
                        outFindings.add(SecurityScanService.createFinding(
                                av.malwareDetected() ? SecurityScanService.ThreatCategory.AMSI_MALWARE
                                        : SecurityScanService.ThreatCategory.EMBEDDED_NATIVE_OR_SCRIPT,
                                av.malwareDetected() ? SecurityScanService.ThreatSeverity.CRITICAL
                                        : SecurityScanService.ThreatSeverity.MEDIUM,
                                fullLabel, rootJarPath, rootSha256,
                                "Bundled Windows .exe inside mod JAR",
                                av.malwareDetected()
                                        ? "Windows AMSI detected malware in bundled .exe (result=" + av.rawAmsiResult() + ")."
                                        : "Standalone Windows executable bundled inside mod archive."));
                    } else if (amsiBridge != null && amsiBridge.isActive()) {
                        // Legitimate-extension native (.dll/.so/.dylib): scan quietly through AMSI!
                        WindowsAmsiBridge.AmsiVerdict av = amsiBridge.scanBuffer(head, fullLabel);
                        if (av.malwareDetected() || av.adminBlocked()) {
                            outFindings.add(SecurityScanService.createFinding(
                                    SecurityScanService.ThreatCategory.AMSI_MALWARE,
                                    SecurityScanService.ThreatSeverity.CRITICAL,
                                    fullLabel, rootJarPath, rootSha256,
                                    "AMSI detected threat in bundled native library (" + entryName + ")",
                                    "Windows AMSI result=" + av.rawAmsiResult() + " on embedded " + magic));
                        }
                    }
                }
            }
        }
    }

    public static void inspectClassBytecode(
            byte[] classBytes,
            String internalClassName,
            String displayLabel,
            Path sourcePath,
            String sha256,
            WindowsAmsiBridge amsiBridge,
            List<SecurityScanService.SecurityFinding> outFindings) {
        if (classBytes == null || classBytes.length < 24) {
            return;
        }
        int magic = readU4(classBytes, 0);
        if (magic != 0xCAFEBABE) {
            return;
        }

        List<String> utf8Pool = extractConstantPoolUtf8(classBytes);
        if (utf8Pool.isEmpty()) {
            return;
        }

        boolean hasProcessExec = false;
        boolean hasNetworkApi = false;
        boolean hasDynamicDefine = false;
        boolean hasNativeLoad = false;
        boolean hasSensitiveTarget = false;
        List<String> shellHits = new ArrayList<>(4);

        StringBuilder joinedSample = new StringBuilder(Math.min(classBytes.length, 16_384));
        for (String s : utf8Pool) {
            if (s == null || s.isEmpty()) continue;
            if (s.equals("java/lang/Runtime") || s.equals("java/lang/ProcessBuilder")) {
                hasProcessExec = true;
            } else if (s.equals("java/net/URL") || s.equals("java/net/Socket")
                    || s.equals("java/net/HttpURLConnection") || s.startsWith("java/net/http/HttpClient")) {
                hasNetworkApi = true;
            } else if (s.equals("defineClass") || s.equals("defineAnonymousClass") || s.equals("defineHiddenClass")) {
                hasDynamicDefine = true;
            } else if (s.equals("loadLibrary") || s.equals("libraryLookup")
                    || (s.equals("load") && utf8Pool.contains("java/lang/System"))) {
                hasNativeLoad = true;
            }

            String low = s.toLowerCase(Locale.ROOT);
            if (low.contains("local storage\\leveldb") || low.contains("local storage/leveldb")
                    || low.contains("launcher_accounts.json") || low.contains("discord.com/api/webhooks")
                    || low.contains("discordapp.com/api/webhooks")) {
                hasSensitiveTarget = true;
            }
            if (low.contains("powershell") || low.contains("cmd.exe") || low.contains("/bin/sh")
                    || low.contains("/bin/bash") || low.contains("certutil") || low.contains("bitsadmin")
                    || low.contains("invoke-webrequest") || low.contains("frombase64string")
                    || low.contains("discord.com/api/webhooks")) {
                if (joinedSample.length() < 32_768) {
                    joinedSample.append(s).append('\n');
                }
                if (shellHits.size() < 4) {
                    shellHits.add(s.length() > 72 ? s.substring(0, 69) + "..." : s);
                }
            }
        }

        int score = 0;
        List<String> reasons = new ArrayList<>(5);

        if (!joinedSample.isEmpty()) {
            FallbackHeuristicScanner.HeuristicVerdict hv =
                    FallbackHeuristicScanner.analyzeText(joinedSample.toString(), displayLabel);
            score += hv.riskScore();
            if (!hv.indicators().isEmpty()) {
                reasons.addAll(hv.indicators());
            }
        }

        if (hasProcessExec && hasNetworkApi && !shellHits.isEmpty()) {
            score += 45;
            reasons.add("ProcessBuilder/Runtime + Network + Shell Strings");
        }
        if (hasSensitiveTarget && hasNetworkApi) {
            score += 85;
            reasons.add("Credential/Token Store + Outbound Network Exfiltration");
        }
        if (hasDynamicDefine && hasNetworkApi && (hasProcessExec || hasNativeLoad)) {
            score += 50;
            reasons.add("Remote Dynamic defineClass Dropper Pattern");
        }

        if (score < 50) {
            return;
        }

        // Forward suspicious bytecode buffer directly to Windows AMSI as well
        WindowsAmsiBridge.AmsiVerdict av = (amsiBridge != null && amsiBridge.isActive())
                ? amsiBridge.scanBuffer(classBytes, displayLabel)
                : WindowsAmsiBridge.AmsiVerdict.NOT_SCANNED;

        SecurityScanService.ThreatSeverity sev;
        SecurityScanService.ThreatCategory cat;
        if (av.malwareDetected()) {
            sev = SecurityScanService.ThreatSeverity.CRITICAL;
            cat = SecurityScanService.ThreatCategory.AMSI_MALWARE;
            reasons.add(0, "AMSI_RESULT=" + av.rawAmsiResult());
        } else {
            cat = SecurityScanService.ThreatCategory.MOD_BYTECODE_SHELL;
            sev = (score >= 90) ? SecurityScanService.ThreatSeverity.CRITICAL
                    : (score >= 70 ? SecurityScanService.ThreatSeverity.HIGH
                    : SecurityScanService.ThreatSeverity.MEDIUM);
        }

        String summary = String.join(" + ", reasons);
        String detail = "Class: " + internalClassName + " | Score=" + score
                + (shellHits.isEmpty() ? "" : " | Strings=" + shellHits);
        outFindings.add(SecurityScanService.createFinding(cat, sev, displayLabel, sourcePath, sha256, summary, detail));
    }

    /**
     * Fast, allocation-bounded JVM ClassFile Constant Pool UTF-8 reader (supports Java 8..25 tags 1..20).
     */
    public static List<String> extractConstantPoolUtf8(byte[] b) {
        List<String> out = new ArrayList<>(64);
        if (b == null || b.length < 10 || readU4(b, 0) != 0xCAFEBABE) {
            return out;
        }
        int cpCount = readU2(b, 8);
        int pos = 10;
        for (int i = 1; i < cpCount && pos < b.length; i++) {
            int tag = b[pos++] & 0xFF;
            switch (tag) {
                case 1 -> { // CONSTANT_Utf8
                    if (pos + 2 > b.length) return out;
                    int utfLen = readU2(b, pos);
                    pos += 2;
                    if (pos + utfLen > b.length) return out;
                    if (utfLen >= 3 && utfLen <= 4096) {
                        out.add(new String(b, pos, utfLen, StandardCharsets.UTF_8));
                    }
                    pos += utfLen;
                }
                case 3, 4, 9, 10, 11, 12, 17, 18 -> pos += 4;
                case 5, 6 -> { // Long / Double occupy 2 constant-pool slots
                    pos += 8;
                    i++;
                }
                case 7, 8, 16, 19, 20 -> pos += 2;
                case 15 -> pos += 3; // MethodHandle
                default -> {
                    return out; // Corrupt/unknown constant pool tag — bail safely
                }
            }
        }
        return out;
    }

    private static int readU2(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    private static int readU4(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
                | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    private static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(maxBytes, 16_384));
        byte[] buf = new byte[8192];
        int remaining = maxBytes;
        while (remaining > 0) {
            int r = in.read(buf, 0, Math.min(buf.length, remaining));
            if (r < 0) break;
            baos.write(buf, 0, r);
            remaining -= r;
        }
        return baos.toByteArray();
    }

    private static String extractExtension(String lowerName) {
        int slash = Math.max(lowerName.lastIndexOf('/'), lowerName.lastIndexOf('\\'));
        int dot = lowerName.lastIndexOf('.');
        return (dot > slash) ? lowerName.substring(dot) : "";
    }
}
