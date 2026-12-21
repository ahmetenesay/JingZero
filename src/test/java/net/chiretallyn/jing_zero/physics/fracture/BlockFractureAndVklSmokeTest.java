package net.chiretallyn.jing_zero.physics.fracture;

import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine;
import net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig;

import java.util.HashSet;
import java.util.Set;

/**
 * Headless self-contained verification suite for JingZero's non-deterministic 3D block fracture
 * prototypes, BEPU ConvexHull construction, rigid-body ground collision + ring buffer cap,
 * and OpenVKL volumetric explosion smoke plume evolution.
 */
public final class BlockFractureAndVklSmokeTest {

    private static int passed = 0;

    private static void check(boolean cond, String label) {
        if (!cond) {
            throw new AssertionError("FAILED: " + label);
        }
        passed++;
    }

    static void main(String[] args) {
        System.out.println("=== BlockFractureAndVklSmokeTest START ===");

        // 1. Config bounds & resetDefaults
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        cfg.resetDefaults();
        check(cfg.fracturePrototypeCount == 64, "Default prototype pool count == 64");
        check(cfg.fractureShardMaxTriangles == 96, "Default triangle budget == 96");
        check(cfg.blockFractureEnabled, "Block fracture enabled by default");
        check(cfg.explosionSmokeVklEnabled, "Explosion OpenVKL smoke enabled by default");

        // 2. Non-deterministic 64-slot convex shard generation + BEPU ConvexHull validation
        VoronoiShardPrototypePool pool = VoronoiShardPrototypePool.getInstance();
        pool.shutdown();
        pool.ensureInitialized();

        Set<Long> uniqueFingerprints = new HashSet<>();
        Set<Long> uniqueSeeds = new HashSet<>();
        var bepuPool = BlockFractureManager.getInstance().getBepuPool();

        for (int i = 0; i < 64; i++) {
            VoronoiShardPrototypePool.ShardMeshData mesh = pool.getSlot(i).meshData;
            check(mesh != null, "Slot " + i + " mesh present");
            check(mesh.triangleCount() >= 4 && mesh.triangleCount() <= cfg.fractureShardMaxTriangles,
                    "Slot " + i + " triangle count in [4, 96] (actual=" + mesh.triangleCount() + ")");
            check(mesh.signedVolume() > 1e-4f, "Slot " + i + " positive signed volume");
            check(Float.isFinite(mesh.boundingRadius()) && mesh.boundingRadius() > 0.05f,
                    "Slot " + i + " finite boundingRadius");

            // Check unit normals and clamped UVs
            float[] norms = mesh.normalsXyz();
            float[] uvs = mesh.uvs();
            for (int v = 0; v < mesh.vertexCount(); v++) {
                float nx = norms[v * 3];
                float ny = norms[v * 3 + 1];
                float nz = norms[v * 3 + 2];
                float lenSq = nx * nx + ny * ny + nz * nz;
                check(Math.abs(lenSq - 1.0f) < 1e-2f, "Slot " + i + " unit normal");
                float uu = uvs[v * 2];
                float vv = uvs[v * 2 + 1];
                check(uu >= 0.04f && uu <= 0.96f && vv >= 0.04f && vv <= 0.96f,
                        "Slot " + i + " UV bounded in [0.04, 0.96]");
            }

            // Construct real BEPU ConvexHull from unique hull points
            Vector3 hullCenter = new Vector3();
            ConvexHull bepuHull = mesh.createBepuConvexHull(bepuPool, hullCenter);
            check(bepuHull.FaceToVertexIndicesStart.Length >= 4, "Slot " + i + " valid BEPU ConvexHull faces");
            bepuHull.Dispose(bepuPool);

            uniqueFingerprints.add(mesh.geometryFingerprint());
            uniqueSeeds.add(mesh.generationSeed());
        }
        check(uniqueFingerprints.size() >= 60,
                "Non-deterministic prototypes produce distinct geometries (" + uniqueFingerprints.size() + "/64)");
        check(uniqueSeeds.size() == 64, "All 64 prototype seeds unique");

        // Fresh direct synthesis check at 128-triangle ceiling
        VoronoiShardPrototypePool.ShardMeshData s1 = pool.generateNonDeterministicConvexShard(128);
        VoronoiShardPrototypePool.ShardMeshData s2 = pool.generateNonDeterministicConvexShard(128);
        check(s1.triangleCount() <= 128 && s2.triangleCount() <= 128, "Direct synthesis honors 128-tri cap");
        check(s1.geometryFingerprint() != s2.geometryFingerprint(),
                "Consecutive direct non-deterministic shards are not identical");

        // 3. BEPU Rigid Body Ring Buffer, Gravity, Ground Bounce & Fade Expiry
        BlockFractureManager mgr = BlockFractureManager.getInstance();
        mgr.clearAll();
        cfg.fractureMaxActiveShards = 128;
        mgr.spawnBlockShards(
                0.0, 2.5, 0.0,
                160,
                0.0, 2.0, 0.0,
                3.0f,
                2.0f,
                BlockFractureManager.MaterialVisual.DEFAULT,
                true
        );
        check(mgr.getActiveShardCount() == 128,
                "Ring buffer enforces max active cap (160 spawned -> 128 active)");

        // Step physics for 1.5s -> shards should drop/bounce onto ground y >= 0
        for (int f = 0; f < 90; f++) {
            mgr.stepSimulation(null, 1.0f / 60.0f);
        }
        check(mgr.getActiveShardCount() > 0, "Shards still alive at t=1.5s");

        // Step further past 2.0s * 1.25 max lifetime jitter -> all shards must recycle to 0
        for (int f = 0; f < 100; f++) {
            mgr.stepSimulation(null, 1.0f / 60.0f);
        }
        check(mgr.getActiveShardCount() == 0, "All shards faded and recycled after lifetime");

        // 4. OpenVKL Explosion Smoke Plume Buoyancy & Dissipation
        OpenVklAtmosphereEngine vkl = OpenVklAtmosphereEngine.getInstance();
        vkl.clearSmokePlumes();
        check(!vkl.hasActiveSmoke(), "No smoke before explosion");

        vkl.spawnExplosionSmoke(12.0, 64.0, -8.0, 4.0f, 32);
        check(vkl.hasActiveSmoke() && vkl.getActiveSmokeCount() == 1, "Smoke plume spawned on explosion");

        // Near epicenter shortly after blast (t = 0.5s): core rises slightly (~65.2) with strong density
        float earlyDens = vkl.evaluateSmokeDensityAt(12.0f, 65.2f, -8.0f, 0.5f, 0.0f, 0.0f);
        check(earlyDens > 5.0f, "Strong OpenVKL smoke density near epicenter at t=0.5s (actual=" + earlyDens + ")");

        // Later (t = 4.0s): plume rises noticeably upward & drifts with wind
        float highDens = vkl.evaluateSmokeDensityAt(14.6f, 71.0f, -8.0f, 4.0f, 1.0f, 0.0f);
        check(highDens > 1.0f, "Buoyant wind-advected smoke plume rises to y~71 by t=4.0s (actual=" + highDens + ")");

        // Far away outside blast radius: zero pollution
        float farDens = vkl.evaluateSmokeDensityAt(80.0f, 65.0f, 80.0f, 0.5f, 0.0f, 0.0f);
        check(farDens == 0.0f, "Zero smoke outside plume cutoff radius");

        vkl.clearSmokePlumes();
        mgr.shutdown();
        cfg.resetDefaults();

        System.out.println("=== BlockFractureAndVklSmokeTest PASSED: " + passed + "/" + passed + " assertions ===");
    }
}
