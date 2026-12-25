package net.chiretallyn.jing_zero.safety.security;

import net.chiretallyn.amsi.Amsi;
import net.chiretallyn.amsi.AmsiLoader;
import net.chiretallyn.jing_zero.memory.TbbArena;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;

/**
 * Bare-metal Project Panama FFM bridge to Windows Antimalware Scan Interface ({@code amsi.dll})
 * using JingZero's jextracted {@link Amsi} bindings and canonical {@code System32\amsi.dll} loader.
 */
public final class WindowsAmsiBridge implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-WindowsAMSI");
    private static final String APP_NAME = "JingZero Minecraft Security Shield";
    private static final int MAX_AMSI_SCAN_BYTES = 32 * 1024 * 1024; // 32 MB single-buffer ceiling

    private final Arena contextArena = Arena.ofShared();
    private final Object nativeLock = new Object();
    private volatile MemorySegment amsiContext = MemorySegment.NULL;
    private volatile boolean active = false;
    private volatile String statusDetail = "Uninitialized";

    private static AmsiVerdict classifyResult(int res, int hr) {
        boolean detected = res >= Amsi.AMSI_RESULT_DETECTED();
        boolean adminBlocked = res >= Amsi.AMSI_RESULT_BLOCKED_BY_ADMIN_START()
                && res <= Amsi.AMSI_RESULT_BLOCKED_BY_ADMIN_END();
        return new AmsiVerdict(true, detected, adminBlocked, res, hr);
    }

    private static MemorySegment allocateWideString(Arena arena, String str) {
        byte[] utf16 = str.getBytes(StandardCharsets.UTF_16LE);
        MemorySegment seg = arena.allocate(utf16.length + 2L, 2L);
        if (utf16.length > 0) {
            MemorySegment.copy(utf16, 0, seg, ValueLayout.JAVA_BYTE, 0L, utf16.length);
        }
        seg.set(ValueLayout.JAVA_BYTE, utf16.length, (byte) 0);
        seg.set(ValueLayout.JAVA_BYTE, utf16.length + 1L, (byte) 0);
        return seg;
    }

    public boolean init() {
        synchronized (nativeLock) {
            if (active) {
                return true;
            }
            if (!AmsiLoader.isAvailable()) {
                statusDetail = AmsiLoader.getFailureReason() != null
                        ? AmsiLoader.getFailureReason()
                        : "amsi.dll unavailable on this OS";
                return false;
            }
            try {
                MemorySegment appWide = allocateWideString(contextArena, APP_NAME);
                MemorySegment pCtx = contextArena.allocate(ValueLayout.ADDRESS);
                pCtx.set(ValueLayout.ADDRESS, 0L, MemorySegment.NULL);
                int hr = Amsi.AmsiInitialize(appWide, pCtx);
                MemorySegment ctx = pCtx.get(ValueLayout.ADDRESS, 0L);
                if (hr < 0 || ctx == null || ctx.equals(MemorySegment.NULL)) {
                    statusDetail = String.format("AmsiInitialize failed (HRESULT=0x%08X) — Antivirus provider may be disabled", hr);
                    LOGGER.warn("[WindowsAMSI] {}", statusDetail);
                    return false;
                }
                this.amsiContext = ctx;
                this.active = true;
                this.statusDetail = "Windows AMSI active via " + AmsiLoader.getLoadedPath();
                LOGGER.info("[WindowsAMSI] {}", statusDetail);
                return true;
            } catch (Throwable t) {
                statusDetail = "AMSI init exception: " + t.getMessage();
                LOGGER.warn("[WindowsAMSI] {}", statusDetail);
                return false;
            }
        }
    }

    public boolean isActive() {
        return active && !amsiContext.equals(MemorySegment.NULL);
    }

    public String getStatusDetail() {
        return statusDetail;
    }

    public AmsiVerdict scanBuffer(byte[] data, String contentName) {
        if (!isActive() || data == null || data.length == 0) {
            return AmsiVerdict.NOT_SCANNED;
        }
        int scanLen = Math.min(data.length, MAX_AMSI_SCAN_BYTES);
        String safeName = (contentName == null || contentName.isBlank()) ? "JingZeroBuffer" : contentName;

        synchronized (nativeLock) {
            if (!isActive()) {
                return AmsiVerdict.NOT_SCANNED;
            }
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment pSession = arena.allocate(ValueLayout.ADDRESS);
                pSession.set(ValueLayout.ADDRESS, 0L, MemorySegment.NULL);
                int hrOpen = Amsi.AmsiOpenSession(amsiContext, pSession);
                MemorySegment session = (hrOpen >= 0) ? pSession.get(ValueLayout.ADDRESS, 0L) : MemorySegment.NULL;
                try {
                    MemorySegment bufSeg = arena.allocate(scanLen, 8L);
                    MemorySegment.copy(data, 0, bufSeg, ValueLayout.JAVA_BYTE, 0L, scanLen);
                    MemorySegment nameWide = allocateWideString(arena, safeName);
                    MemorySegment pResult = arena.allocate(ValueLayout.JAVA_INT);
                    pResult.set(ValueLayout.JAVA_INT, 0L, Amsi.AMSI_RESULT_CLEAN());

                    int hr = Amsi.AmsiScanBuffer(amsiContext, bufSeg, scanLen, nameWide, session, pResult);
                    if (hr < 0) {
                        return new AmsiVerdict(false, false, false, 0, hr);
                    }
                    int res = pResult.get(ValueLayout.JAVA_INT, 0L);
                    return classifyResult(res, hr);
                } finally {
                    if (hrOpen >= 0 && session != null && !session.equals(MemorySegment.NULL)) {
                        try {
                            Amsi.AmsiCloseSession(amsiContext, session);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            } catch (Throwable t) {
                LOGGER.debug("[WindowsAMSI] scanBuffer error for {}: {}", safeName, t.getMessage());
                return AmsiVerdict.NOT_SCANNED;
            }
        }
    }

    public AmsiVerdict scanString(String text, String contentName) {
        if (!isActive() || text == null || text.isEmpty()) {
            return AmsiVerdict.NOT_SCANNED;
        }
        String safeName = (contentName == null || contentName.isBlank()) ? "JingZeroString" : contentName;
        synchronized (nativeLock) {
            if (!isActive()) {
                return AmsiVerdict.NOT_SCANNED;
            }
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment pSession = arena.allocate(ValueLayout.ADDRESS);
                pSession.set(ValueLayout.ADDRESS, 0L, MemorySegment.NULL);
                int hrOpen = Amsi.AmsiOpenSession(amsiContext, pSession);
                MemorySegment session = (hrOpen >= 0) ? pSession.get(ValueLayout.ADDRESS, 0L) : MemorySegment.NULL;
                try {
                    MemorySegment textWide = allocateWideString(arena, text);
                    MemorySegment nameWide = allocateWideString(arena, safeName);
                    MemorySegment pResult = arena.allocate(ValueLayout.JAVA_INT);
                    pResult.set(ValueLayout.JAVA_INT, 0L, Amsi.AMSI_RESULT_CLEAN());

                    int hr = Amsi.AmsiScanString(amsiContext, textWide, nameWide, session, pResult);
                    if (hr < 0) {
                        return new AmsiVerdict(false, false, false, 0, hr);
                    }
                    int res = pResult.get(ValueLayout.JAVA_INT, 0L);
                    return classifyResult(res, hr);
                } finally {
                    if (hrOpen >= 0 && session != null && !session.equals(MemorySegment.NULL)) {
                        try {
                            Amsi.AmsiCloseSession(amsiContext, session);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            } catch (Throwable t) {
                LOGGER.debug("[WindowsAMSI] scanString error for {}: {}", safeName, t.getMessage());
                return AmsiVerdict.NOT_SCANNED;
            }
        }
    }

    @Override
    public void close() {
        synchronized (nativeLock) {
            if (active && !amsiContext.equals(MemorySegment.NULL)) {
                try {
                    Amsi.AmsiUninitialize(amsiContext);
                } catch (Throwable ignored) {
                }
            }
            amsiContext = MemorySegment.NULL;
            active = false;
            try {
                contextArena.close();
            } catch (Throwable ignored) {
            }
        }
    }

    public record AmsiVerdict(
            boolean scanned,
            boolean malwareDetected,
            boolean adminBlocked,
            int rawAmsiResult,
            int hresult
    ) {
        public static final AmsiVerdict NOT_SCANNED = new AmsiVerdict(false, false, false, 0, 0);
    }
}
