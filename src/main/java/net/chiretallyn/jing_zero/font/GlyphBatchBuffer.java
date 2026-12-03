package net.chiretallyn.jing_zero.font;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.math.MklMath;

/**
 * <h1>GlyphBatchBuffer</h1>
 * Per-thread zero-allocation glyph quad accumulator for 3D / world-space text rendering
 * ({@code BakedGlyph#render} inside {@code Font$StringRenderOutput} runs).
 * <p>
 * Instead of invoking Intel oneMKL {@code cblas_sgemm} per individual glyph (1 quad = 4 vertices,
 * where FFM/GEMM overhead exceeds scalar math), this buffer accumulates up to {@value #MAX_QUADS}
 * consecutive glyphs sharing the same {@code VertexConsumer} and transformation matrix and transforms
 * all {@code 4 * N} vertices in ONE vectorized {@link MklMath#transformGlyphQuadsBatchMkl} GEMM call.
 * <p>
 * Standalone single-glyph calls outside a string run bypass batching completely and use zero-allocation
 * inline FMA math.
 */
public final class GlyphBatchBuffer {

    public static final int MAX_QUADS = 256;
    private static final int MAX_VERTS = MAX_QUADS * 4;
    private static final ThreadLocal<ThreadState> TL = ThreadLocal.withInitial(ThreadState::new);

    private GlyphBatchBuffer() {
    }

    /**
     * Marks entry into a {@code Font$StringRenderOutput} character run.
     */
    public static void beginStringRun() {
        TL.get().inStringRun = true;
    }

    /**
     * Flushes any queued glyphs and exits the current string run.
     */
    public static void endStringRun() {
        ThreadState st = TL.get();
        if (st.quadCount > 0) {
            flushState(st);
        }
        st.inStringRun = false;
    }

    /**
     * Flushes queued glyphs if {@code buffer} matches the active target (safety hook for {@code BufferBuilder#end}).
     */
    public static void flushIfMatching(Object buffer) {
        ThreadState st = TL.get();
        if (st.quadCount > 0 && st.activeBuffer == buffer) {
            flushState(st);
        }
    }

    /**
     * Enqueues a glyph quad if inside a string run, or emits immediately with zero-alloc inline FMA otherwise.
     */
    public static void submitGlyphQuad(
            float x0, float y0, float x1, float y1,
            float x2, float y2, float x3, float y3,
            float u0, float v0, float u1, float v1,
            Object matrix, VertexConsumer buffer,
            float red, float green, float blue, float alpha,
            int packedLight) {
        if (buffer == null || matrix == null) {
            return;
        }
        ThreadState st = TL.get();
        if (!st.inStringRun) {
            emitSingleZeroAlloc(
                    st, x0, y0, x1, y1, x2, y2, x3, y3,
                    u0, v0, u1, v1, matrix, buffer, red, green, blue, alpha, packedLight);
            return;
        }

        if (st.quadCount > 0) {
            MklMath.extractMatrix4x4Into(matrix, st.singleMat);
            boolean sameTarget = (st.activeBuffer == buffer) && affineMatEquals(st.activeMat, st.singleMat);
            if (!sameTarget || st.quadCount >= MAX_QUADS) {
                flushState(st);
            }
        }

        if (st.quadCount == 0) {
            st.activeBuffer = buffer;
            st.activeMatrixRef = matrix;
            MklMath.extractMatrix4x4Into(matrix, st.activeMat);
        }

        int q = st.quadCount++;
        int vBase = q << 2;
        st.inX[vBase] = x0;
        st.inY[vBase] = y0;
        st.inX[vBase + 1] = x1;
        st.inY[vBase + 1] = y1;
        st.inX[vBase + 2] = x2;
        st.inY[vBase + 2] = y2;
        st.inX[vBase + 3] = x3;
        st.inY[vBase + 3] = y3;

        st.u0[q] = u0;
        st.v0[q] = v0;
        st.u1[q] = u1;
        st.v1[q] = v1;
        st.r[q] = red;
        st.g[q] = green;
        st.b[q] = blue;
        st.a[q] = alpha;
        st.light[q] = packedLight;
    }

    private static boolean affineMatEquals(float[] a, float[] b) {
        return a[0] == b[0] && a[1] == b[1] && a[3] == b[3]
                && a[4] == b[4] && a[5] == b[5] && a[7] == b[7]
                && a[8] == b[8] && a[9] == b[9] && a[11] == b[11];
    }

    private static void flushState(ThreadState st) {
        int count = st.quadCount;
        VertexConsumer buffer = st.activeBuffer;
        // Clear state BEFORE writing vertices so re-entrant buffer calls never double-flush
        st.quadCount = 0;
        st.activeBuffer = null;
        st.activeMatrixRef = null;
        if (count <= 0 || buffer == null) {
            return;
        }

        MklMath.transformGlyphQuadsBatchMkl(
                st.activeMat, st.inX, st.inY, st.outX, st.outY, st.outZ, count);

        for (int q = 0; q < count; q++) {
            int v = q << 2;
            float r = st.r[q], g = st.g[q], b = st.b[q], a = st.a[q];
            float u0 = st.u0[q], v0 = st.v0[q], u1 = st.u1[q], v1 = st.v1[q];
            int light = st.light[q];
            buffer.vertex(st.outX[v], st.outY[v], st.outZ[v]).color(r, g, b, a).uv(u0, v0).uv2(light).endVertex();
            buffer.vertex(st.outX[v + 1], st.outY[v + 1], st.outZ[v + 1]).color(r, g, b, a).uv(u0, v1).uv2(light).endVertex();
            buffer.vertex(st.outX[v + 2], st.outY[v + 2], st.outZ[v + 2]).color(r, g, b, a).uv(u1, v1).uv2(light).endVertex();
            buffer.vertex(st.outX[v + 3], st.outY[v + 3], st.outZ[v + 3]).color(r, g, b, a).uv(u1, v0).uv2(light).endVertex();
        }
    }

    private static void emitSingleZeroAlloc(
            ThreadState st,
            float x0, float y0, float x1, float y1,
            float x2, float y2, float x3, float y3,
            float u0, float v0, float u1, float v1,
            Object matrix, VertexConsumer buffer,
            float r, float g, float b, float a,
            int light) {
        float[] m = st.singleMat;
        MklMath.extractMatrix4x4Into(matrix, m);
        float m00 = m[0], m01 = m[1], m03 = m[3];
        float m10 = m[4], m11 = m[5], m13 = m[7];
        float m20 = m[8], m21 = m[9], m23 = m[11];

        buffer.vertex(Math.fma(m00, x0, Math.fma(m01, y0, m03)),
                        Math.fma(m10, x0, Math.fma(m11, y0, m13)),
                        Math.fma(m20, x0, Math.fma(m21, y0, m23)))
                .color(r, g, b, a).uv(u0, v0).uv2(light).endVertex();

        buffer.vertex(Math.fma(m00, x1, Math.fma(m01, y1, m03)),
                        Math.fma(m10, x1, Math.fma(m11, y1, m13)),
                        Math.fma(m20, x1, Math.fma(m21, y1, m23)))
                .color(r, g, b, a).uv(u0, v1).uv2(light).endVertex();

        buffer.vertex(Math.fma(m00, x2, Math.fma(m01, y2, m03)),
                        Math.fma(m10, x2, Math.fma(m11, y2, m13)),
                        Math.fma(m20, x2, Math.fma(m21, y2, m23)))
                .color(r, g, b, a).uv(u1, v1).uv2(light).endVertex();

        buffer.vertex(Math.fma(m00, x3, Math.fma(m01, y3, m03)),
                        Math.fma(m10, x3, Math.fma(m11, y3, m13)),
                        Math.fma(m20, x3, Math.fma(m21, y3, m23)))
                .color(r, g, b, a).uv(u1, v0).uv2(light).endVertex();
    }

    private static final class ThreadState {
        final float[] activeMat = new float[16];
        final float[] singleMat = new float[16];
        // 4 vertices per quad (packed TL, BL, BR, TR)
        final float[] inX = new float[MAX_VERTS];
        final float[] inY = new float[MAX_VERTS];
        final float[] outX = new float[MAX_VERTS];
        final float[] outY = new float[MAX_VERTS];
        final float[] outZ = new float[MAX_VERTS];
        final float[] u0 = new float[MAX_QUADS];
        final float[] v0 = new float[MAX_QUADS];
        final float[] u1 = new float[MAX_QUADS];
        final float[] v1 = new float[MAX_QUADS];
        final float[] r = new float[MAX_QUADS];
        final float[] g = new float[MAX_QUADS];
        final float[] b = new float[MAX_QUADS];
        final float[] a = new float[MAX_QUADS];
        final int[] light = new int[MAX_QUADS];
        boolean inStringRun;
        int quadCount;
        VertexConsumer activeBuffer;
        Object activeMatrixRef;
    }
}
