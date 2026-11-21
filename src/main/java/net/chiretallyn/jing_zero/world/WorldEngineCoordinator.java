package net.chiretallyn.jing_zero.world;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.world.math.MklWorldMath;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;
import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Central Coordinator &amp; Telemetry Hub for the JingZero 3-Library World Engine
 * (<b>Intel oneMKL + Intel oneTBB + Intel Embree 4</b>).
 * <p>
 * Boots, verifies, and monitors all world-simulation native subsystems:
 * <ul>
 *   <li><b>Intel oneMKL:</b> Terrain noise, BLAS trilinear chunk interpolation, cubic splines, 7D climate search,
 *       N-body mob-spawning potential, explosion/entity kinematics, A* heuristics, VSL SIMD RNG.</li>
 *   <li><b>Intel oneTBB:</b> Parallel biome generation, 256-column heightmap &amp; sky-light priming,
 *       concurrent block+sky lighting, parallel 1,352-ray explosion sweeps, async pathfinding &amp; worldgen compute arena.</li>
 *   <li><b>Intel Embree 4:</b> Native BVH ray/packet tracing ({@code rtcIntersect1/8/16}, {@code rtcOccluded1/8/16}),
 *       non-ray-tracing BVH-to-BVH broadphase collision ({@code rtcCollide}), and $O(\log N)$ nearest-neighbor /
 *       radius / AABB queries ({@code rtcPointQuery}).</li>
 * </ul>
 */
public final class WorldEngineCoordinator {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-WorldEngine");

    private static volatile boolean initialized = false;

    // Live atomic telemetry counters
    private static final AtomicLong MKL_NOISE_OPS = new AtomicLong(0L);
    private static final AtomicLong MKL_BLAS_OPS = new AtomicLong(0L);
    private static final AtomicLong MKL_SPLINE_OPS = new AtomicLong(0L);
    private static final AtomicLong MKL_CLIMATE_OPS = new AtomicLong(0L);
    private static final AtomicLong MKL_PHYSICS_OPS = new AtomicLong(0L);
    private static final AtomicLong MKL_PATH_OPS = new AtomicLong(0L);

    private static final AtomicLong TBB_WORLD_DISPATCHES = new AtomicLong(0L);

    private static final AtomicLong EMBREE_RAYS = new AtomicLong(0L);
    private static final AtomicLong EMBREE_POINT_QUERIES = new AtomicLong(0L);
    private static final AtomicLong EMBREE_COLLISIONS = new AtomicLong(0L);

    private WorldEngineCoordinator() {}

    public static synchronized void init() {
        if (initialized) return;

        LOGGER.info("[WorldEngineCoordinator] ========================================================");
        LOGGER.info("[WorldEngineCoordinator] Booting JingZero 3-Library World Engine (oneMKL + oneTBB + Embree 4)...");

        boolean tbbOk = false;
        try {
            TbbThreadingBridge.init();
            tbbOk = TbbThreadingBridge.isInitialized();
        } catch (Throwable t) {
            LOGGER.warn("[WorldEngineCoordinator] oneTBB init warning: {}", t.getMessage());
        }

        boolean mklOk = false;
        try {
            mklOk = MklWorldMath.isNativeAvailable();
            if (mklOk) {
                NativeAPIEventHandler.info(NativeAPIEventHandler.NativeAPI.MKL,
                        "World Math Engine online (Noise, BLAS Trilinear, Splines, Climate, Potential, Physics, VSL RNG)");
            }
        } catch (Throwable t) {
            LOGGER.warn("[WorldEngineCoordinator] oneMKL world math init warning: {}", t.getMessage());
        }

        boolean embreeOk = false;
        try {
            embreeOk = EmbreeWorldAccelerator.isAvailable();
            if (embreeOk) {
                NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.EMBREE, true,
                        EmbreeWorldAccelerator.getCapabilitySummary());
            }
        } catch (Throwable t) {
            LOGGER.warn("[WorldEngineCoordinator] Embree 4 world spatial init warning: {}", t.getMessage());
        }

        initialized = true;
        LOGGER.info("[WorldEngineCoordinator] World Engine Armed | oneTBB={} | oneMKL={} | Embree4={} ({})",
                tbbOk, mklOk, embreeOk, EmbreeWorldAccelerator.getCapabilitySummary());
        LOGGER.info("[WorldEngineCoordinator] ========================================================");
    }

    public static void shutdown() {
        WorldSpatialManager.closeAll();
    }

    public static boolean isInitialized() {
        return initialized;
    }

    public static void recordMklNoiseOps(long count) { MKL_NOISE_OPS.addAndGet(count); }
    public static void recordMklBlasOps(long count) { MKL_BLAS_OPS.addAndGet(count); }
    public static void recordMklSplineOps(long count) { MKL_SPLINE_OPS.addAndGet(count); }
    public static void recordMklClimateOps(long count) { MKL_CLIMATE_OPS.addAndGet(count); }
    public static void recordMklPhysicsOps(long count) { MKL_PHYSICS_OPS.addAndGet(count); }
    public static void recordMklPathOps(long count) { MKL_PATH_OPS.addAndGet(count); }
    public static void recordTbbWorldDispatches(long count) { TBB_WORLD_DISPATCHES.addAndGet(count); }
    public static void recordEmbreeRays(long count) { EMBREE_RAYS.addAndGet(count); }
    public static void recordEmbreePointQueries(long count) { EMBREE_POINT_QUERIES.addAndGet(count); }
    public static void recordEmbreeCollisions(long count) { EMBREE_COLLISIONS.addAndGet(count); }

    public static long getMklNoiseOps() { return MKL_NOISE_OPS.get(); }
    public static long getMklBlasOps() { return MKL_BLAS_OPS.get(); }
    public static long getMklSplineOps() { return MKL_SPLINE_OPS.get(); }
    public static long getMklClimateOps() { return MKL_CLIMATE_OPS.get(); }
    public static long getMklPhysicsOps() { return MKL_PHYSICS_OPS.get(); }
    public static long getMklPathOps() { return MKL_PATH_OPS.get(); }
    public static long getTbbWorldDispatches() { return TBB_WORLD_DISPATCHES.get(); }
    public static long getEmbreeRays() { return EMBREE_RAYS.get(); }
    public static long getEmbreePointQueries() { return EMBREE_POINT_QUERIES.get(); }
    public static long getEmbreeCollisions() { return EMBREE_COLLISIONS.get(); }

    public static String getTelemetryLine() {
        return String.format(
                "JZ-World [MKL: noise=%d blas=%d spline=%d phys=%d | TBB: %d | Embree4: rays=%d pq=%d col=%d]",
                MKL_NOISE_OPS.get(), MKL_BLAS_OPS.get(), MKL_SPLINE_OPS.get(), MKL_PHYSICS_OPS.get(),
                TBB_WORLD_DISPATCHES.get(),
                EMBREE_RAYS.get(), EMBREE_POINT_QUERIES.get(), EMBREE_COLLISIONS.get()
        );
    }
}
