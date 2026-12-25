package net.chiretallyn.jing_zero.internal.safety;

import net.chiretallyn.jing_zero.safety.security.FallbackHeuristicScanner;
import net.chiretallyn.jing_zero.safety.security.JarAndBytecodeInspector;
import net.chiretallyn.jing_zero.safety.security.LibraryCveAuditor;
import net.chiretallyn.jing_zero.safety.security.SecurityScanService;
import net.chiretallyn.jing_zero.safety.security.ServerThreatShield;
import net.chiretallyn.jing_zero.safety.security.WindowsAmsiBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Headless synthetic verification suite for JingZero's AMSI &amp; Multi-Vector Security Shield.
 * <p>
 * Note: Never writes raw AV test payloads to disk; constructs EICAR strictly in RAM to verify
 * Windows AMSI {@code AmsiScanBuffer} and {@link FallbackHeuristicScanner}.
 */
public final class SecurityShieldVerificationTest {

    private SecurityShieldVerificationTest() {
    }

    static void main(String[] args) throws Exception {
        System.out.println("=== JingZero AMSI & Multi-Vector Security Shield Verification ===");

        // 1. In-memory EICAR test buffer (never written to disk) -> AMSI + Fallback Heuristic verification
        byte[] eicarRam = buildInMemoryAvTestBuffer();
        FallbackHeuristicScanner.HeuristicVerdict hvEicar =
                FallbackHeuristicScanner.analyzeBuffer(eicarRam, "InMemoryAvProbe");
        assert hvEicar.severity() == SecurityScanService.ThreatSeverity.CRITICAL
                : "Expected CRITICAL heuristic verdict on AV test buffer, got " + hvEicar;

        try (WindowsAmsiBridge amsi = new WindowsAmsiBridge()) {
            if (amsi.init()) {
                WindowsAmsiBridge.AmsiVerdict av = amsi.scanBuffer(eicarRam, "InMemoryAvProbe");
                System.out.println("[AMSI] Active: scanned=" + av.scanned()
                        + ", detected=" + av.malwareDetected() + ", rawResult=" + av.rawAmsiResult());
                assert !av.scanned() || av.malwareDetected() : "Expected Windows AMSI provider to detect AV test buffer";
            } else {
                System.out.println("[AMSI] Skipping live amsi.dll assertion (" + amsi.getStatusDetail() + ")");
            }
        }

        // 2. Synthetic .class Constant-Pool shell dropper inspection
        byte[] fakeClass = buildSyntheticClassWithConstantPool(List.of(
                "java/lang/ProcessBuilder",
                "java/net/HttpURLConnection",
                "powershell -w hidden -enc SQBFAFgA"
        ));
        List<SecurityScanService.SecurityFinding> classFindings = new ArrayList<>();
        JarAndBytecodeInspector.inspectClassBytecode(
                fakeClass, "com/evil/DropperMod", "evil.jar!/com/evil/DropperMod.class",
                null, "", null, classFindings);
        assert !classFindings.isEmpty() : "Expected constant-pool shell dropper detection";
        System.out.println("[Bytecode] Detected synthetic dropper: " + classFindings.get(0).summary());

        // 3. Disguised PE header detection
        byte[] fakePe = new byte[128];
        fakePe[0] = 'M';
        fakePe[1] = 'Z';
        fakePe[60] = 64;
        fakePe[64] = 'P';
        fakePe[65] = 'E';
        assert FallbackHeuristicScanner.detectNativeExecutableMagic(fakePe) != null
                : "Expected PE/COFF magic detection";

        // 4. Zip-Slip & Forbidden Executable in Server Resource Pack
        Path tempZip = Files.createTempFile("jz_sec_pack_test_", ".zip");
        try {
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tempZip))) {
                zos.putNextEntry(new ZipEntry("../escape.txt"));
                zos.write("bad".getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            boolean allowed = ServerThreatShield.inspectResourcePackArchive(tempZip, "malicious_server_pack.zip");
            assert !allowed : "Expected Zip-Slip server resource pack to be rejected";
        } finally {
            Files.deleteIfExists(tempZip);
        }

        // 5. Log4Shell / JNDI & Malicious URL Schemes
        String jndiObf = "Hello ${${::-j}ndi:ldap://127.0.0.1:1389/Exploit}";
        assert ServerThreatShield.containsJndiOrLookupExploit(jndiObf) : "Expected nested JNDI detection";
        assert !ServerThreatShield.neutralizeExploitLookups(jndiObf).contains("${jndi")
                : "Expected JNDI lookup neutralization";
        assert !ServerThreatShield.validateClickUrl("file:///C:/Windows/System32/cmd.exe")
                : "Expected file:// URL rejection";
        assert !ServerThreatShield.validateClickUrl("javascript:alert(1)")
                : "Expected javascript: URL rejection";
        assert !ServerThreatShield.validateClickUrl("https://evil.example/payload.exe")
                : "Expected direct .exe link rejection";
        assert ServerThreatShield.validateClickUrl("https://minecraft.net/en-us")
                : "Expected clean HTTPS link to pass";

        // 6. Vulnerable Library CVE Version Matcher
        var log4jHit = LibraryCveAuditor.checkSingleCoordinate(
                "org.apache.logging.log4j", "log4j-core", "2.14.1", "old_mod.jar");
        assert log4jHit != null && log4jHit.severity() == SecurityScanService.ThreatSeverity.CRITICAL
                : "Expected CVE-2021-44228 match on log4j-core 2.14.1";
        var log4jSafe = LibraryCveAuditor.checkSingleCoordinate(
                "org.apache.logging.log4j", "log4j-core", "2.20.0", "safe_mod.jar");
        assert log4jSafe == null : "Expected log4j-core 2.20.0 to pass cleanly";

        // 7. Deep NBT Bomb Pruning
        CompoundTag root = new CompoundTag();
        ListTag cursor = new ListTag();
        root.put("bomb", cursor);
        for (int d = 0; d < 600; d++) {
            ListTag next = new ListTag();
            cursor.add(next);
            cursor = next;
        }
        ServerThreatShield.enforceNbtSafetyLimits(root);

        System.out.println("=== ALL 7 SECURITY SHIELD VERIFICATION CHECKS PASSED ===");
    }

    private static byte[] buildInMemoryAvTestBuffer() {
        String a = "X5O!P%@AP[4\\PZX54(P^)7CC)7}";
        String b = "$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
        return (a + b).getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] buildSyntheticClassWithConstantPool(List<String> utf8Entries) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeInt(0xCAFEBABE);
        dos.writeShort(0);
        dos.writeShort(65); // Java 21+ classfile major
        dos.writeShort(utf8Entries.size() + 1);
        for (String s : utf8Entries) {
            dos.writeByte(1); // CONSTANT_Utf8
            byte[] utf = s.getBytes(StandardCharsets.UTF_8);
            dos.writeShort(utf.length);
            dos.write(utf);
        }
        dos.writeShort(0x0021); // access_flags
        dos.writeShort(0);
        dos.writeShort(0);
        dos.writeShort(0);
        dos.writeShort(0);
        dos.writeShort(0);
        dos.writeShort(0);
        dos.flush();
        return baos.toByteArray();
    }
}
