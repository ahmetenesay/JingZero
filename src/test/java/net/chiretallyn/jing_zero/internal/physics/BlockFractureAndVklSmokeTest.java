package net.chiretallyn.jing_zero.internal.physics;

import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.jing_zero.input.JZInputConfig;
import net.chiretallyn.jing_zero.physics.fracture.BlockFractureManager;
import net.chiretallyn.jing_zero.physics.fracture.ShardMaterialProfile.ShardMorphology;
import net.chiretallyn.jing_zero.physics.fracture.VoronoiShardPrototypePool;
import net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine;
import net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

/**
 * Self-contained verification suite for JingZero's full BEPUphysics v2 Simulation block fracture,
 * 7-morphology non-deterministic convex shards, zero-maglev resting manifolds, BEPU sleeping,
 * 4-channel OpenVKL RGBA16F smoke/dust/fire volumetrics, and gamepad rumble input-device gating.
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

        // 1. Config defaults & generous debris ceiling
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        cfg.resetDefaults();
        check(cfg.fractureShardsPerBlock == 18, "Default shards/block == 18");
        check(cfg.fractureMaxActiveShards == 1024, "Default max active shards == 1024");
        check(cfg.fracturePrototypeCount == 64, "Default prototype pool count == 64");
        check(cfg.fractureShardMaxTriangles == 96, "Default triangle budget == 96");
        check(cfg.blockFractureEnabled, "Block fracture enabled by default");
        check(cfg.explosionSmokeVklEnabled, "Explosion OpenVKL smoke/dust/fire enabled by default");
        check(cfg.fractureSecondaryBreakEnabled, "Secondary momentum block breaking enabled by default");
        check(cfg.suppressVanillaBreakParticles, "Vanilla 2D break particles suppressed by default");

        // 2. Non-deterministic 64-slot 7-morphology convex shard generation + BEPU ConvexHull validation
        VoronoiShardPrototypePool pool = VoronoiShardPrototypePool.getInstance();
        pool.shutdown();
        pool.ensureInitialized();

        Set<Long> uniqueFingerprints = new HashSet<>();
        Set<Long> uniqueSeeds = new HashSet<>();
        Set<ShardMorphology> seenMorphologies = EnumSet.noneOf(ShardMorphology.class);
        var bepuPool = BlockFractureManager.getInstance().getBepuPool();

        for (int i = 0; i < 64; i++) {
            VoronoiShardPrototypePool.ShardMeshData mesh = pool.getSlot(i).meshData;
            check(mesh != null, "Slot " + i + " mesh present");
            check(mesh.triangleCount() >= 4 && mesh.triangleCount() <= cfg.fractureShardMaxTriangles,
                    "Slot " + i + " triangle count in [4, 96] (actual=" + mesh.triangleCount() + ")");
            check(mesh.signedVolume() > 1e-6f, "Slot " + i + " positive signed volume");
            check(Float.isFinite(mesh.boundingRadius()) && mesh.boundingRadius() > 0.02f,
                    "Slot " + i + " finite boundingRadius");
            seenMorphologies.add(mesh.morphology());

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

            Vector3 hullCenter = new Vector3();
            ConvexHull bepuHull = mesh.createBepuConvexHull(bepuPool, hullCenter);
            check(bepuHull.FaceCount() >= 4, "Slot " + i + " valid BEPU ConvexHull faces");
            bepuHull.Dispose(bepuPool);

            uniqueFingerprints.add(mesh.geometryFingerprint());
            uniqueSeeds.add(mesh.generationSeed());
        }
        check(seenMorphologies.size() == ShardMorphology.values().length,
                "All 7 fracture morphologies populated across 64 slots (" + seenMorphologies.size() + "/7)");
        check(uniqueFingerprints.size() >= 60,
                "Non-deterministic prototypes produce distinct geometries (" + uniqueFingerprints.size() + "/64)");
        check(uniqueSeeds.size() == 64, "All 64 prototype seeds unique");

        VoronoiShardPrototypePool.ShardMeshData s1 = pool.generateNonDeterministicConvexShard(ShardMorphology.JAGGED_ROCK, 128);
        VoronoiShardPrototypePool.ShardMeshData s2 = pool.generateNonDeterministicConvexShard(ShardMorphology.JAGGED_ROCK, 128);
        check(s1.triangleCount() <= 128 && s2.triangleCount() <= 128, "Direct synthesis honors 128-tri cap");
        check(s1.geometryFingerprint() != s2.geometryFingerprint(),
                "Consecutive direct non-deterministic shards are not identical");

        // 3. REAL BEPUphysics v2 Simulation: Ring Buffer, Flush Ground Contact (Zero Maglev!), Sleeping & Expiry
        BlockFractureManager mgr = BlockFractureManager.getInstance();
        mgr.clearAll();
        cfg.fractureMaxActiveShards = 128;
        mgr.spawnBlockShards(
                0.0, 1.8, 0.0,
                160,
                0.0, 1.2, 0.0,
                2.2f,
                3.5f,
                BlockFractureManager.MaterialVisual.DEFAULT,
                false
        );
        check(mgr.getActiveShardCount() == 128,
                "BEPU ring buffer enforces max active cap (160 spawned -> 128 active)");

        // Step REAL BEPU Simulation for 2.2 seconds -> shards collide via GJK/EPA ConvexHull manifolds & settle flush on Y=0!
        for (int f = 0; f < 132; f++) {
            mgr.stepSimulation(null, 1.0f / 60.0f);
        }
        check(mgr.getActiveShardCount() > 0, "Shards alive at t=2.2s");
        double minRestingY = mgr.getMinActiveShardCenterY();
        check(minRestingY >= -0.05 && minRestingY <= 0.35,
                "BEPU ConvexHull shards rest flush on Y=0 ground without maglev gap (minY=" + minRestingY + ")");
        check(mgr.getSleepingShardCount() > 0,
                "BEPU IslandSleeper settles resting shards to sleep (sleeping=" + mgr.getSleepingShardCount() + ")");

        // Step past max lifetime -> all shards removed cleanly from BEPU Bodies
        for (int f = 0; f < 180; f++) {
            mgr.stepSimulation(null, 1.0f / 60.0f);
        }
        check(mgr.getActiveShardCount() == 0, "All BEPU shards expired and removed cleanly");

        // 4. OpenVKL 2.0 4-Channel RGBA16F Explosion Fireball + Soot Smoke + Block-Colored Mineral Dust
        OpenVklAtmosphereEngine vkl = OpenVklAtmosphereEngine.getInstance();
        vkl.clearSmokePlumes();
        check(!vkl.hasActiveVolumetricEvents(), "No volumetric events before detonation");

        vkl.spawnExplosionSmoke(12.0, 64.0, -8.0, 4.0f, 36);
        check(vkl.hasActiveSmoke() && vkl.getActiveSmokeCount() == 1, "Explosion smoke+fire plume spawned");

        float[] rgba = new float[4];
        vkl.evaluateVolumetricEventsAt(12.0f, 65.2f, -8.0f, 0.35f, 0.0f, 0.0f, rgba);
        check(rgba[0] > 0.25f, "Dense dark explosion soot near epicenter (dens=" + rgba[0] + ")");
        check(rgba[1] > 0.40f, "Hot incandescent fire core radiating inside smoke (fireTemp=" + rgba[1] + ")");
        check(rgba[2] < 0.26f, "Explosion soot has realistic dark charcoal albedo (lum=" + rgba[2] + ")");

        // Buoyant mushroom rise & wind advection at t=4.0s
        vkl.evaluateVolumetricEventsAt(14.4f, 71.0f, -8.0f, 4.0f, 1.0f, 0.0f, rgba);
        check(rgba[0] > 0.08f, "Buoyant wind-advected mushroom plume rises to y~71 (dens=" + rgba[0] + ")");

        // Far outside plume cutoff -> zero
        vkl.evaluateVolumetricEventsAt(80.0f, 65.0f, 80.0f, 0.5f, 0.0f, 0.0f, rgba);
        check(rgba[0] == 0.0f && rgba[1] == 0.0f, "Zero smoke/fire outside plume cutoff");

        // Hand-break block-colored mineral dust puff (warm sand / emissive glowstone)
        vkl.clearSmokePlumes();
        vkl.spawnBlockBreakDust(4.5, 65.5, 4.5, 0.88f, 0.78f, 0.45f, 1.2f, true);
        check(vkl.getActiveDustCount() == 1, "Block-break 3D mineral dust puff spawned");
        vkl.evaluateVolumetricEventsAt(4.5f, 65.6f, 4.5f, 0.25f, 0.0f, 0.0f, rgba);
        check(rgba[0] > 0.20f, "3D mineral dust cloud has visible optical density (dens=" + rgba[0] + ")");
        check(rgba[1] > 0.15f, "Emissive broken block releases glowing embers into dust (fire=" + rgba[1] + ")");
        check(rgba[3] > 0.25f, "Warm sandy block dust preserves warm chromatic tint (warmth=" + rgba[3] + ")");

        // 5. Gamepad Haptic Gate Proof (no motor signals when Keyboard/Mouse selected!)
        JZInputConfig inCfg = JZInputConfig.getInstance();
        JZInputConfig.InputDeviceMode savedMode = inCfg.inputDeviceMode;
        inCfg.inputDeviceMode = JZInputConfig.InputDeviceMode.KEYBOARD_MOUSE;
        check(!inCfg.isRumbleEffectiveEnabled(), "Rumble strictly disabled in KEYBOARD_MOUSE mode");
        inCfg.inputDeviceMode = savedMode;

        vkl.clearSmokePlumes();
        mgr.shutdown();
        cfg.resetDefaults();

        System.out.println("=== BlockFractureAndVklSmokeTest PASSED: " + passed + "/" + passed + " assertions ===");
    }
}
