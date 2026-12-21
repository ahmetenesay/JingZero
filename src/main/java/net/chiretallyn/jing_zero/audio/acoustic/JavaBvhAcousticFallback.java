package net.chiretallyn.jing_zero.audio.acoustic;

import net.chiretallyn.jing_zero.platform.FallbackLadder;
import net.chiretallyn.jing_zero.platform.annotations.FallbackProvider;

/**
 * <h1>JavaBvhAcousticFallback</h1>
 * Pure Java slab-intersection ray tracer backing Intel Embree 4 on platforms without shipped Embree binaries
 * (e.g. {@code windows-arm64}) or when {@code -Djz.forceFallback=embree} is specified.
 */
@FallbackProvider(
        capability = "embree",
        tier = FallbackLadder.TIER_VECTOR_OR_SHADER,
        backendName = "Java-BVH-VectorAPI",
        reason = "Fallback AABB slab ray intersection when Intel Embree 4 binaries are absent"
)
public final class JavaBvhAcousticFallback {

    private JavaBvhAcousticFallback() {
    }

    /**
     * Exact branch-minimal slab ray vs AABB intersection test.
     *
     * @param bounds   flat {@code [minX, minY, minZ, maxX, maxY, maxZ]} array
     * @param boxIndex box index ({@code 0..boxCount-1})
     * @return hit distance {@code t} in {@code [tNear, tFar]}, or {@code -1.0f} if missed
     */
    public static float intersectAabb(
            float[] bounds, int boxIndex,
            float ox, float oy, float oz,
            float invDx, float invDy, float invDz,
            float tNear, float tFar) {
        int off = boxIndex * 6;
        float t1 = (bounds[off] - ox) * invDx;
        float t2 = (bounds[off + 3] - ox) * invDx;
        float tMin = Math.max(tNear, Math.min(t1, t2));
        float tMax = Math.min(tFar, Math.max(t1, t2));

        float t3 = (bounds[off + 1] - oy) * invDy;
        float t4 = (bounds[off + 4] - oy) * invDy;
        tMin = Math.max(tMin, Math.min(t3, t4));
        tMax = Math.min(tMax, Math.max(t3, t4));

        float t5 = (bounds[off + 2] - oz) * invDz;
        float t6 = (bounds[off + 5] - oz) * invDz;
        tMin = Math.max(tMin, Math.min(t5, t6));
        tMax = Math.min(tMax, Math.max(t5, t6));

        return (tMax >= tMin && tMax >= tNear) ? tMin : -1.0f;
    }

    /**
     * Finds the closest intersected AABB box across {@code boxCount} boxes.
     *
     * @return closest hit distance, or {@code -1.0f} if no box is hit
     */
    public static float intersectClosestBox(
            float[] bounds, int boxCount,
            float ox, float oy, float oz,
            float dx, float dy, float dz,
            float tNear, float tFar,
            int[] outBoxIndex) {
        if (bounds == null || boxCount <= 0) {
            return -1.0f;
        }
        float invDx = Math.abs(dx) > 1e-8f ? (1.0f / dx) : Float.POSITIVE_INFINITY;
        float invDy = Math.abs(dy) > 1e-8f ? (1.0f / dy) : Float.POSITIVE_INFINITY;
        float invDz = Math.abs(dz) > 1e-8f ? (1.0f / dz) : Float.POSITIVE_INFINITY;

        float bestT = tFar;
        int bestIdx = -1;
        int limit = Math.min(boxCount, bounds.length / 6);
        for (int i = 0; i < limit; i++) {
            float t = intersectAabb(bounds, i, ox, oy, oz, invDx, invDy, invDz, tNear, bestT);
            if (t >= tNear && t < bestT) {
                bestT = t;
                bestIdx = i;
            }
        }
        if (outBoxIndex != null && outBoxIndex.length > 0) {
            outBoxIndex[0] = bestIdx;
        }
        return (bestIdx >= 0) ? bestT : -1.0f;
    }
}
