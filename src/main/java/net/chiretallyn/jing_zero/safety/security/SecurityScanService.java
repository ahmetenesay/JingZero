package net.chiretallyn.jing_zero.safety.security;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.platform.FallbackLadder;
import net.chiretallyn.jing_zero.threading.TbbExecutor;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Central orchestrator for JingZero's cross-platform AMSI &amp; Multi-Vector Security Shield.
 * <p>
 * Coordinates Windows {@code amsi.dll} ({@link WindowsAmsiBridge}), cross-platform deterministic
 * heuristics ({@link FallbackHeuristicScanner}), mod JAR / constant-pool inspection
 * ({@link JarAndBytecodeInspector}), vulnerable library CVE checks ({@link LibraryCveAuditor}),
 * server resource-pack / packet / URL protections ({@link ServerThreatShield}), and C++20 JVMTI
 * anti-tamper events ({@link RuntimeExecutionGuard}).
 */
public final class SecurityScanService {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-SecurityShield");
    private static final SecurityScanService INSTANCE = new SecurityScanService();
    private static final Path OWN_CODE_SOURCE_PATH = resolveOwnCodeSourcePath();
    private final WindowsAmsiBridge amsiBridge = new WindowsAmsiBridge();
    private final CopyOnWriteArrayList<SecurityFinding> findings = new CopyOnWriteArrayList<>();
    private final Set<String> dismissedIds = ConcurrentHashMap.newKeySet();
    private final Set<String> cleanJarCache = ConcurrentHashMap.newKeySet();
    private final Set<String> recordedKeys = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean initialized = new AtomicBoolean(false);
    private final AtomicBoolean startupScanStarted = new AtomicBoolean(false);
    private final AtomicBoolean startupAlertShown = new AtomicBoolean(false);
    private final Path cleanCacheFile;
    private volatile boolean startupScanFinished = false;

    private SecurityScanService() {
        this.cleanCacheFile = JZSecurityConfig.resolveConfigDir().resolve("jing_zero_security_clean.cache");
        loadCleanJarCache();
    }

    private static Path resolveOwnCodeSourcePath() {
        try {
            var pd = SecurityScanService.class.getProtectionDomain();
            if (pd != null && pd.getCodeSource() != null && pd.getCodeSource().getLocation() != null) {
                return Path.of(pd.getCodeSource().getLocation().toURI()).toAbsolutePath().normalize();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static boolean isOwnCodeSource(Path candidate) {
        if (candidate == null || OWN_CODE_SOURCE_PATH == null) {
            return false;
        }
        try {
            return Files.isSameFile(candidate, OWN_CODE_SOURCE_PATH)
                    || candidate.toAbsolutePath().normalize().equals(OWN_CODE_SOURCE_PATH);
        } catch (Throwable ignored) {
            return candidate.toAbsolutePath().normalize().equals(OWN_CODE_SOURCE_PATH);
        }
    }

    public static SecurityScanService getInstance() {
        return INSTANCE;
    }

    public static SecurityFinding createFinding(
            ThreatCategory category,
            ThreatSeverity severity,
            String sourceName,
            Path sourcePath,
            String sha256,
            String summary,
            String technicalDetail) {
        PolicyAction action = switch (severity) {
            case CRITICAL -> JZSecurityConfig.getInstance().isStrictAutoBlockAmsiDetections()
                    ? PolicyAction.BLOCK : PolicyAction.QUARANTINE;
            case HIGH -> PolicyAction.QUARANTINE;
            case MEDIUM, LOW -> PolicyAction.WARN;
            case CLEAN -> PolicyAction.ALLOW;
        };
        return new SecurityFinding(
                UUID.randomUUID().toString().substring(0, 8),
                category,
                severity,
                action,
                sourceName != null ? sourceName : "Unknown",
                sourcePath,
                sha256 != null ? sha256 : "",
                summary != null ? summary : "",
                technicalDetail != null ? technicalDetail : "",
                System.currentTimeMillis()
        );
    }

    private static Path resolvePendingQuarantineFile() {
        return JZSecurityConfig.resolveQuarantineRoot().resolve("pending_quarantine.txt");
    }

    private static void recordPendingQuarantineMove(Path src) {
        try {
            Path listFile = resolvePendingQuarantineFile();
            Path parent = listFile.getParent();
            if (parent != null && !Files.exists(parent)) {
                Files.createDirectories(parent);
            }
            String line = src.toAbsolutePath().normalize() + System.lineSeparator();
            Files.writeString(listFile, line, StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    private static void processPendingQuarantineMoves() {
        Path listFile = resolvePendingQuarantineFile();
        if (!Files.isRegularFile(listFile)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(listFile, StandardCharsets.UTF_8);
            List<String> remaining = new ArrayList<>();
            Path qDir = JZSecurityConfig.resolveQuarantineRoot().resolve("deferred");
            for (String raw : lines) {
                String trimmed = raw.trim();
                if (trimmed.isEmpty()) continue;
                Path target = Path.of(trimmed);
                if (!Files.isRegularFile(target)) continue;
                try {
                    Files.createDirectories(qDir);
                    Files.move(target, qDir.resolve(target.getFileName().toString() + ".quarantined"),
                            StandardCopyOption.REPLACE_EXISTING);
                    LOGGER.warn("[SecurityShield] Completed deferred quarantine move for {}", target);
                } catch (IOException stillLocked) {
                    remaining.add(trimmed);
                }
            }
            if (remaining.isEmpty()) {
                Files.deleteIfExists(listFile);
            } else {
                Files.write(listFile, remaining, StandardCharsets.UTF_8);
            }
        } catch (IOException ignored) {
        }
    }

    private static Path resolveModsDir() {
        try {
            Path fmlMods = net.minecraftforge.fml.loading.FMLPaths.MODSDIR.get();
            if (fmlMods != null) {
                return fmlMods;
            }
        } catch (Throwable ignored) {
        }
        return JZSecurityConfig.resolveGameDir().resolve("mods");
    }

    public static String computeSha256(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception e) {
            return "";
        }
    }

    public static String computeFileSha256(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16_384];
            int r;
            while ((r = in.read(buf)) > 0) {
                md.update(buf, 0, r);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    public void init() {
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        JZSecurityConfig cfg = JZSecurityConfig.getInstance();
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        var res = FallbackLadder.resolveSingle(
                "amsi",
                "Windows-AMSI",
                isWindows && cfg.isAmsiEnabled(),
                amsiBridge::init,
                amsiBridge.getStatusDetail(),
                FallbackLadder.TIER_SAFE_SCALAR_OR_NOOP,
                "CrossPlatform-Heuristic-Shield",
                "Cross-platform bytecode, magic-byte, shell-string, server & CVE shield active"
        );
        NativeAPIEventHandler.recordResolution(NativeAPIEventHandler.NativeAPI.AMSI, res);
        runStartupAuditAsync();
    }

    public WindowsAmsiBridge getAmsiBridge() {
        return amsiBridge;
    }

    public boolean isWindowsAmsiActive() {
        return amsiBridge.isActive();
    }

    public void recordFinding(SecurityFinding finding) {
        if (finding == null || finding.severity() == ThreatSeverity.CLEAN) {
            return;
        }
        if (!finding.sha256().isEmpty() && JZSecurityConfig.getInstance().isSha256Whitelisted(finding.sha256())) {
            return;
        }
        String dedupKey = finding.category() + "|" + finding.sourceName() + "|" + finding.summary();
        if (!recordedKeys.add(dedupKey)) {
            return;
        }
        findings.add(finding);
        startupAlertShown.set(false);
        LOGGER.warn("[SecurityShield] [{}] {} — {} ({})",
                finding.severity(), finding.category(), finding.summary(), finding.sourceName());
    }

    public SecurityFinding scanBuffer(byte[] data, String contentName, ScanContext ctx) {
        if (data == null || data.length == 0) {
            return null;
        }
        String sha = computeSha256(data);
        if (JZSecurityConfig.getInstance().isSha256Whitelisted(sha)) {
            return null;
        }
        String label = (contentName != null && !contentName.isBlank())
                ? contentName
                : (ctx != null ? ctx.sourceName() : "MemoryBuffer");

        WindowsAmsiBridge.AmsiVerdict av = (JZSecurityConfig.getInstance().isAmsiEnabled() && amsiBridge.isActive())
                ? amsiBridge.scanBuffer(data, label)
                : WindowsAmsiBridge.AmsiVerdict.NOT_SCANNED;
        if (av.malwareDetected() || av.adminBlocked()) {
            SecurityFinding f = createFinding(
                    ThreatCategory.AMSI_MALWARE,
                    av.malwareDetected() ? ThreatSeverity.CRITICAL : ThreatSeverity.HIGH,
                    label,
                    ctx != null ? ctx.sourcePath() : null,
                    sha,
                    av.malwareDetected()
                            ? "Windows AMSI / Defender detected malware signature"
                            : "Blocked by Windows AMSI administrator policy",
                    "AMSI_RESULT=" + av.rawAmsiResult() + " | SHA-256=" + sha);
            recordFinding(f);
            return f;
        }

        FallbackHeuristicScanner.HeuristicVerdict hv = FallbackHeuristicScanner.analyzeBuffer(data, label);
        if (hv.isSuspicious()) {
            ThreatCategory cat = (ctx != null && ctx.defaultCategory() != null)
                    ? ctx.defaultCategory()
                    : ThreatCategory.MOD_BYTECODE_SHELL;
            SecurityFinding f = createFinding(
                    cat, hv.severity(), label,
                    ctx != null ? ctx.sourcePath() : null,
                    sha, hv.summary(),
                    "Score=" + hv.riskScore() + " | Indicators=" + hv.indicators() + " | SHA-256=" + sha);
            recordFinding(f);
            return f;
        }
        return null;
    }

    public SecurityFinding scanString(String text, ScanContext ctx) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        String label = (ctx != null && ctx.sourceName() != null) ? ctx.sourceName() : "StringPayload";
        WindowsAmsiBridge.AmsiVerdict av = (JZSecurityConfig.getInstance().isAmsiEnabled() && amsiBridge.isActive())
                ? amsiBridge.scanString(text, label)
                : WindowsAmsiBridge.AmsiVerdict.NOT_SCANNED;
        if (av.malwareDetected() || av.adminBlocked()) {
            SecurityFinding f = createFinding(
                    ThreatCategory.AMSI_MALWARE,
                    av.malwareDetected() ? ThreatSeverity.CRITICAL : ThreatSeverity.HIGH,
                    label,
                    ctx != null ? ctx.sourcePath() : null,
                    "",
                    "Windows AMSI flagged command/script string",
                    "AMSI_RESULT=" + av.rawAmsiResult());
            recordFinding(f);
            return f;
        }
        FallbackHeuristicScanner.HeuristicVerdict hv = FallbackHeuristicScanner.analyzeText(text, label);
        if (hv.isSuspicious()) {
            ThreatCategory cat = (ctx != null && ctx.defaultCategory() != null)
                    ? ctx.defaultCategory()
                    : ThreatCategory.RUNTIME_EXTRACTION_EXEC;
            SecurityFinding f = createFinding(
                    cat, hv.severity(), label,
                    ctx != null ? ctx.sourcePath() : null,
                    "", hv.summary(),
                    "Score=" + hv.riskScore() + " | Indicators=" + hv.indicators());
            recordFinding(f);
            return f;
        }
        return null;
    }

    public SecurityFinding scanFile(Path file, ScanContext ctx) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            long size = Files.size(file);
            if (size <= 0L || size > 64L * 1024L * 1024L) {
                return null;
            }
            byte[] bytes = Files.readAllBytes(file);
            return scanBuffer(bytes, file.getFileName().toString(), ctx);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Runs the non-blocking background startup audit across {@code mods/*.jar} (bytecode, embedded
     * scripts/binaries, AMSI, and offline CVE manifest checks) plus C++20 JVMTI tamper queue drain.
     */
    public void runStartupAuditAsync() {
        if (!startupScanStarted.compareAndSet(false, true)) {
            return;
        }
        Runnable task = () -> {
            long t0 = System.currentTimeMillis();
            int scannedJars = 0;
            int cachedJars = 0;
            try {
                processPendingQuarantineMoves();
                RuntimeExecutionGuard.drainJvmtiEvents();
                Path modsDir = resolveModsDir();
                JZSecurityConfig cfg = JZSecurityConfig.getInstance();
                boolean cacheDirty = false;

                if (modsDir != null && Files.isDirectory(modsDir)) {
                    List<Path> jars;
                    try (var stream = Files.list(modsDir)) {
                        jars = stream.filter(p -> {
                            String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                            return Files.isRegularFile(p) && (n.endsWith(".jar") || n.endsWith(".jar.zst"));
                        }).toList();
                    }

                    for (Path jar : jars) {
                        String fileName = jar.getFileName().toString();
                        String lower = fileName.toLowerCase(Locale.ROOT);
                        if (isOwnCodeSource(jar)) {
                            continue;
                        }
                        String sha = computeFileSha256(jar);
                        if (sha.isEmpty() || cfg.isSha256Whitelisted(sha)) {
                            continue;
                        }

                        List<SecurityFinding> jarFindings = new ArrayList<>();
                        if (!cleanJarCache.contains(sha)) {
                            scannedJars++;
                            if (cfg.isModBytecodeScanEnabled() && lower.endsWith(".jar")) {
                                jarFindings.addAll(JarAndBytecodeInspector.inspectModJar(
                                        jar, sha, cfg.isAmsiEnabled() ? amsiBridge : null));
                            }
                            if (cfg.isAmsiEnabled() && amsiBridge.isActive() && Files.size(jar) <= 24L * 1024L * 1024L) {
                                byte[] rawJar = Files.readAllBytes(jar);
                                WindowsAmsiBridge.AmsiVerdict av = amsiBridge.scanBuffer(rawJar, fileName);
                                if (av.malwareDetected()) {
                                    jarFindings.add(createFinding(
                                            ThreatCategory.AMSI_MALWARE,
                                            ThreatSeverity.CRITICAL,
                                            fileName, jar, sha,
                                            "Windows AMSI detected malware in mod archive",
                                            "AMSI_RESULT=" + av.rawAmsiResult() + " | SHA-256=" + sha));
                                }
                            }
                        } else {
                            cachedJars++;
                        }

                        if (cfg.isLibraryCveAuditEnabled() && lower.endsWith(".jar")) {
                            jarFindings.addAll(LibraryCveAuditor.auditJar(jar, sha));
                        }

                        if (jarFindings.isEmpty()) {
                            if (cleanJarCache.add(sha)) {
                                cacheDirty = true;
                            }
                        } else {
                            for (SecurityFinding f : jarFindings) {
                                recordFinding(f);
                                if (f.severity() == ThreatSeverity.CRITICAL && cfg.isStrictAutoBlockAmsiDetections()) {
                                    quarantineFinding(f);
                                }
                            }
                        }
                    }
                }
                if (cacheDirty) {
                    saveCleanJarCache();
                }
            } catch (Throwable t) {
                LOGGER.warn("[SecurityShield] Startup audit encountered an error: {}", t.getMessage());
            } finally {
                startupScanFinished = true;
                long dt = System.currentTimeMillis() - t0;
                LOGGER.info("[SecurityShield] Startup security audit complete in {} ms (scanned={} JARs, cached={}, activeFindings={})",
                        dt, scannedJars, cachedJars, getPendingFindings().size());
            }
        };

        try {
            TbbExecutor.IO.execute(task);
        } catch (Throwable ignored) {
            Thread fallbackThread = new Thread(task, "JingZero-SecurityStartupAudit");
            fallbackThread.setDaemon(true);
            fallbackThread.start();
        }
    }

    public boolean isStartupScanFinished() {
        return startupScanFinished;
    }

    public List<SecurityFinding> getPendingFindings() {
        RuntimeExecutionGuard.drainJvmtiEvents();
        List<SecurityFinding> out = new ArrayList<>();
        for (SecurityFinding f : findings) {
            if (!dismissedIds.contains(f.id())) {
                out.add(f);
            }
        }
        return out;
    }

    public boolean shouldPresentStartupAlert() {
        List<SecurityFinding> pending = getPendingFindings();
        if (pending.isEmpty()) {
            return false;
        }
        return startupAlertShown.compareAndSet(false, true);
    }

    public void dismissFinding(SecurityFinding finding, boolean trustSha256Permanently) {
        if (finding == null) return;
        dismissedIds.add(finding.id());
        if (trustSha256Permanently && !finding.sha256().isBlank()) {
            JZSecurityConfig.getInstance().addWhitelistedSha256(finding.sha256());
        }
    }

    public void dismissAllPending(boolean trustSha256Permanently) {
        for (SecurityFinding f : getPendingFindings()) {
            dismissFinding(f, trustSha256Permanently);
        }
    }

    /**
     * Moves a flagged file into {@code jingzero_security_quarantine/<timestamp>/} with a forensic manifest.
     */
    public Path quarantineFinding(SecurityFinding finding) {
        if (finding == null) return null;
        dismissedIds.add(finding.id());
        Path src = finding.sourcePath();
        if (src == null || !Files.isRegularFile(src)) {
            return null;
        }
        try {
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            Path qDir = JZSecurityConfig.resolveQuarantineRoot().resolve(stamp);
            Files.createDirectories(qDir);
            Path dst = qDir.resolve(src.getFileName().toString() + ".quarantined");
            try {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveLockedEx) {
                // On Windows, an open mod JAR may hold a file lock; copy forensic snapshot & persist pending move
                // so the next startup moves/removes it cleanly even if the JVM terminates via hard-kill.
                Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                recordPendingQuarantineMove(src);
                src.toFile().deleteOnExit();
            }
            String meta = "Quarantined By: JingZero AMSI & Multi-Vector Security Shield\n"
                    + "Timestamp: " + stamp + "\n"
                    + "Category: " + finding.category() + "\n"
                    + "Severity: " + finding.severity() + "\n"
                    + "Original Path: " + src.toAbsolutePath() + "\n"
                    + "SHA-256: " + finding.sha256() + "\n"
                    + "Summary: " + finding.summary() + "\n"
                    + "Detail: " + finding.technicalDetail() + "\n";
            Files.writeString(qDir.resolve(src.getFileName().toString() + ".manifest.txt"), meta, StandardCharsets.UTF_8);
            LOGGER.warn("[SecurityShield] Quarantined {} -> {}", src, dst);
            return dst;
        } catch (IOException e) {
            LOGGER.warn("[SecurityShield] Failed quarantining {}: {}", src, e.getMessage());
            return null;
        }
    }

    public Path exportSecurityReport() {
        try {
            Path qRoot = JZSecurityConfig.resolveQuarantineRoot();
            Files.createDirectories(qRoot);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            Path reportFile = qRoot.resolve("security_report_" + stamp + ".txt");
            List<String> lines = new ArrayList<>();
            lines.add("JingZero AMSI & Multi-Vector Security Shield Report");
            lines.add("Generated: " + stamp);
            lines.add("Windows AMSI Active: " + amsiBridge.isActive() + " (" + amsiBridge.getStatusDetail() + ")");
            lines.add("JVMTI C++20 Shield Active: " + RuntimeExecutionGuard.checkJvmtiShieldActive());
            lines.add("Total Recorded Findings: " + findings.size());
            lines.add("----------------------------------------------------------------------");
            for (SecurityFinding f : findings) {
                lines.add("[" + f.severity() + "] [" + f.category() + "] " + f.sourceName());
                lines.add("  Summary : " + f.summary());
                lines.add("  Detail  : " + f.technicalDetail());
                if (!f.sha256().isBlank()) {
                    lines.add("  SHA-256 : " + f.sha256());
                }
                if (f.sourcePath() != null) {
                    lines.add("  Path    : " + f.sourcePath().toAbsolutePath());
                }
                lines.add("");
            }
            Files.write(reportFile, lines, StandardCharsets.UTF_8);
            return reportFile;
        } catch (IOException e) {
            return null;
        }
    }

    private void loadCleanJarCache() {
        if (!Files.isRegularFile(cleanCacheFile)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(cleanCacheFile, StandardCharsets.UTF_8)) {
                String h = line.trim().toLowerCase(Locale.ROOT);
                if (h.length() == 64) {
                    cleanJarCache.add(h);
                }
            }
        } catch (IOException ignored) {
        }
    }

    private void saveCleanJarCache() {
        try {
            Path parent = cleanCacheFile.getParent();
            if (parent != null && !Files.exists(parent)) {
                Files.createDirectories(parent);
            }
            List<String> sorted = new ArrayList<>(cleanJarCache);
            Collections.sort(sorted);
            Files.write(cleanCacheFile, sorted, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    public enum ThreatCategory {
        AMSI_MALWARE,
        MOD_BYTECODE_SHELL,
        EMBEDDED_NATIVE_OR_SCRIPT,
        RUNTIME_EXTRACTION_EXEC,
        SERVER_RESOURCE_PACK,
        SERVER_PACKET_OR_NBT,
        SERVER_URL_OR_JNDI,
        VULNERABLE_LIBRARY_CVE,
        JVMTI_ANTI_TAMPER
    }

    public enum ThreatSeverity {
        CLEAN,
        LOW,
        MEDIUM,
        HIGH,
        CRITICAL
    }

    public enum PolicyAction {
        ALLOW,
        WARN,
        QUARANTINE,
        BLOCK
    }

    public record ScanContext(
            String sourceName,
            Path sourcePath,
            ThreatCategory defaultCategory,
            boolean serverOriginated
    ) {
    }

    public record SecurityFinding(
            String id,
            ThreatCategory category,
            ThreatSeverity severity,
            PolicyAction recommendedAction,
            String sourceName,
            Path sourcePath,
            String sha256,
            String summary,
            String technicalDetail,
            long timestampMs
    ) {
    }
}
