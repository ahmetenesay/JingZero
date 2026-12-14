package net.chiretallyn.jing_zero.forge.mixin;

import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.VectorSpecies;
import net.chiretallyn.jing_zero.math.AdaptiveVectorLaneSelector;
import net.minecraft.world.level.chunk.DataLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Adaptive-Width Java Vector API ({@code jdk.incubator.vector}) Mixin for {@link DataLayer}.
 * <p>
 * Accelerates bulk 2048-byte light nibble array materialization ({@link #getData()}) and cloning
 * ({@link #copy()}) using {@link AdaptiveVectorLaneSelector#BYTE_SPECIES_BULK2048} (256-bit AVX2
 * or 512-bit AVX-512/AVX10 when natively supported — 100% full-register lane occupancy across
 * all 2048 bytes!).
 */
@Mixin(value = DataLayer.class, remap = false)
public abstract class DataLayerSimdMixin {

    private static final VectorSpecies<Byte> BULK_BYTE_SP = AdaptiveVectorLaneSelector.BYTE_SPECIES_BULK2048;

    @Shadow(aliases = {"f_62551_"})
    protected byte[] data;

    @Shadow(aliases = {"f_279645_"})
    private int defaultValue;

    /**
     * @author JingZero
     * @reason Bulk 256/512-bit Vector API fill on 2048-byte light nibble layer materialization
     */
    @Overwrite(aliases = {"m_7877_"})
    public byte[] getData() {
        if (this.data == null) {
            byte[] arr = new byte[2048];
            int def = this.defaultValue;
            if (def != 0) {
                byte packed = (byte) ((def & 0xF) | ((def & 0xF) << 4));
                ByteVector vFill = ByteVector.broadcast(BULK_BYTE_SP, packed);
                int step = BULK_BYTE_SP.length();
                int i = 0;
                int bound = 2048 - step;
                for (; i <= bound; i += step) {
                    vFill.intoArray(arr, i);
                }
                for (; i < 2048; i++) {
                    arr[i] = packed;
                }
            }
            this.data = arr;
        }
        return this.data;
    }

    /**
     * @author JingZero
     * @reason Bulk 256/512-bit Vector API clone on 2048-byte light nibble layers
     */
    @Overwrite(aliases = {"m_62569_"})
    public DataLayer copy() {
        byte[] src = this.data;
        if (src == null) {
            return new DataLayer(this.defaultValue);
        }
        int len = src.length;
        byte[] dst = new byte[len];
        int step = BULK_BYTE_SP.length();
        int i = 0;
        int bound = len - step;
        for (; i <= bound; i += step) {
            ByteVector.fromArray(BULK_BYTE_SP, src, i).intoArray(dst, i);
        }
        for (; i < len; i++) {
            dst[i] = src[i];
        }
        return new DataLayer(dst);
    }
}
