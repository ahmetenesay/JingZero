package net.chiretallyn.jing_zero.repair;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.ShortTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * <h1>NbtTreeRepairEngine</h1>
 * Stage 3 Structural Binary NBT Backtracker, Self-Healer &amp; {@code .dat} Recovery Engine.
 * <p>
 * When standard {@link NbtIo#read} fails due to EOF truncation, corrupt array lengths, invalid tag IDs,
 * broken UTF-8 strings, missing {@code TAG_End} terminators, or injected {@code NaN}/{@code ±Infinity} floats,
 * this engine recovers every intact subtree via recursive backtracking + marker resynchronization
 * and runs {@link NaNForbidEngine} sanitization over the resulting tree.
 */
public final class NbtTreeRepairEngine {

    private static final int MAX_DEPTH = 256;
    private static final int MAX_LIST_ELEMENTS = 131_072;
    private static final int MAX_ARRAY_LEN = 262_144;
    private static final int MAX_STRING_BYTES = 32_767;

    private static final Set<String> KNOWN_RESYNC_KEYS = Set.of(
            "DataVersion", "xPos", "yPos", "zPos", "Status", "LastUpdate", "InhabitedTime",
            "isLightOn", "sections", "Heightmaps", "block_entities", "entities", "PostProcessing",
            "block_ticks", "fluid_ticks", "block_states", "biomes", "palette", "data",
            "SkyLight", "BlockLight", "Y", "Data", "Player", "Level", "Inventory", "Pos",
            "Motion", "Rotation", "Health", "AbsorptionAmount", "FallDistance", "Attributes"
    );

    private NbtTreeRepairEngine() {
    }

    /**
     * Parses a possibly truncated or mid-stream-corrupted binary NBT buffer into a valid {@link CompoundTag}.
     * Falls back seamlessly to standard {@link NbtIo#read} if the buffer is 100% intact.
     */
    public static NbtRepairReport parseAndRepair(byte[] rawNbtBytes) {
        if (rawNbtBytes == null || rawNbtBytes.length == 0) {
            return new NbtRepairReport(null, 0, 0, 1, 0, 0, true, "empty NBT buffer");
        }

        // Fast path: standard NbtIo if completely undamaged
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(rawNbtBytes))) {
            CompoundTag intact = NbtIo.read(dis);
            int nanFixes = NaNForbidEngine.sanitizeCompoundTag(intact);
            return new NbtRepairReport(intact, intact.size(), intact.size(), 0, 0, nanFixes, false,
                    nanFixes > 0 ? "intact NBT scrubbed (" + nanFixes + " NaN/Inf fixed)" : "intact NBT");
        } catch (Throwable ignored) {
            // Fall through into Stage 3 Structural NBT Backtracking & Resynchronization!
        }

        int rootStart = findRootCompoundOffset(rawNbtBytes);
        if (rootStart < 0) {
            return new NbtRepairReport(null, 0, 0, 1, 0, 0, true, "no TAG_Compound header found");
        }

        Cursor c = new Cursor(rawNbtBytes, rootStart);
        // Consume root tagId (0x0A) + root name
        c.readUByte();
        readSafeString(c);

        CompoundTag root = new CompoundTag();
        parseCompoundBody(c, root, 0, true);

        int nanFixes = NaNForbidEngine.sanitizeCompoundTag(root);
        String summary = "repaired NBT (tags=" + c.tagsRecovered
                + ", faults=" + c.structuralFaults
                + ", resyncs=" + c.resyncJumps
                + ", nanFixed=" + (c.nanValuesFixed + nanFixes) + ")";
        return new NbtRepairReport(
                root,
                root.size(),
                c.tagsRecovered,
                c.structuralFaults,
                c.resyncJumps,
                c.nanValuesFixed + nanFixes,
                c.hitEof,
                summary);
    }

    private static int findRootCompoundOffset(byte[] buf) {
        int limit = Math.min(buf.length - 3, 2048);
        for (int i = 0; i <= limit; i++) {
            if (buf[i] == Tag.TAG_COMPOUND) {
                int nameLen = ((buf[i + 1] & 0xFF) << 8) | (buf[i + 2] & 0xFF);
                if (nameLen <= 64 && i + 3 + nameLen < buf.length) {
                    if (isPlausibleUtf(buf, i + 3, nameLen)) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    private static boolean parseCompoundBody(Cursor c, CompoundTag target, int depth, boolean allowResync) {
        if (depth > MAX_DEPTH) {
            c.structuralFaults++;
            return false;
        }
        while (c.remaining() > 0) {
            int tagStartPos = c.pos;
            int rawType = c.readUByte();
            if (rawType < 0) {
                c.hitEof = true;
                return false;
            }
            byte tagId = (byte) rawType;
            if (tagId == Tag.TAG_END) {
                return true;
            }
            if (tagId < 1 || tagId > Tag.TAG_LONG_ARRAY) {
                c.structuralFaults++;
                c.pos = tagStartPos;
                if (allowResync && resyncNextKnownTag(c)) {
                    c.resyncJumps++;
                    continue;
                }
                return false;
            }

            String name = readPlausibleKeyString(c);
            if (name == null) {
                c.structuralFaults++;
                c.pos = tagStartPos;
                if (allowResync && resyncNextKnownTag(c)) {
                    c.resyncJumps++;
                    continue;
                }
                return false;
            }

            Tag value = parseTagPayload(c, tagId, depth + 1, allowResync);
            if (value == null) {
                c.structuralFaults++;
                if (allowResync && resyncNextKnownTag(c)) {
                    c.resyncJumps++;
                    continue;
                }
                return false;
            }
            target.put(name, value);
            c.tagsRecovered++;
        }
        c.hitEof = true;
        return false;
    }

    private static Tag parseTagPayload(Cursor c, byte tagId, int depth, boolean allowResync) {
        return switch (tagId) {
            case Tag.TAG_BYTE -> c.remaining() >= 1 ? ByteTag.valueOf((byte) c.readUByte()) : markEofNull(c);
            case Tag.TAG_SHORT -> c.remaining() >= 2 ? ShortTag.valueOf(c.readShort()) : markEofNull(c);
            case Tag.TAG_INT -> c.remaining() >= 4 ? IntTag.valueOf(c.readInt()) : markEofNull(c);
            case Tag.TAG_LONG -> c.remaining() >= 8 ? LongTag.valueOf(c.readLong()) : markEofNull(c);
            case Tag.TAG_FLOAT -> {
                if (c.remaining() < 4) yield markEofNull(c);
                float v = Float.intBitsToFloat(c.readInt());
                if (!Float.isFinite(v)) {
                    c.nanValuesFixed++;
                    NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.NBT_DAT, "binary TAG_Float=" + v);
                    v = 0.0f;
                }
                yield FloatTag.valueOf(v);
            }
            case Tag.TAG_DOUBLE -> {
                if (c.remaining() < 8) yield markEofNull(c);
                double v = Double.longBitsToDouble(c.readLong());
                if (!Double.isFinite(v)) {
                    c.nanValuesFixed++;
                    NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.NBT_DAT, "binary TAG_Double=" + v);
                    v = 0.0;
                }
                yield DoubleTag.valueOf(v);
            }
            case Tag.TAG_BYTE_ARRAY -> parseByteArrayTag(c);
            case Tag.TAG_STRING -> {
                String s = readSafeString(c);
                yield s != null ? StringTag.valueOf(s) : null;
            }
            case Tag.TAG_LIST -> parseListTag(c, depth);
            case Tag.TAG_COMPOUND -> {
                CompoundTag nested = new CompoundTag();
                parseCompoundBody(c, nested, depth + 1, false);
                yield nested;
            }
            case Tag.TAG_INT_ARRAY -> parseIntArrayTag(c);
            case Tag.TAG_LONG_ARRAY -> parseLongArrayTag(c);
            default -> null;
        };
    }

    private static Tag parseByteArrayTag(Cursor c) {
        if (c.remaining() < 4) return markEofNull(c);
        int len = c.readInt();
        if (len < 0 || len > MAX_ARRAY_LEN) return null;
        int avail = c.remaining();
        if (len <= avail) {
            byte[] arr = new byte[len];
            System.arraycopy(c.buf, c.pos, arr, 0, len);
            c.pos += len;
            return new ByteArrayTag(arr);
        }
        // Salvage truncated Light/Byte arrays (e.g. 2048-byte nibble array clipped cleanly)
        c.hitEof = true;
        c.structuralFaults++;
        byte[] salvaged = new byte[avail];
        System.arraycopy(c.buf, c.pos, salvaged, 0, avail);
        c.pos = c.buf.length;
        return new ByteArrayTag(salvaged);
    }

    private static Tag parseIntArrayTag(Cursor c) {
        if (c.remaining() < 4) return markEofNull(c);
        int len = c.readInt();
        if (len < 0 || len > MAX_ARRAY_LEN) return null;
        int availInts = c.remaining() / 4;
        int count = Math.min(len, availInts);
        if (len > availInts) {
            c.hitEof = true;
            c.structuralFaults++;
        }
        int[] arr = new int[count];
        for (int i = 0; i < count; i++) {
            arr[i] = c.readInt();
        }
        if (len > availInts) c.pos = c.buf.length;
        return new IntArrayTag(arr);
    }

    private static Tag parseLongArrayTag(Cursor c) {
        if (c.remaining() < 4) return markEofNull(c);
        int len = c.readInt();
        if (len < 0 || len > MAX_ARRAY_LEN) return null;
        int availLongs = c.remaining() / 8;
        int count = Math.min(len, availLongs);
        if (len > availLongs) {
            c.hitEof = true;
            c.structuralFaults++;
        }
        long[] arr = new long[count];
        for (int i = 0; i < count; i++) {
            arr[i] = c.readLong();
        }
        if (len > availLongs) c.pos = c.buf.length;
        return new LongArrayTag(arr);
    }

    private static Tag parseListTag(Cursor c, int depth) {
        if (c.remaining() < 5 || depth > MAX_DEPTH) return markEofNull(c);
        int elemIdRaw = c.readUByte();
        int count = c.readInt();
        if (elemIdRaw < 0 || elemIdRaw > Tag.TAG_LONG_ARRAY || count < 0 || count > MAX_LIST_ELEMENTS) {
            return null;
        }
        ListTag list = new ListTag();
        if (count == 0 || elemIdRaw == Tag.TAG_END) {
            return list;
        }
        byte elemId = (byte) elemIdRaw;
        for (int i = 0; i < count && c.remaining() > 0; i++) {
            int save = c.pos;
            Tag elem = parseTagPayload(c, elemId, depth + 1, false);
            if (elem == null) {
                c.pos = save;
                c.structuralFaults++;
                break;
            }
            list.add(elem);
        }
        return list;
    }

    private static String readPlausibleKeyString(Cursor c) {
        if (c.remaining() < 2) return null;
        int len = c.readUShort();
        if (len > 192 || len > c.remaining()) {
            return null;
        }
        if (!isPlausibleUtf(c.buf, c.pos, len)) {
            return null;
        }
        String s = new String(c.buf, c.pos, len, StandardCharsets.UTF_8);
        c.pos += len;
        return s;
    }

    private static String readSafeString(Cursor c) {
        if (c.remaining() < 2) return markEofNullString(c);
        int len = c.readUShort();
        if (len > MAX_STRING_BYTES) return null;
        int take = Math.min(len, c.remaining());
        if (take < len) {
            c.hitEof = true;
            c.structuralFaults++;
        }
        String s = new String(c.buf, c.pos, take, StandardCharsets.UTF_8);
        c.pos += take;
        return s;
    }

    private static boolean resyncNextKnownTag(Cursor c) {
        int start = c.pos + 1;
        int limit = Math.min(c.buf.length - 4, start + 65_536);
        for (int i = start; i <= limit; i++) {
            byte candidateId = c.buf[i];
            if (candidateId < 1 || candidateId > Tag.TAG_LONG_ARRAY) continue;
            int nameLen = ((c.buf[i + 1] & 0xFF) << 8) | (c.buf[i + 2] & 0xFF);
            if (nameLen < 1 || nameLen > 48 || i + 3 + nameLen >= c.buf.length) continue;
            if (!isPlausibleUtf(c.buf, i + 3, nameLen)) continue;
            String key = new String(c.buf, i + 3, nameLen, StandardCharsets.UTF_8);
            if (KNOWN_RESYNC_KEYS.contains(key)) {
                c.pos = i;
                return true;
            }
        }
        return false;
    }

    private static boolean isPlausibleUtf(byte[] buf, int off, int len) {
        if (len == 0) return true;
        int printable = 0;
        for (int i = 0; i < len; i++) {
            int b = buf[off + i] & 0xFF;
            if ((b >= 32 && b < 127) || b >= 128) {
                printable++;
            } else {
                return false;
            }
        }
        return printable == len;
    }

    private static Tag markEofNull(Cursor c) {
        c.hitEof = true;
        return null;
    }

    private static String markEofNullString(Cursor c) {
        c.hitEof = true;
        return null;
    }

    public record NbtRepairReport(
            CompoundTag root,
            int recoveredTopLevelTags,
            int totalTagsRecovered,
            int structuralFaultsBypassed,
            int resyncJumps,
            int nanValuesFixed,
            boolean truncatedMidTree,
            String summary
    ) {
        public boolean isUsable() {
            return root != null && totalTagsRecovered > 0;
        }
    }

    private static final class Cursor {
        final byte[] buf;
        int pos;
        int tagsRecovered;
        int structuralFaults;
        int resyncJumps;
        int nanValuesFixed;
        boolean hitEof;

        Cursor(byte[] buf, int startPos) {
            this.buf = buf;
            this.pos = startPos;
        }

        int remaining() {
            return Math.max(0, buf.length - pos);
        }

        int readUByte() {
            if (pos >= buf.length) return -1;
            return buf[pos++] & 0xFF;
        }

        int readUShort() {
            int b0 = buf[pos++] & 0xFF;
            int b1 = buf[pos++] & 0xFF;
            return (b0 << 8) | b1;
        }

        short readShort() {
            return (short) readUShort();
        }

        int readInt() {
            int b0 = buf[pos++] & 0xFF;
            int b1 = buf[pos++] & 0xFF;
            int b2 = buf[pos++] & 0xFF;
            int b3 = buf[pos++] & 0xFF;
            return (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
        }

        long readLong() {
            long hi = readInt() & 0xFFFFFFFFL;
            long lo = readInt() & 0xFFFFFFFFL;
            return (hi << 32) | lo;
        }
    }
}
