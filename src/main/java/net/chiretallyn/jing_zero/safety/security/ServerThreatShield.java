package net.chiretallyn.jing_zero.safety.security;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Multi-layer shield against malicious multiplayer servers:
 * <ul>
 *   <li><b>Server Resource Pack ZIP Shield:</b> Blocks Zip-Slip ({@code ../}), Zip-Bombs (ratio &gt; 100:1,
 *       excessive entry count or total uncompressed size), embedded executables/scripts/classes, and runs
 *       Windows AMSI {@code AmsiScanBuffer} before mounting.</li>
 *   <li><b>SSRF &amp; Scheme Guard:</b> Blocks {@code file://}, {@code jar:}, {@code javascript:}, UNC paths,
 *       and loopback/link-local SSRF resource pack URLs.</li>
 *   <li><b>Log4Shell / JNDI Neutralizer:</b> Detects and strips {@code ${jndi:...}}, {@code ${env:...}},
 *       {@code ${sys:...}} and nested lookup obfuscations from server chat, prompts, and packets.</li>
 *   <li><b>Custom Payload &amp; NBT Bomb Guard:</b> Caps oversized custom payloads, inspects suspicious binary
 *       magic headers, and prunes deeply nested / node-explosion NBT trees.</li>
 * </ul>
 */
public final class ServerThreatShield {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-ServerShield");

    private static final Set<String> FORBIDDEN_PACK_EXTENSIONS = Set.of(
            ".exe", ".dll", ".so", ".dylib", ".jnilib", ".bat", ".cmd", ".ps1",
            ".vbs", ".vbe", ".hta", ".scr", ".msi", ".jar", ".class", ".sh", ".py"
    );

    private static final Set<String> DANGEROUS_CLICK_URL_EXTENSIONS = Set.of(
            ".exe", ".msi", ".bat", ".cmd", ".ps1", ".vbs", ".hta", ".scr", ".pif", ".cpl", ".dll"
    );

    private static final int MAX_ZIP_ENTRIES = 65_535;
    private static final double MAX_COMPRESSION_RATIO = 100.0;

    private ServerThreatShield() {
    }

    /**
     * Validates a server-pushed resource pack URL before initiating any HTTP download.
     */
    public static boolean validateResourcePackUrl(String rawUrl) {
        JZSecurityConfig cfg = JZSecurityConfig.getInstance();
        if (!cfg.isServerThreatShieldEnabled()) {
            return true;
        }
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.length() > 2048) {
            return false;
        }
        if (containsJndiOrLookupExploit(rawUrl) || rawUrl.startsWith("\\\\")) {
            recordServerFinding(SecurityScanService.ThreatCategory.SERVER_URL_OR_JNDI,
                    SecurityScanService.ThreatSeverity.CRITICAL,
                    rawUrl, "Blocked malicious JNDI/UNC server resource-pack URL", rawUrl);
            return false;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                recordServerFinding(SecurityScanService.ThreatCategory.SERVER_RESOURCE_PACK,
                        SecurityScanService.ThreatSeverity.HIGH,
                        rawUrl, "Blocked non-HTTP(S) server resource-pack scheme '" + scheme + "'", rawUrl);
                return false;
            }
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                return false;
            }
            if (!cfg.isAllowLocalhostServerPacks()) {
                String h = host.toLowerCase(Locale.ROOT);
                if ("localhost".equals(h) || h.startsWith("127.") || h.startsWith("169.254.")
                        || "::1".equals(h) || "[::1]".equals(h) || "0.0.0.0".equals(h)) {
                    recordServerFinding(SecurityScanService.ThreatCategory.SERVER_RESOURCE_PACK,
                            SecurityScanService.ThreatSeverity.HIGH,
                            rawUrl, "Blocked loopback/link-local SSRF server resource-pack URL", rawUrl);
                    return false;
                }
                // Check numeric IP literals without DNS blocking if literal loopback/link-local
                if (Character.digit(h.charAt(0), 10) >= 0 || h.startsWith("[")) {
                    InetAddress addr = InetAddress.getByName(host);
                    if (addr.isLoopbackAddress() || addr.isLinkLocalAddress() || addr.isAnyLocalAddress()) {
                        recordServerFinding(SecurityScanService.ThreatCategory.SERVER_RESOURCE_PACK,
                                SecurityScanService.ThreatSeverity.HIGH,
                                rawUrl, "Blocked local SSRF IP in server resource-pack URL", rawUrl);
                        return false;
                    }
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Audits a downloaded server resource-pack ZIP file before Minecraft mounts it into {@code PackRepository}.
     *
     * @return {@code true} if safe to mount, {@code false} if malicious (and quarantined).
     */
    public static boolean inspectResourcePackArchive(Path zipPath, String sourceLabel) {
        JZSecurityConfig cfg = JZSecurityConfig.getInstance();
        if (!cfg.isServerThreatShieldEnabled() || zipPath == null || !Files.isRegularFile(zipPath)) {
            return true;
        }
        String label = (sourceLabel != null && !sourceLabel.isBlank()) ? sourceLabel : zipPath.getFileName().toString();
        long maxTotalBytes = (long) cfg.getMaxServerPackUncompressedMb() * 1024L * 1024L;
        String sha = SecurityScanService.computeFileSha256(zipPath);

        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
            int entryCount = 0;
            long totalUncompressed = 0L;
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (++entryCount > MAX_ZIP_ENTRIES) {
                    failAndQuarantinePack(zipPath, sha, label,
                            "Zip-Bomb detected in server resource pack (> " + MAX_ZIP_ENTRIES + " entries)",
                            "Entry count limit exceeded");
                    return false;
                }
                String name = entry.getName();
                if (isPathTraversal(name)) {
                    failAndQuarantinePack(zipPath, sha, label,
                            "Zip-Slip path traversal in server resource pack (" + name + ")",
                            "Malicious entry escapes pack root");
                    return false;
                }
                if (entry.isDirectory()) {
                    continue;
                }

                String lower = name.toLowerCase(Locale.ROOT);
                String ext = extractExt(lower);
                if (FORBIDDEN_PACK_EXTENSIONS.contains(ext)) {
                    failAndQuarantinePack(zipPath, sha, label,
                            "Forbidden executable/code file inside server resource pack (" + name + ")",
                            "Resource packs must never contain executable code or scripts (" + ext + ").");
                    return false;
                }

                // Stream-verify actual uncompressed size and magic header (never trust spoofed ZIP header size alone!)
                long compSize = Math.max(1L, entry.getCompressedSize());
                long entryRead = 0L;
                byte[] head = new byte[64];
                int headFilled = 0;
                byte[] chunk = new byte[16_384];
                try (InputStream in = zf.getInputStream(entry)) {
                    int r;
                    while ((r = in.read(chunk)) > 0) {
                        if (headFilled < head.length) {
                            int copy = Math.min(head.length - headFilled, r);
                            System.arraycopy(chunk, 0, head, headFilled, copy);
                            headFilled += copy;
                        }
                        entryRead += r;
                        totalUncompressed += r;
                        if (totalUncompressed > maxTotalBytes) {
                            failAndQuarantinePack(zipPath, sha, label,
                                    "Zip-Bomb uncompressed size exceeded " + cfg.getMaxServerPackUncompressedMb() + " MB",
                                    "Aborted inflation at entry " + name);
                            return false;
                        }
                        if (entryRead > 1_048_576L && ((double) entryRead / (double) compSize) > MAX_COMPRESSION_RATIO) {
                            failAndQuarantinePack(zipPath, sha, label,
                                    "Zip-Bomb extreme compression ratio (> 100:1) in server resource pack",
                                    "Entry " + name + " inflated " + entryRead + " B from " + compSize + " B");
                            return false;
                        }
                    }
                }

                if (headFilled >= 4) {
                    String nativeMagic = FallbackHeuristicScanner.detectNativeExecutableMagic(head);
                    boolean javaClassMagic = ((head[0] & 0xFF) == 0xCA && (head[1] & 0xFF) == 0xFE
                            && (head[2] & 0xFF) == 0xBA && (head[3] & 0xFF) == 0xBE);
                    if (nativeMagic != null || javaClassMagic) {
                        failAndQuarantinePack(zipPath, sha, label,
                                "Disguised binary payload inside server resource pack (" + name + ")",
                                javaClassMagic ? "Disguised Java .class bytecode" : ("Disguised " + nativeMagic));
                        return false;
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("[ServerShield] Rejecting malformed/corrupt server resource pack {}: {}", zipPath, e.getMessage());
            return false;
        }

        // Scan raw archive buffer through Windows AMSI + heuristics if <= 32 MB
        try {
            long rawSize = Files.size(zipPath);
            if (rawSize > 0L && rawSize <= 32L * 1024L * 1024L) {
                byte[] bytes = Files.readAllBytes(zipPath);
                SecurityScanService.SecurityFinding f = SecurityScanService.getInstance().scanBuffer(
                        bytes, label,
                        new SecurityScanService.ScanContext(
                                label, zipPath, SecurityScanService.ThreatCategory.SERVER_RESOURCE_PACK, true));
                if (f != null && f.severity().ordinal() >= SecurityScanService.ThreatSeverity.HIGH.ordinal()) {
                    SecurityScanService.getInstance().quarantineFinding(f);
                    return false;
                }
            }
        } catch (IOException ignored) {
        }

        return true;
    }

    private static void failAndQuarantinePack(Path zipPath, String sha, String label, String summary, String detail) {
        SecurityScanService svc = SecurityScanService.getInstance();
        SecurityScanService.SecurityFinding f = SecurityScanService.createFinding(
                SecurityScanService.ThreatCategory.SERVER_RESOURCE_PACK,
                SecurityScanService.ThreatSeverity.CRITICAL,
                label, zipPath, sha, summary, detail);
        svc.recordFinding(f);
        svc.quarantineFinding(f);
    }

    /**
     * Validates a chat/MOTD {@code ClickEvent.Action.OPEN_URL} target before opening in browser/OS shell.
     */
    public static boolean validateClickUrl(String rawUrl) {
        if (!JZSecurityConfig.getInstance().isServerThreatShieldEnabled()) {
            return true;
        }
        if (rawUrl == null || rawUrl.isBlank() || rawUrl.length() > 2048) {
            return false;
        }
        if (containsJndiOrLookupExploit(rawUrl)) {
            recordServerFinding(SecurityScanService.ThreatCategory.SERVER_URL_OR_JNDI,
                    SecurityScanService.ThreatSeverity.CRITICAL,
                    rawUrl, "Blocked Log4Shell/JNDI lookup inside clickable link", rawUrl);
            return false;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                recordServerFinding(SecurityScanService.ThreatCategory.SERVER_URL_OR_JNDI,
                        SecurityScanService.ThreatSeverity.HIGH,
                        rawUrl, "Blocked dangerous non-HTTP(S) link scheme '" + scheme + ":'",
                        "Only http:// and https:// links are permitted from chat/UI.");
                return false;
            }
            String path = uri.getPath() != null ? uri.getPath().toLowerCase(Locale.ROOT) : "";
            String ext = extractExt(path);
            if (DANGEROUS_CLICK_URL_EXTENSIONS.contains(ext)) {
                recordServerFinding(SecurityScanService.ThreatCategory.SERVER_URL_OR_JNDI,
                        SecurityScanService.ThreatSeverity.HIGH,
                        rawUrl, "Blocked direct executable download link (" + ext + ")", rawUrl);
                return false;
            }
            return true;
        } catch (Exception e) {
            recordServerFinding(SecurityScanService.ThreatCategory.SERVER_URL_OR_JNDI,
                    SecurityScanService.ThreatSeverity.MEDIUM,
                    rawUrl, "Blocked malformed clickable URL", rawUrl);
            return false;
        }
    }

    /**
     * Inspects an incoming {@code ClientboundCustomPayloadPacket} without mutating {@code FriendlyByteBuf.readerIndex()}.
     *
     * @return {@code true} if allowed, {@code false} if malicious/oversized packet should be dropped.
     */
    public static boolean allowCustomPayload(String channelId, byte[] previewHead, int readableBytes) {
        JZSecurityConfig cfg = JZSecurityConfig.getInstance();
        if (!cfg.isServerThreatShieldEnabled()) {
            return true;
        }
        int maxBytes = cfg.getMaxCustomPayloadKb() * 1024;
        if (readableBytes > maxBytes) {
            recordServerFinding(SecurityScanService.ThreatCategory.SERVER_PACKET_OR_NBT,
                    SecurityScanService.ThreatSeverity.HIGH,
                    "custom_payload:" + channelId,
                    "Dropped oversized custom payload packet (" + (readableBytes / 1024) + " KB)",
                    "Channel=" + channelId + " exceeded limit of " + cfg.getMaxCustomPayloadKb() + " KB");
            return false;
        }
        if (previewHead != null && previewHead.length >= 4) {
            String magic = FallbackHeuristicScanner.detectNativeExecutableMagic(previewHead);
            boolean classMagic = ((previewHead[0] & 0xFF) == 0xCA && (previewHead[1] & 0xFF) == 0xFE
                    && (previewHead[2] & 0xFF) == 0xBA && (previewHead[3] & 0xFF) == 0xBE);
            if (magic == null && !classMagic && previewHead.length >= 16) {
                // Scan interior of sampled payload window for embedded ELF / Mach-O / PE+MZ / class magic headers
                for (int off = 1; off + 4 <= previewHead.length; off++) {
                    int b0 = previewHead[off] & 0xFF;
                    if (b0 == 0x7F && previewHead[off + 1] == 'E' && previewHead[off + 2] == 'L' && previewHead[off + 3] == 'F') {
                        magic = "Embedded Linux ELF Binary/SO (offset=" + off + ")";
                        break;
                    }
                    if (b0 == 0xCA && (previewHead[off + 1] & 0xFF) == 0xFE
                            && (previewHead[off + 2] & 0xFF) == 0xBA && (previewHead[off + 3] & 0xFF) == 0xBE) {
                        classMagic = true;
                        break;
                    }
                    if (b0 == 'M' && previewHead[off + 1] == 'Z' && off + 68 <= previewHead.length) {
                        int peOff = (previewHead[off + 60] & 0xFF)
                                | ((previewHead[off + 61] & 0xFF) << 8)
                                | ((previewHead[off + 62] & 0xFF) << 16)
                                | ((previewHead[off + 63] & 0xFF) << 24);
                        if (peOff > 0 && off + peOff + 4 <= previewHead.length
                                && previewHead[off + peOff] == 'P' && previewHead[off + peOff + 1] == 'E'
                                && previewHead[off + peOff + 2] == 0 && previewHead[off + peOff + 3] == 0) {
                            magic = "Embedded Windows PE/COFF Binary (offset=" + off + ")";
                            break;
                        }
                    }
                }
            }
            if (magic != null || classMagic) {
                SecurityScanService.SecurityFinding f = SecurityScanService.getInstance().scanBuffer(
                        previewHead, "custom_payload:" + channelId,
                        new SecurityScanService.ScanContext(
                                "custom_payload:" + channelId, null,
                                SecurityScanService.ThreatCategory.SERVER_PACKET_OR_NBT, true));
                if (f == null) {
                    recordServerFinding(SecurityScanService.ThreatCategory.SERVER_PACKET_OR_NBT,
                            SecurityScanService.ThreatSeverity.CRITICAL,
                            "custom_payload:" + channelId,
                            "Blocked raw binary executable/bytecode streamed over custom_payload",
                            classMagic ? "Java 0xCAFEBABE bytecode header" : magic);
                }
                return false;
            }
            String sample = new String(previewHead, java.nio.charset.StandardCharsets.ISO_8859_1);
            if (containsJndiOrLookupExploit(sample)) {
                recordServerFinding(SecurityScanService.ThreatCategory.SERVER_URL_OR_JNDI,
                        SecurityScanService.ThreatSeverity.CRITICAL,
                        "custom_payload:" + channelId,
                        "Blocked JNDI/lookup exploit payload in custom_payload",
                        "Channel=" + channelId);
                return false;
            }
        }
        return true;
    }

    /**
     * Iterative, allocation-light NBT depth &amp; total-node complexity sanitizer.
     * Clears abusive subtrees that exceed {@code maxNbtDepth} or {@code maxNbtTotalNodes} to prevent crash/OOM bombs.
     */
    public static void enforceNbtSafetyLimits(CompoundTag root) {
        JZSecurityConfig cfg = JZSecurityConfig.getInstance();
        if (root == null || !cfg.isServerThreatShieldEnabled()) {
            return;
        }
        int maxDepth = cfg.getMaxNbtDepth();
        int maxNodes = cfg.getMaxNbtTotalNodes();

        record Frame(Tag tag, int depth) {
        }
        ArrayDeque<Frame> stack = new ArrayDeque<>(64);
        stack.push(new Frame(root, 0));
        int visited = 0;

        while (!stack.isEmpty()) {
            Frame cur = stack.pop();
            if (++visited > maxNodes) {
                root.getAllKeys().clear();
                recordServerFinding(SecurityScanService.ThreatCategory.SERVER_PACKET_OR_NBT,
                        SecurityScanService.ThreatSeverity.HIGH,
                        "NBT-Stream",
                        "Neutralized NBT node-explosion DoS bomb (> " + maxNodes + " tags)",
                        "Cleared excessive NBT payload before OOM.");
                return;
            }
            if (cur.depth() > maxDepth) {
                if (cur.tag() instanceof CompoundTag ct) {
                    ct.getAllKeys().clear();
                } else if (cur.tag() instanceof ListTag lt) {
                    lt.clear();
                }
                recordServerFinding(SecurityScanService.ThreatCategory.SERVER_PACKET_OR_NBT,
                        SecurityScanService.ThreatSeverity.HIGH,
                        "NBT-Stream",
                        "Pruned deeply nested NBT bomb (depth > " + maxDepth + ")",
                        "Truncated nested branch cleanly.");
                continue;
            }
            if (cur.tag() instanceof CompoundTag ct) {
                for (String key : ct.getAllKeys()) {
                    Tag child = ct.get(key);
                    if (child instanceof CompoundTag || child instanceof ListTag) {
                        stack.push(new Frame(child, cur.depth() + 1));
                    } else {
                        visited++;
                    }
                }
            } else if (cur.tag() instanceof ListTag lt) {
                for (int i = 0; i < lt.size(); i++) {
                    Tag child = lt.get(i);
                    if (child instanceof CompoundTag || child instanceof ListTag) {
                        stack.push(new Frame(child, cur.depth() + 1));
                    } else {
                        visited++;
                    }
                }
            }
        }
    }

    /**
     * Detects Log4Shell / Commons-Text style lookup expressions (including nested {@code ${${::-j}ndi:...}}).
     */
    public static boolean containsJndiOrLookupExploit(String text) {
        if (text == null || text.length() < 6 || !text.contains("${")) {
            return false;
        }
        String low = text.toLowerCase(Locale.ROOT);
        if (low.contains("${jndi:") || low.contains("${env:") || low.contains("${sys:")
                || low.contains("${java:") || low.contains("${script:") || low.contains("${url:")
                || low.contains("${dns:") || low.contains("${lower:") || low.contains("${upper:")
                || low.contains("${::-")) {
            return true;
        }
        // Strip nested ${...} punctuation to catch de-obfuscated "jndi:ldap" / "jndi:rmi"
        String collapsed = low.replaceAll("[${}:\\-]", "");
        return collapsed.contains("jndildap") || collapsed.contains("jndirmi")
                || collapsed.contains("jndidns") || collapsed.contains("jndiiop");
    }

    public static String neutralizeExploitLookups(String text) {
        if (!containsJndiOrLookupExploit(text)) {
            return text;
        }
        recordServerFinding(SecurityScanService.ThreatCategory.SERVER_URL_OR_JNDI,
                SecurityScanService.ThreatSeverity.CRITICAL,
                "ServerChat/Component",
                "Neutralized Log4Shell / lookup injection expression from server text",
                text.length() > 120 ? text.substring(0, 117) + "..." : text);
        return text.replace("${", "$_{");
    }

    private static void recordServerFinding(
            SecurityScanService.ThreatCategory cat,
            SecurityScanService.ThreatSeverity sev,
            String source,
            String summary,
            String detail) {
        SecurityScanService.getInstance().recordFinding(
                SecurityScanService.createFinding(cat, sev, source, null, "", summary, detail));
    }

    private static boolean isPathTraversal(String entryName) {
        if (entryName == null || entryName.isEmpty()) return false;
        String norm = entryName.replace('\\', '/');
        return norm.startsWith("/") || norm.contains("../") || norm.endsWith("/..")
                || norm.equals("..") || norm.contains(":");
    }

    private static String extractExt(String lower) {
        int slash = Math.max(lower.lastIndexOf('/'), lower.lastIndexOf('\\'));
        int dot = lower.lastIndexOf('.');
        return (dot > slash) ? lower.substring(dot) : "";
    }

    public static byte[] peekBytes(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(maxBytes, 4096));
        byte[] buf = new byte[1024];
        int rem = maxBytes;
        while (rem > 0) {
            int r = in.read(buf, 0, Math.min(buf.length, rem));
            if (r < 0) break;
            baos.write(buf, 0, r);
            rem -= r;
        }
        return baos.toByteArray();
    }
}
