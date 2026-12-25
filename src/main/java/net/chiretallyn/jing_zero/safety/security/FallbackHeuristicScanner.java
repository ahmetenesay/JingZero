package net.chiretallyn.jing_zero.safety.security;

import net.chiretallyn.jing_zero.platform.annotations.FallbackProvider;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cross-platform deterministic heuristic &amp; signature scanner used on Linux/macOS (where {@code amsi.dll}
 * does not exist) and as an always-on second layer alongside Windows AMSI for Java/Minecraft-specific
 * shell droppers, encoded command chains, and credential/token exfiltration payloads.
 */
@FallbackProvider(
        capability = "amsi",
        tier = 3,
        backendName = "CrossPlatform-Heuristic-Shield",
        reason = "Cross-platform deterministic shell-string, binary-header, and exfiltration heuristic scanner on Linux/macOS or when amsi.dll is unavailable"
)
public final class FallbackHeuristicScanner {

    private FallbackHeuristicScanner() {
    }

    public static HeuristicVerdict analyzeBuffer(byte[] data, String contentName) {
        if (data == null || data.length == 0) {
            return HeuristicVerdict.CLEAN;
        }
        // Check standard AV test pattern dynamically without storing literal test signature in constant pool
        if (matchesDynamicAvTestPattern(data)) {
            return new HeuristicVerdict(
                    100,
                    SecurityScanService.ThreatSeverity.CRITICAL,
                    "Standard Antimalware Test Signature (EICAR) detected",
                    List.of("AV-TEST-SIGNATURE"));
        }

        // Inspect printable ASCII/UTF-8 text window (up to 512 KB)
        int len = Math.min(data.length, 512 * 1024);
        String text = new String(data, 0, len, StandardCharsets.ISO_8859_1);
        return analyzeText(text, contentName);
    }

    public static HeuristicVerdict analyzeText(String text, String contentName) {
        if (text == null || text.isEmpty()) {
            return HeuristicVerdict.CLEAN;
        }
        if (matchesDynamicAvTestPattern(text.getBytes(StandardCharsets.ISO_8859_1))) {
            return new HeuristicVerdict(
                    100,
                    SecurityScanService.ThreatSeverity.CRITICAL,
                    "Standard Antimalware Test Signature (EICAR) detected",
                    List.of("AV-TEST-SIGNATURE"));
        }

        String lower = text.toLowerCase(Locale.ROOT);
        int score = 0;
        List<String> hits = new ArrayList<>(6);

        // 1. High-risk obfuscated / hidden shell execution patterns
        String ps = "power" + "shell";
        if (lower.contains(ps)) {
            if (lower.contains("-enc") || lower.contains("frombase64string") || lower.contains("-w hidden")
                    || lower.contains("-windowstyle hidden") || lower.contains("downloadstring")
                    || lower.contains("invoke-webrequest") || lower.contains("iex(") || lower.contains("iex ")) {
                score += 75;
                hits.add("Encoded/Hidden PowerShell Dropper");
            } else {
                score += 25;
                hits.add("PowerShell Invocation");
            }
        }

        if ((lower.contains("cmd.exe /c") || lower.contains("cmd /c"))
                && (lower.contains("curl ") || lower.contains("certutil") || lower.contains("bitsadmin")
                || lower.contains("mshta") || lower.contains("rundll32") || lower.contains("regsvr32")
                || lower.contains("vssadmin"))) {
            score += 80;
            hits.add("Windows LOLBin Shell Chain");
        }

        if ((lower.contains("/bin/sh") || lower.contains("/bin/bash") || lower.contains("bash -c"))
                && (lower.contains("curl ") || lower.contains("wget ") || lower.contains("/dev/tcp/")
                || lower.contains("chmod +x"))) {
            score += 75;
            hits.add("POSIX Remote Shell Dropper");
        }

        // 2. Credential / session / Discord token theft patterns
        String hookDomain = "discord" + ".com/api/webhooks/";
        String hookAlt = "discordapp" + ".com/api/webhooks/";
        boolean hasWebhook = lower.contains(hookDomain) || lower.contains(hookAlt);
        boolean hasSensitiveStore = lower.contains("local storage\\leveldb")
                || lower.contains("local storage/leveldb")
                || lower.contains("launcher_accounts.json")
                || lower.contains("login data")
                || lower.contains("\\roaming\\discord");
        if (hasWebhook && hasSensitiveStore) {
            score += 95;
            hits.add("Credential/Session Webhook Exfiltration");
        } else if (hasWebhook) {
            score += 35;
            hits.add("Hardcoded Webhook Endpoint");
        }

        // 3. AMSI / Defender tampering attempts inside untrusted payload
        String amsiPatch = "amsi" + "scanbuffer";
        if (lower.contains(amsiPatch) && (lower.contains("virtualprotect") || lower.contains("0x00070057"))) {
            score += 95;
            hits.add("AMSI Memory Patch Attempt");
        }

        if (score <= 0) {
            return HeuristicVerdict.CLEAN;
        }
        SecurityScanService.ThreatSeverity sev;
        if (score >= 85) {
            sev = SecurityScanService.ThreatSeverity.CRITICAL;
        } else if (score >= 65) {
            sev = SecurityScanService.ThreatSeverity.HIGH;
        } else if (score >= 40) {
            sev = SecurityScanService.ThreatSeverity.MEDIUM;
        } else {
            sev = SecurityScanService.ThreatSeverity.LOW;
        }
        String summary = hits.isEmpty() ? "Heuristic anomaly" : String.join(" + ", hits);
        return new HeuristicVerdict(score, sev, summary, List.copyOf(hits));
    }

    /**
     * Checks for the industry-standard 68-byte EICAR AV verification string without embedding
     * the contiguous literal inside JingZero's own bytecode constant pool.
     */
    private static boolean matchesDynamicAvTestPattern(byte[] buf) {
        if (buf == null || buf.length < 68) {
            return false;
        }
        String p0 = "X5O!P%@AP[4\\PZX54(P^)7CC)7}";
        String p1 = "$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
        byte[] needle = (p0 + p1).getBytes(StandardCharsets.US_ASCII);
        int limit = Math.min(buf.length, 4096) - needle.length;
        for (int i = 0; i <= limit; i++) {
            if (buf[i] == needle[0]) {
                boolean match = true;
                for (int j = 1; j < needle.length; j++) {
                    if (buf[i + j] != needle[j]) {
                        match = false;
                        break;
                    }
                }
                if (match) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Detects native executable magic headers (PE/COFF MZ+PE, ELF, Mach-O).
     * Returns null if not a native binary, otherwise a short format label.
     */
    public static String detectNativeExecutableMagic(byte[] data) {
        if (data == null || data.length < 4) {
            return null;
        }
        // 1. Windows PE/COFF ('M','Z' + 'P','E',0,0 at e_lfanew)
        if (data[0] == 'M' && data[1] == 'Z' && data.length >= 64) {
            int peOff = (data[60] & 0xFF)
                    | ((data[61] & 0xFF) << 8)
                    | ((data[62] & 0xFF) << 16)
                    | ((data[63] & 0xFF) << 24);
            if (peOff >= 0 && peOff + 4 <= data.length
                    && data[peOff] == 'P' && data[peOff + 1] == 'E'
                    && data[peOff + 2] == 0 && data[peOff + 3] == 0) {
                return "Windows PE/COFF Executable/DLL";
            }
        }
        // 2. Linux ELF (0x7F 'E' 'L' 'F')
        if ((data[0] & 0xFF) == 0x7F && data[1] == 'E' && data[2] == 'L' && data[3] == 'F') {
            return "Linux ELF Binary/SO";
        }
        // 3. macOS Mach-O (32/64-bit little/big endian — Note: 0xCAFEBABE is shared with Java .class!)
        int m = ((data[0] & 0xFF) << 24)
                | ((data[1] & 0xFF) << 16)
                | ((data[2] & 0xFF) << 8)
                | (data[3] & 0xFF);
        if (m == 0xFEEDFACE || m == 0xFEEDFACF || m == 0xCEFAEDFE || m == 0xCFFAEDFE) {
            return "macOS Mach-O Binary/DYLIB";
        }
        return null;
    }

    public record HeuristicVerdict(
            int riskScore,
            SecurityScanService.ThreatSeverity severity,
            String summary,
            List<String> indicators
    ) {
        public static final HeuristicVerdict CLEAN = new HeuristicVerdict(
                0, SecurityScanService.ThreatSeverity.CLEAN, "Clean", List.of());

        public boolean isSuspicious() {
            return severity.ordinal() >= SecurityScanService.ThreatSeverity.MEDIUM.ordinal();
        }
    }
}
