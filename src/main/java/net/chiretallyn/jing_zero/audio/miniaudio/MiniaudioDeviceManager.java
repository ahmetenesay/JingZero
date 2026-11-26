package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.MiniaudioLoader;
import net.chiretallyn.miniaudio.device.ma_context;
import net.chiretallyn.miniaudio.device.ma_device_id;
import net.chiretallyn.miniaudio.device.ma_device_info;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Bare-metal Miniaudio playback device enumerator &amp; hot-swap detector (100% OpenAL-free).
 */
public final class MiniaudioDeviceManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-MiniaudioDevices");
    private static final String OPENAL_PREFIX = "OpenAL Soft on ";
    private static final long CACHE_TTL_NS = 750_000_000L; // Avoid WASAPI context churn on per-tick checks
    private static volatile List<DeviceEntry> cachedDevices = Collections.emptyList();
    private static volatile String cachedDefaultName = "";
    private static volatile long lastEnumNanos = 0L;
    private MiniaudioDeviceManager() {
    }

    public static String normalizeDeviceName(@Nullable String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith(OPENAL_PREFIX)) {
            return s.substring(OPENAL_PREFIX.length()).trim();
        }
        return s;
    }

    public static synchronized List<DeviceEntry> refreshDevices(boolean force) {
        long now = System.nanoTime();
        if (!force && !cachedDevices.isEmpty() && (now - lastEnumNanos) < CACHE_TTL_NS) {
            return cachedDevices;
        }
        if (!MiniaudioLoader.isAvailable()) {
            cachedDevices = Collections.emptyList();
            cachedDefaultName = "";
            lastEnumNanos = now;
            return cachedDevices;
        }

        List<DeviceEntry> result = new ArrayList<>();
        String defaultName = "";

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment ctxCfg = Miniaudio.ma_context_config_init(arena);
            MemorySegment ctx = arena.allocate(ma_context.layout());
            int rc = Miniaudio.ma_context_init(MemorySegment.NULL, 0, ctxCfg, ctx);
            if (rc == Miniaudio.MA_SUCCESS()) {
                try {
                    MemorySegment ppPlayback = arena.allocate(ValueLayout.ADDRESS);
                    MemorySegment pCount = arena.allocate(ValueLayout.JAVA_INT);
                    int devRc = Miniaudio.ma_context_get_devices(
                            ctx, ppPlayback, pCount, MemorySegment.NULL, MemorySegment.NULL);
                    int count = pCount.get(ValueLayout.JAVA_INT, 0);
                    if (devRc == Miniaudio.MA_SUCCESS() && count > 0) {
                        MemorySegment basePtr = ppPlayback.get(ValueLayout.ADDRESS, 0);
                        if (!basePtr.equals(MemorySegment.NULL)) {
                            MemorySegment infos = basePtr.reinterpret(ma_device_info.sizeof() * count);
                            for (int i = 0; i < count; i++) {
                                MemorySegment info = ma_device_info.asSlice(infos, i);
                                String name = readCString(ma_device_info.name(info), 256);
                                boolean isDef = ma_device_info.isDefault(info) != 0;
                                MemorySegment idSlice = ma_device_info.id(info);
                                byte[] idBytes = idSlice.toArray(ValueLayout.JAVA_BYTE);
                                result.add(new DeviceEntry(name, isDef, idBytes));
                                if (isDef && defaultName.isEmpty()) {
                                    defaultName = name;
                                }
                            }
                        }
                    }
                } finally {
                    Miniaudio.ma_context_uninit(ctx);
                }
            } else {
                LOGGER.warn("[MiniaudioDeviceManager] ma_context_init returned {}", rc);
            }
        } catch (Throwable t) {
            LOGGER.warn("[MiniaudioDeviceManager] Failed enumerating Miniaudio devices: {}", t.getMessage());
        }

        if (defaultName.isEmpty() && !result.isEmpty()) {
            defaultName = result.get(0).name;
        }
        cachedDevices = Collections.unmodifiableList(result);
        cachedDefaultName = defaultName;
        lastEnumNanos = now;
        return cachedDevices;
    }

    public static List<String> getAvailableDeviceNames() {
        List<DeviceEntry> entries = refreshDevices(false);
        List<String> names = new ArrayList<>(entries.size());
        for (DeviceEntry e : entries) {
            names.add(e.name);
        }
        return names;
    }

    public static String getDefaultDeviceName() {
        refreshDevices(false);
        return cachedDefaultName;
    }

    @Nullable
    public static DeviceEntry findDeviceEntry(@Nullable String requestedName) {
        String norm = normalizeDeviceName(requestedName);
        if (norm.isEmpty()) return null;
        List<DeviceEntry> entries = refreshDevices(false);
        for (DeviceEntry e : entries) {
            if (e.name.equals(norm)) return e;
        }
        String lower = norm.toLowerCase(Locale.ROOT);
        for (DeviceEntry e : entries) {
            if (e.name.toLowerCase(Locale.ROOT).equals(lower)) return e;
        }
        for (DeviceEntry e : entries) {
            if (e.name.toLowerCase(Locale.ROOT).contains(lower)) return e;
        }
        return null;
    }

    public static MemorySegment allocateDeviceIdFor(@Nullable String requestedName, SegmentAllocator alloc) {
        DeviceEntry entry = findDeviceEntry(requestedName);
        if (entry == null || entry.rawDeviceIdBytes == null || entry.rawDeviceIdBytes.length < ma_device_id.sizeof()) {
            return MemorySegment.NULL;
        }
        MemorySegment idSeg = alloc.allocate(ma_device_id.layout());
        MemorySegment.copy(entry.rawDeviceIdBytes, 0, idSeg, ValueLayout.JAVA_BYTE, 0, (int) ma_device_id.sizeof());
        return idSeg;
    }

    public static boolean isDeviceConnected(@Nullable String deviceName) {
        String norm = normalizeDeviceName(deviceName);
        if (norm.isEmpty()) {
            return !refreshDevices(false).isEmpty();
        }
        return findDeviceEntry(norm) != null;
    }

    private static String readCString(MemorySegment slice, int maxBytes) {
        int len = 0;
        while (len < maxBytes && len < slice.byteSize()) {
            if (slice.get(ValueLayout.JAVA_BYTE, len) == 0) break;
            len++;
        }
        if (len == 0) return "";
        byte[] bytes = new byte[len];
        MemorySegment.copy(slice, ValueLayout.JAVA_BYTE, 0, bytes, 0, len);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public static final class DeviceEntry {
        public final String name;
        public final boolean isDefault;
        public final byte[] rawDeviceIdBytes;

        DeviceEntry(String name, boolean isDefault, byte[] rawDeviceIdBytes) {
            this.name = name;
            this.isDefault = isDefault;
            this.rawDeviceIdBytes = rawDeviceIdBytes;
        }
    }
}
