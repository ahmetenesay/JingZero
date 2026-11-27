package net.chiretallyn.skia;

import net.chiretallyn.skia.core.SkSamplingOptions_h;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Universal Hardware Sampling Options wrapper for native Skia (Project Panama FFM).
 * <p>
 * Provides zero-cost, high-performance sampling configurations:
 * <ul>
 *   <li><b>16x Anisotropic Filtering (AF):</b> High-order directional downsampling for 4K menus and oblique 3D signs.</li>
 *   <li><b>Trilinear Filtering:</b> Dual-level linear mipmap interpolation eliminating moiré aliasing.</li>
 *   <li><b>Bilinear Filtering:</b> Standard 2x2 bilinear texture smoothing.</li>
 *   <li><b>Bicubic Resampling:</b> Mitchell-Netravali and Catmull-Rom cubic splines for razor-sharp vector glyphs.</li>
 * </ul>
 */
public final class SkSamplingOptions {

    private static final Arena GLOBAL_ARENA = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();

    // Struct size of SkSamplingOptions in Skia C++ is 24 bytes:
    // int maxAniso (4 bytes) | bool useCubic (1 byte) | padding (3 bytes) |
    // float B (4 bytes) | float C (4 bytes) | int filter (4 bytes) | int mipmap (4 bytes)
    private static final long STRUCT_SIZE = 24L;

    // Singleton Presets
    private static final SkSamplingOptions PRESET_ANISO_16;
    private static final SkSamplingOptions PRESET_ANISO_8;
    private static final SkSamplingOptions PRESET_ANISO_4;
    private static final SkSamplingOptions PRESET_TRILINEAR;
    private static final SkSamplingOptions PRESET_BILINEAR;
    private static final SkSamplingOptions PRESET_NEAREST;
    private static final SkSamplingOptions PRESET_BICUBIC_CATMULL_ROM;
    private static final SkSamplingOptions PRESET_BICUBIC_MITCHELL;

    static {
        SkiaLoader.load();

        // 1. Native Anisotropic Presets (allocated via native SkSamplingOptions_Aniso downcall)
        PRESET_ANISO_16 = new SkSamplingOptions(SkSamplingOptions_h.SkSamplingOptions_Aniso(16));
        PRESET_ANISO_8  = new SkSamplingOptions(SkSamplingOptions_h.SkSamplingOptions_Aniso(8));
        PRESET_ANISO_4  = new SkSamplingOptions(SkSamplingOptions_h.SkSamplingOptions_Aniso(4));

        // 2. Trilinear Preset (Filter: kLinear=1, Mipmap: kLinear=2)
        MemorySegment tri = GLOBAL_ARENA.allocate(STRUCT_SIZE, 8L);
        tri.set(ValueLayout.JAVA_INT, 0L, 0); // maxAniso = 0
        tri.set(ValueLayout.JAVA_BYTE, 4L, (byte) 0); // useCubic = false
        tri.set(ValueLayout.JAVA_FLOAT, 8L, 0.0f); // B
        tri.set(ValueLayout.JAVA_FLOAT, 12L, 0.0f); // C
        tri.set(ValueLayout.JAVA_INT, 16L, SkSamplingOptions_h.kLinear()); // filter = 1
        tri.set(ValueLayout.JAVA_INT, 20L, SkSamplingOptions_h.SkMipmapMode_kLinear()); // mipmap = 2
        PRESET_TRILINEAR = new SkSamplingOptions(tri);

        // 3. Bilinear Preset (Filter: kLinear=1, Mipmap: kNone=0)
        MemorySegment bi = GLOBAL_ARENA.allocate(STRUCT_SIZE, 8L);
        bi.set(ValueLayout.JAVA_INT, 0L, 0);
        bi.set(ValueLayout.JAVA_BYTE, 4L, (byte) 0);
        bi.set(ValueLayout.JAVA_FLOAT, 8L, 0.0f);
        bi.set(ValueLayout.JAVA_FLOAT, 12L, 0.0f);
        bi.set(ValueLayout.JAVA_INT, 16L, SkSamplingOptions_h.kLinear());
        bi.set(ValueLayout.JAVA_INT, 20L, SkSamplingOptions_h.kNone());
        PRESET_BILINEAR = new SkSamplingOptions(bi);

        // 4. Nearest Preset (Filter: kNearest=0, Mipmap: kNone=0)
        MemorySegment near = GLOBAL_ARENA.allocate(STRUCT_SIZE, 8L);
        near.set(ValueLayout.JAVA_INT, 0L, 0);
        near.set(ValueLayout.JAVA_BYTE, 4L, (byte) 0);
        near.set(ValueLayout.JAVA_FLOAT, 8L, 0.0f);
        near.set(ValueLayout.JAVA_FLOAT, 12L, 0.0f);
        near.set(ValueLayout.JAVA_INT, 16L, SkSamplingOptions_h.kNearest());
        near.set(ValueLayout.JAVA_INT, 20L, SkSamplingOptions_h.kNone());
        PRESET_NEAREST = new SkSamplingOptions(near);

        // 5. Catmull-Rom Bicubic Preset (useCubic=true, B=0.0f, C=0.5f)
        MemorySegment catmull = GLOBAL_ARENA.allocate(STRUCT_SIZE, 8L);
        catmull.set(ValueLayout.JAVA_INT, 0L, 0);
        catmull.set(ValueLayout.JAVA_BYTE, 4L, (byte) 1); // useCubic = true
        catmull.set(ValueLayout.JAVA_FLOAT, 8L, 0.0f); // B = 0.0f
        catmull.set(ValueLayout.JAVA_FLOAT, 12L, 0.5f); // C = 0.5f
        catmull.set(ValueLayout.JAVA_INT, 16L, 0);
        catmull.set(ValueLayout.JAVA_INT, 20L, 0);
        PRESET_BICUBIC_CATMULL_ROM = new SkSamplingOptions(catmull);

        // 6. Mitchell-Netravali Bicubic Preset (useCubic=true, B=1/3, C=1/3)
        MemorySegment mitchell = GLOBAL_ARENA.allocate(STRUCT_SIZE, 8L);
        mitchell.set(ValueLayout.JAVA_INT, 0L, 0);
        mitchell.set(ValueLayout.JAVA_BYTE, 4L, (byte) 1); // useCubic = true
        mitchell.set(ValueLayout.JAVA_FLOAT, 8L, 1.0f / 3.0f); // B = 1/3
        mitchell.set(ValueLayout.JAVA_FLOAT, 12L, 1.0f / 3.0f); // C = 1/3
        mitchell.set(ValueLayout.JAVA_INT, 16L, 0);
        mitchell.set(ValueLayout.JAVA_INT, 20L, 0);
        PRESET_BICUBIC_MITCHELL = new SkSamplingOptions(mitchell);
    }

    private final MemorySegment handle;

    private SkSamplingOptions(MemorySegment handle) {
        this.handle = handle;
    }

    public MemorySegment handle() {
        return handle;
    }

    public boolean isAniso() {
        if (handle == null || handle.equals(MemorySegment.NULL)) return false;
        return SkSamplingOptions_h.SkSamplingOptions_isAniso(handle);
    }

    // Static Factory / Presets
    public static SkSamplingOptions aniso(int maxAniso) {
        if (maxAniso >= 16) return PRESET_ANISO_16;
        if (maxAniso >= 8)  return PRESET_ANISO_8;
        if (maxAniso >= 4)  return PRESET_ANISO_4;
        return PRESET_TRILINEAR;
    }

    public static SkSamplingOptions aniso16() {
        return PRESET_ANISO_16;
    }

    public static SkSamplingOptions aniso8() {
        return PRESET_ANISO_8;
    }

    public static SkSamplingOptions aniso4() {
        return PRESET_ANISO_4;
    }

    public static SkSamplingOptions trilinear() {
        return PRESET_TRILINEAR;
    }

    public static SkSamplingOptions bilinear() {
        return PRESET_BILINEAR;
    }

    public static SkSamplingOptions nearest() {
        return PRESET_NEAREST;
    }

    public static SkSamplingOptions bicubicCatmullRom() {
        return PRESET_BICUBIC_CATMULL_ROM;
    }

    public static SkSamplingOptions bicubicMitchell() {
        return PRESET_BICUBIC_MITCHELL;
    }

    /**
     * Default high-fidelity sampling option for 4K downscaling without aliasing or moiré.
     */
    public static SkSamplingOptions upqualDefault() {
        return PRESET_ANISO_16;
    }

    /**
     * Optimal sampling option for 4K container and menu textures.
     */
    public static SkSamplingOptions menuTexture() {
        return PRESET_ANISO_16;
    }

    /**
     * Optimal sampling option for text glyph rasterization and downscaling.
     */
    public static SkSamplingOptions fontGlyph() {
        return PRESET_BICUBIC_CATMULL_ROM;
    }

    /**
     * Distance-adaptive sampling option for 3D in-world signs.
     */
    public static SkSamplingOptions signText(double distanceBlocks) {
        if (distanceBlocks < 4.0) {
            return PRESET_ANISO_16;
        } else if (distanceBlocks < 12.0) {
            return PRESET_ANISO_8;
        } else {
            return PRESET_TRILINEAR;
        }
    }
}
