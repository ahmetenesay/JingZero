package net.chiretallyn.jing_zero.safety.security;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Runtime execution and native-extraction guard for:
 * <ul>
 *   <li>Dynamic {@code .dll} / {@code .so} / {@code .dylib} / {@code .exe} / script files extracted to temp/disk</li>
 *   <li>Untrusted JNI/FFM library loads outside JingZero's verified native paths</li>
 *   <li>Shell command strings before subprocess execution</li>
 *   <li>Native C++20 JVMTI tamper &amp; in-memory {@code defineClass} alerts from {@code JZNativeJVMManipulator}</li>
 * </ul>
 */
public final class RuntimeExecutionGuard {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-RuntimeGuard");
    private static volatile boolean jvmtiBridgeChecked = false;
    private static volatile boolean jvmtiBridgeAvailable = false;

    private RuntimeExecutionGuard() {
    }

    // Optional JNI bridge hooks populated when -agentpath:jz_jvm_manipulator is active
    private static native boolean isJvmtiShieldActive();

    private static native String[] pollNativeSecurityEvents();

    private static native void registerSealedMixinTarget(String internalClassName);

    private static native int getSealedMixinClassCount();

    private static native int getBlockedMixinTamperCount();

    /**
     * Registers a JingZero-patched Mixin target class with JZNJVMM so its canonical bytecode
     * is snapshotted at first JVM load and protected against subsequent retransformation/tampering.
     */
    public static void sealMixinTargetClass(String className) {
        if (className == null || className.isEmpty() || !checkJvmtiShieldActive()) {
            return;
        }
        try {
            registerSealedMixinTarget(className.replace('.', '/'));
        } catch (UnsatisfiedLinkError | SecurityException ignored) {
        }
    }

    public static int getSealedClassCount() {
        if (!checkJvmtiShieldActive()) {
            return 0;
        }
        try {
            return getSealedMixinClassCount();
        } catch (UnsatisfiedLinkError | SecurityException ignored) {
            return 0;
        }
    }

    public static int getBlockedTamperCount() {
        if (!checkJvmtiShieldActive()) {
            return 0;
        }
        try {
            return getBlockedMixinTamperCount();
        } catch (UnsatisfiedLinkError | SecurityException ignored) {
            return 0;
        }
    }

    public static boolean checkJvmtiShieldActive() {
        if (!jvmtiBridgeChecked) {
            jvmtiBridgeChecked = true;
            try {
                jvmtiBridgeAvailable = isJvmtiShieldActive();
            } catch (UnsatisfiedLinkError | SecurityException ignored) {
                jvmtiBridgeAvailable = false;
            }
        }
        return jvmtiBridgeAvailable;
    }

    /**
     * Drains any C++20 JVMTI anti-tamper / anonymous-class AMSI detections queued by {@code JZNativeJVMManipulator}.
     */
    public static void drainJvmtiEvents() {
        if (!checkJvmtiShieldActive()) {
            return;
        }
        try {
            String[] events = pollNativeSecurityEvents();
            if (events == null || events.length == 0) {
                return;
            }
            SecurityScanService svc = SecurityScanService.getInstance();
            for (String raw : events) {
                if (raw == null || raw.isBlank()) continue;
                // Format from C++ agent: SEVERITY|SOURCE|SUMMARY|DETAIL
                String[] parts = raw.split("\\|", 4);
                SecurityScanService.ThreatSeverity sev = SecurityScanService.ThreatSeverity.HIGH;
                String source = "JVMTI-ClassFileLoadHook";
                String summary = raw;
                String detail = "Detected by JZNativeJVMManipulator C++20 JVMTI shield";
                if (parts.length >= 3) {
                    try {
                        sev = SecurityScanService.ThreatSeverity.valueOf(parts[0].trim());
                    } catch (IllegalArgumentException ignored) {
                    }
                    source = parts[1].trim();
                    summary = parts[2].trim();
                    if (parts.length == 4) {
                        detail = parts[3].trim();
                    }
                }
                svc.recordFinding(SecurityScanService.createFinding(
                        SecurityScanService.ThreatCategory.JVMTI_ANTI_TAMPER,
                        sev, source, null, "", summary, detail));
            }
        } catch (Throwable t) {
            LOGGER.debug("[RuntimeGuard] Failed polling JVMTI security events: {}", t.getMessage());
        }
    }

    /**
     * Inspects a native library or extracted executable/script on disk before it is loaded or executed.
     *
     * @return {@code true} if safe to proceed, {@code false} if blocked/quarantined.
     */
    public static boolean allowNativeOrExtractedBinary(Path binaryPath, String callerContext) {
        if (!JZSecurityConfig.getInstance().isNativeExtractionGuardEnabled() || binaryPath == null) {
            return true;
        }
        if (JZSecurityConfig.isTrustedNativeLibraryFile(binaryPath)) {
            return true;
        }
        if (!Files.isRegularFile(binaryPath)) {
            return true;
        }
        SecurityScanService svc = SecurityScanService.getInstance();
        SecurityScanService.SecurityFinding finding = svc.scanFile(
                binaryPath,
                new SecurityScanService.ScanContext(
                        callerContext != null ? callerContext : binaryPath.getFileName().toString(),
                        binaryPath,
                        SecurityScanService.ThreatCategory.RUNTIME_EXTRACTION_EXEC,
                        false));
        if (finding == null) {
            return true;
        }
        if (finding.severity() == SecurityScanService.ThreatSeverity.CRITICAL
                && (JZSecurityConfig.getInstance().isStrictAutoBlockAmsiDetections()
                || finding.category() == SecurityScanService.ThreatCategory.AMSI_MALWARE)) {
            svc.quarantineFinding(finding);
            LOGGER.error("[RuntimeGuard] BLOCKED & quarantined extracted payload {}: {}", binaryPath, finding.summary());
            return false;
        }
        return finding.recommendedAction() != SecurityScanService.PolicyAction.BLOCK;
    }

    /**
     * Inspects a subprocess command line via Windows AMSI {@code AmsiScanString} and cross-platform heuristics.
     *
     * @return {@code true} if clean, {@code false} if malicious command chain detected.
     */
    public static boolean allowCommandExecution(List<String> command, String callerContext) {
        if (!JZSecurityConfig.getInstance().isNativeExtractionGuardEnabled() || command == null || command.isEmpty()) {
            return true;
        }
        String joined = String.join(" ", command);
        SecurityScanService svc = SecurityScanService.getInstance();
        SecurityScanService.SecurityFinding finding = svc.scanString(
                joined,
                new SecurityScanService.ScanContext(
                        callerContext != null ? callerContext : "ProcessExec",
                        null,
                        SecurityScanService.ThreatCategory.RUNTIME_EXTRACTION_EXEC,
                        false));
        if (finding == null) {
            return true;
        }
        return finding.severity().ordinal() < SecurityScanService.ThreatSeverity.HIGH.ordinal();
    }
}
