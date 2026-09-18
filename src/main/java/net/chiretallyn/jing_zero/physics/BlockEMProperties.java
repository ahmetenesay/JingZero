package net.chiretallyn.jing_zero.physics;

import java.lang.foreign.GroupLayout;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Physical multi-spectral electromagnetic absorption properties for voxels.
 * Exactly 40 bytes to match StructuredBuffer layout in HLSL/GLSL.
 */
public record BlockEMProperties(
    float visibleAbsX,
    float visibleAbsY,
    float visibleAbsZ,
    float radioAbs,
    float microwaveAbs,
    float infraredAbs,
    float ultravioletAbs,
    float xrayAbs,
    float gammaAbs,
    float padding1
) {

    public static final long BYTE_SIZE = 40;

    public static final GroupLayout LAYOUT = MemoryLayout.structLayout(
        ValueLayout.JAVA_FLOAT.withName("visibleAbsX"),
        ValueLayout.JAVA_FLOAT.withName("visibleAbsY"),
        ValueLayout.JAVA_FLOAT.withName("visibleAbsZ"),
        ValueLayout.JAVA_FLOAT.withName("radioAbs"),
        ValueLayout.JAVA_FLOAT.withName("microwaveAbs"),
        ValueLayout.JAVA_FLOAT.withName("infraredAbs"),
        ValueLayout.JAVA_FLOAT.withName("ultravioletAbs"),
        ValueLayout.JAVA_FLOAT.withName("xrayAbs"),
        ValueLayout.JAVA_FLOAT.withName("gammaAbs"),
        ValueLayout.JAVA_FLOAT.withName("padding1")
    ).withName("BlockEMProperties");

    public BlockEMProperties(
        float visibleR, float visibleG, float visibleB,
        float radio, float microwave, float infrared,
        float ultraviolet, float xray, float gamma
    ) {
        this(visibleR, visibleG, visibleB, radio, microwave, infrared, ultraviolet, xray, gamma, 0.0f);
    }

    public static final BlockEMProperties VACUUM = new BlockEMProperties(
        0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f
    );

    public static final BlockEMProperties AIR = new BlockEMProperties(
        0.001f, 0.001f, 0.001f, 0.0001f, 0.0005f, 0.002f, 0.01f, 0.0001f, 0.00001f, 0.0f
    );

    public static final BlockEMProperties WATER = new BlockEMProperties(
        0.05f, 0.02f, 0.01f, 0.1f, 0.8f, 0.95f, 0.15f, 0.05f, 0.01f, 0.0f
    );

    public static final BlockEMProperties DENSE_ROCK = new BlockEMProperties(
        0.95f, 0.95f, 0.95f, 0.4f, 0.7f, 0.99f, 0.99f, 0.6f, 0.35f, 0.0f
    );

    public static final BlockEMProperties LEAD_SHIELD = new BlockEMProperties(
        0.99f, 0.99f, 0.99f, 0.99f, 0.99f, 0.99f, 0.99f, 0.98f, 0.95f, 0.0f
    );

    public void writeToSegment(MemorySegment segment, long byteOffset) {
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset, visibleAbsX);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 4, visibleAbsY);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 8, visibleAbsZ);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 12, radioAbs);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 16, microwaveAbs);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 20, infraredAbs);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 24, ultravioletAbs);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 28, xrayAbs);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 32, gammaAbs);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 36, padding1);
    }

    public static BlockEMProperties readFromSegment(MemorySegment segment, long byteOffset) {
        return new BlockEMProperties(
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 4),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 8),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 12),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 16),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 20),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 24),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 28),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 32),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 36)
        );
    }
}
