package net.chiretallyn.jing_zero.memory.dod;

import java.util.Arrays;

/**
 * <h1>SoAStore</h1>
 * Data-Oriented Design (DOD) Structure-of-Arrays (SoA) container living strictly on-heap inside
 * Generational Shenandoah with <b>zero internal object references</b>.
 * <p>
 * To Generational Shenandoah's Concurrent Mark and Root Scan phases, each flat primitive array
 * ({@code long[]}, {@code float[]}, {@code int[]}) is a single O(1) leaf node instead of hundreds
 * of thousands of pointer-chasing OOP objects ({@code HashMap<BlockPos, Entry>}, {@code ArrayList<Record>}).
 * <p>
 * Supports O(1) open-addressed {@code long key -> int slot} lookup (zero {@code Long} boxing),
 * O(1) swap-remove compaction, and SIMD/SuperWord-friendly linear iteration over contiguous arrays.
 */
public final class SoAStore {

    private static final long EMPTY_KEY = Long.MIN_VALUE;
    private static final int DEFAULT_CAPACITY = 256;

    // Parallel flat SoA data arrays (zero inner object references!)
    private long[] keys;
    private float[] posX;
    private float[] posY;
    private float[] posZ;
    private float[] aux0;
    private float[] aux1;
    private int[] flags;
    private int[] materialOrId;
    private int size;

    // Open-addressed primitive hash table: long key -> int slot index (-1 = empty)
    private long[] tableKeys;
    private int[] tableSlots;
    private int tableMask;
    private int tableResizeThreshold;

    public SoAStore() {
        this(DEFAULT_CAPACITY);
    }

    public SoAStore(int initialCapacity) {
        int cap = Math.max(16, initialCapacity);
        this.keys = new long[cap];
        this.posX = new float[cap];
        this.posY = new float[cap];
        this.posZ = new float[cap];
        this.aux0 = new float[cap];
        this.aux1 = new float[cap];
        this.flags = new int[cap];
        this.materialOrId = new int[cap];
        this.size = 0;

        int tableCap = nextPowerOfTwo(Math.max(32, cap * 2));
        this.tableKeys = new long[tableCap];
        this.tableSlots = new int[tableCap];
        Arrays.fill(this.tableKeys, EMPTY_KEY);
        Arrays.fill(this.tableSlots, -1);
        this.tableMask = tableCap - 1;
        this.tableResizeThreshold = (tableCap * 2) / 3;
    }

    private static int mix64ToIndex(long z, int mask) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        z = z ^ (z >>> 31);
        return ((int) z) & mask;
    }

    private static int nextPowerOfTwo(int v) {
        int n = Integer.highestOneBit(Math.max(1, v - 1)) << 1;
        return Math.max(16, n);
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public int capacity() {
        return keys.length;
    }

    /**
     * Direct access to flat primitive arrays for C2 SuperWord / Java 25 Vector API loops.
     */
    public long[] keysArray() {
        return keys;
    }

    public float[] posXArray() {
        return posX;
    }

    public float[] posYArray() {
        return posY;
    }

    public float[] posZArray() {
        return posZ;
    }

    public float[] aux0Array() {
        return aux0;
    }

    public float[] aux1Array() {
        return aux1;
    }

    public int[] flagsArray() {
        return flags;
    }

    public int[] materialOrIdArray() {
        return materialOrId;
    }

    /**
     * Looks up the dense SoA slot index for {@code key}, or {@code -1} if absent. Zero allocation.
     */
    public int findSlot(long key) {
        if (key == EMPTY_KEY || size == 0) {
            return -1;
        }
        int idx = mix64ToIndex(key, tableMask);
        while (true) {
            long k = tableKeys[idx];
            if (k == key) {
                return tableSlots[idx];
            }
            if (k == EMPTY_KEY) {
                return -1;
            }
            idx = (idx + 1) & tableMask;
        }
    }

    public boolean containsKey(long key) {
        return findSlot(key) >= 0;
    }

    /**
     * Inserts or updates an entry by primitive {@code long} key. Returns the dense SoA slot index.
     */
    public int put(long key, float x, float y, float z, float a0, float a1, int flg, int matId) {
        if (key == EMPTY_KEY) {
            throw new IllegalArgumentException("Key Long.MIN_VALUE is reserved as open-addressing sentinel");
        }
        int existing = findSlot(key);
        if (existing >= 0) {
            posX[existing] = x;
            posY[existing] = y;
            posZ[existing] = z;
            aux0[existing] = a0;
            aux1[existing] = a1;
            flags[existing] = flg;
            materialOrId[existing] = matId;
            return existing;
        }

        if (size >= keys.length) {
            growDataArrays(keys.length * 2);
        }
        if (size + 1 >= tableResizeThreshold) {
            rehashTable(tableKeys.length * 2);
        }

        int slot = size++;
        keys[slot] = key;
        posX[slot] = x;
        posY[slot] = y;
        posZ[slot] = z;
        aux0[slot] = a0;
        aux1[slot] = a1;
        flags[slot] = flg;
        materialOrId[slot] = matId;

        insertTableEntry(key, slot);
        return slot;
    }

    /**
     * Removes {@code key} in O(1) via swap-with-last dense compaction and backward-shift table deletion.
     *
     * @return {@code true} if the key existed and was removed.
     */
    public boolean remove(long key) {
        if (key == EMPTY_KEY || size == 0) {
            return false;
        }
        int pos = findTablePos(key);
        if (pos < 0) {
            return false;
        }
        int removedSlot = tableSlots[pos];
        deleteTablePos(pos);

        int lastSlot = --size;
        if (removedSlot != lastSlot) {
            long movedKey = keys[lastSlot];
            keys[removedSlot] = movedKey;
            posX[removedSlot] = posX[lastSlot];
            posY[removedSlot] = posY[lastSlot];
            posZ[removedSlot] = posZ[lastSlot];
            aux0[removedSlot] = aux0[lastSlot];
            aux1[removedSlot] = aux1[lastSlot];
            flags[removedSlot] = flags[lastSlot];
            materialOrId[removedSlot] = materialOrId[lastSlot];

            int movedTablePos = findTablePos(movedKey);
            if (movedTablePos >= 0) {
                tableSlots[movedTablePos] = removedSlot;
            }
        }
        return true;
    }

    /**
     * Clears all entries in O(1) for the data arrays without releasing backing capacity.
     */
    public void clear() {
        if (size == 0) return;
        size = 0;
        Arrays.fill(tableKeys, EMPTY_KEY);
        Arrays.fill(tableSlots, -1);
    }

    public long estimateHeapBytes() {
        return (long) keys.length * (8L + 4L * 7L) + (long) tableKeys.length * (8L + 4L);
    }

    private void growDataArrays(int newCap) {
        keys = Arrays.copyOf(keys, newCap);
        posX = Arrays.copyOf(posX, newCap);
        posY = Arrays.copyOf(posY, newCap);
        posZ = Arrays.copyOf(posZ, newCap);
        aux0 = Arrays.copyOf(aux0, newCap);
        aux1 = Arrays.copyOf(aux1, newCap);
        flags = Arrays.copyOf(flags, newCap);
        materialOrId = Arrays.copyOf(materialOrId, newCap);
    }

    private void rehashTable(int newTableCap) {
        long[] newKeys = new long[newTableCap];
        int[] newSlots = new int[newTableCap];
        Arrays.fill(newKeys, EMPTY_KEY);
        Arrays.fill(newSlots, -1);
        int mask = newTableCap - 1;
        for (int s = 0; s < size; s++) {
            long k = keys[s];
            int idx = mix64ToIndex(k, mask);
            while (newKeys[idx] != EMPTY_KEY) {
                idx = (idx + 1) & mask;
            }
            newKeys[idx] = k;
            newSlots[idx] = s;
        }
        this.tableKeys = newKeys;
        this.tableSlots = newSlots;
        this.tableMask = mask;
        this.tableResizeThreshold = (newTableCap * 2) / 3;
    }

    private void insertTableEntry(long key, int slot) {
        int idx = mix64ToIndex(key, tableMask);
        while (tableKeys[idx] != EMPTY_KEY) {
            idx = (idx + 1) & tableMask;
        }
        tableKeys[idx] = key;
        tableSlots[idx] = slot;
    }

    private int findTablePos(long key) {
        int idx = mix64ToIndex(key, tableMask);
        while (true) {
            long k = tableKeys[idx];
            if (k == key) return idx;
            if (k == EMPTY_KEY) return -1;
            idx = (idx + 1) & tableMask;
        }
    }

    // Knuth / Robin-Hood backward-shift deletion (no tombstones -> zero lookup degradation over hours of play)
    private void deleteTablePos(int pos) {
        int hole = pos;
        int cur = (hole + 1) & tableMask;
        while (tableKeys[cur] != EMPTY_KEY) {
            int ideal = mix64ToIndex(tableKeys[cur], tableMask);
            boolean shouldMove = (hole <= cur)
                    ? (ideal <= hole || ideal > cur)
                    : (ideal <= hole && ideal > cur);
            if (shouldMove) {
                tableKeys[hole] = tableKeys[cur];
                tableSlots[hole] = tableSlots[cur];
                hole = cur;
            }
            cur = (cur + 1) & tableMask;
        }
        tableKeys[hole] = EMPTY_KEY;
        tableSlots[hole] = -1;
    }
}
