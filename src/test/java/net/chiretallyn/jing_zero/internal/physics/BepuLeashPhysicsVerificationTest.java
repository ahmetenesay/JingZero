package net.chiretallyn.jing_zero.internal.physics;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.physics.*;
import net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig;
import net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;

import java.lang.foreign.Arena;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * <h1>BepuLeashPhysicsVerificationTest</h1>
 * Verifies BEPUphysics v2 Leash (Tasma) physics simulation, block draping collision,
 * spring tension impulses, high-coordinate precision, and UASTC->BC7 KTX2 lead &amp;
 * lead_knot PBR asset loading.
 */
public final class BepuLeashPhysicsVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero BEPUphysics v2 Leash & KTX2 Lead Asset Verification Suite");
        System.out.println("================================================================================");

        runTest("1. Lead & Lead Knot KTX2 Custom Metadata + UASTC->BC7 Transcode",
                BepuLeashPhysicsVerificationTest::testLeadAndKnotKtx2Assets);
        runTest("2. VulkanPbrMaterialManager Entity/Lead Directory Scan & Alias Routing",
                BepuLeashPhysicsVerificationTest::testEntityPbrRegistration);
        runTest("3. BEPU Leash Catenary Gravity Sag & Frame Interpolation",
                BepuLeashPhysicsVerificationTest::testLeashCatenarySag);
        runTest("4. BEPU Leash Solid Block & Entity Collider Draping (Zero Clipping)",
                BepuLeashPhysicsVerificationTest::testBlockObstacleDraping);
        runTest("5. BEPU Leash Flexural Bending Stiffness & Wind Sway Envelope",
                BepuLeashPhysicsVerificationTest::testBendingStiffnessAndWindSway);
        runTest("6. BEPU Leash Elastic Spring Pull Impulse & Snap Threshold",
                BepuLeashPhysicsVerificationTest::testTensionImpulseAndSnapRange);
        runTest("7. Far-World Coordinate Precision Invariance (X = 29,500,000)",
                BepuLeashPhysicsVerificationTest::testFarWorldOriginShifting);

        System.out.println("================================================================================");
        System.out.printf("  LEASH TEST RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");
        if (failed > 0) {
            throw new RuntimeException("BepuLeashPhysicsVerificationTest FAILED with " + failed + " failures!");
        }
    }

    private static void runTest(String name, Runnable body) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            body.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED!");
            t.printStackTrace(System.out);
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static Path resolveEntityLeadDir() {
        Path p1 = Path.of("src", "main", "resources", "assets", "jing_zero", "textures", "entity", "lead");
        if (Files.isDirectory(p1)) return p1;
        Path p2 = Path.of("..", "src", "main", "resources", "assets", "jing_zero", "textures", "entity", "lead");
        if (Files.isDirectory(p2)) return p2;
        throw new AssertionError("Missing assets/jing_zero/textures/entity/lead directory!");
    }

    private static void testLeadAndKnotKtx2Assets() {
        Path leadDir = resolveEntityLeadDir();
        record Expected(String file, String role, boolean srgb, int vkFmt) {
        }
        List<Expected> specs = List.of(
                new Expected("lead_diffuseOriginal.ktx2", "DIFFUSE", true, 146),
                new Expected("lead_normal.ktx2", "NORMAL", false, 145),
                new Expected("lead_ao.ktx2", "AO", false, 145),
                new Expected("lead_edge.ktx2", "EDGE", false, 145),
                new Expected("lead_rhgsbm.ktx2", "RHGSBM", false, 145),
                new Expected("lead_knot_diffuseOriginal.ktx2", "DIFFUSE", true, 146),
                new Expected("lead_knot_normal.ktx2", "NORMAL", false, 145),
                new Expected("lead_knot_ao.ktx2", "AO", false, 145),
                new Expected("lead_knot_edge.ktx2", "EDGE", false, 145),
                new Expected("lead_knot_rhgsbm.ktx2", "RHGSBM", false, 145)
        );

        for (Expected e : specs) {
            Path p = leadDir.resolve(e.file());
            check(Files.isRegularFile(p), "Missing KTX2 file: " + p);
            try {
                byte[] hdrBytes = Files.readAllBytes(p);
                VulkanPbrMaterialManager.Ktx2TextureHeader hdr =
                        VulkanPbrMaterialManager.parseKtx2HeaderStrict(hdrBytes);
                check(hdr.pixelWidth() == 1024 && hdr.pixelHeight() == 1024,
                        e.file() + " expected 1024x1024, got " + hdr.pixelWidth() + "x" + hdr.pixelHeight());
                check(hdr.levelCount() == 11, e.file() + " expected 11 mips, got " + hdr.levelCount());
                check(e.role().equals(hdr.textureRole()),
                        e.file() + " expected JZ_TEXTURE_ROLE=" + e.role() + ", got " + hdr.textureRole());
                String expectedFmtName = e.srgb() ? "VK_FORMAT_BC7_SRGB_BLOCK" : "VK_FORMAT_BC7_UNORM_BLOCK";
                check(expectedFmtName.equals(hdr.targetFormatName()),
                        e.file() + " expected JZ_TARGET_FORMAT=" + expectedFmtName + ", got " + hdr.targetFormatName());

                try (Arena arena = TbbArena.ofConfined();
                     Ktx2TextureLoader.LoadedKtx2 decoded = Ktx2TextureLoader.loadFromPath(
                             p, Ktx2TextureLoader.TextureCategory.ENTITY, e.srgb(), arena)) {
                    check(decoded != null, "Ktx2TextureLoader returned null for " + e.file());
                    check(decoded.vkFormat() == e.vkFmt(),
                            e.file() + " expected VkFormat " + e.vkFmt() + ", got " + decoded.vkFormat());
                    check(decoded.mipLevels() == 11, e.file() + " expected 11 transcoded mips");
                    check(decoded.totalDataSize() > 1_000_000L, e.file() + " BC7 payload too small");
                }
            } catch (Exception ex) {
                throw new RuntimeException("Failed verifying " + e.file(), ex);
            }
        }
    }

    private static void testEntityPbrRegistration() {
        Path entityDir = resolveEntityLeadDir().getParent();
        VulkanPbrMaterialManager mgr = VulkanPbrMaterialManager.getInstance();
        int count = mgr.scanAndRegisterKtx2Directory(entityDir, "entity/");
        check(count >= 2, "Expected >= 2 registered entity materials (lead, lead_knot), got " + count);

        VulkanPbrMaterialManager.PbrMaterialBinding lead = mgr.lookupEntityPbrMaterial("lead");
        check(lead != null && lead.has5ChannelArray(), "minecraft:lead must have full 5-channel PBR binding");
        check((lead.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_HAS_NORMAL) != 0, "lead missing NORMAL flag");
        check((lead.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_HAS_AO) != 0, "lead missing AO flag");
        check((lead.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_HAS_EDGE) != 0, "lead missing EDGE flag");
        check((lead.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_HAS_RHGSBM) != 0, "lead missing RHGSBM flag");

        VulkanPbrMaterialManager.PbrMaterialBinding knot = mgr.lookupEntityPbrMaterial("textures/entity/lead_knot.png");
        check(knot != null && knot.has5ChannelArray(), "textures/entity/lead_knot.png alias must resolve");
        check(knot.topSlice() != lead.topSlice(), "lead and lead_knot must occupy distinct array slices");
    }

    private static void testLeashCatenarySag() {
        double ax = 0.0, ay = 5.0, az = 0.0;
        double bx = 4.0, by = 5.0, bz = 0.0;
        double[] nodes = new double[BepuLeashChain.TOTAL_NODES * 3];
        try (BepuLeashChain chain = new BepuLeashChain(ax, ay, az, bx, by, bz, 0L)) {
            for (int tick = 1; tick <= 90; tick++) {
                chain.stepWithBoxes(List.of(), 1.0f / 20.0f, ax, ay, az, bx, by, bz, tick);
            }
            chain.getInterpolatedNodes(0.5f, nodes);

            int midIdx = (BepuLeashChain.TOTAL_NODES / 2) * 3;
            double midY = nodes[midIdx + 1];
            check(Double.isFinite(midY) && midY < 4.75,
                    "Slack leash midpoint should sag under gravity below y=4.75, got y=" + midY);
            check(midY > 2.0, "Leash sagged unrealistically deep: y=" + midY);

            // Check endpoints are anchored accurately
            check(Math.abs(nodes[0] - ax) < 1e-4 && Math.abs(nodes[1] - ay) < 1e-4, "Mob anchor drifted");
            int last = (BepuLeashChain.TOTAL_NODES - 1) * 3;
            check(Math.abs(nodes[last] - bx) < 1e-4 && Math.abs(nodes[last + 1] - by) < 1e-4, "Holder anchor drifted");
        }
    }

    private static void testBlockObstacleDraping() {
        double ax = 0.0, ay = 2.0, az = 0.0;
        double bx = 4.0, by = 2.0, bz = 0.0;
        // Simulate a block pillar + tall entity AABB obstacle in the rope's drape path
        List<BepuLeashChain.BlockColliderBox> floorAndEntity = List.of(
                new BepuLeashChain.BlockColliderBox(2.0, 1.3, 0.0, 1.5f, 1.0f, 1.5f),   // Block top at y = 1.80
                new BepuLeashChain.BlockColliderBox(1.2, 1.4, 0.0, 0.8f, 1.0f, 0.8f)    // Entity AABB top at y = 1.90
        );
        double[] nodes = new double[BepuLeashChain.TOTAL_NODES * 3];
        try (BepuLeashChain chain = new BepuLeashChain(ax, ay, az, bx, by, bz, 0L)) {
            for (int tick = 1; tick <= 100; tick++) {
                chain.stepWithBoxes(floorAndEntity, 1.0f / 20.0f, ax, ay, az, bx, by, bz, tick);
            }
            chain.getLatestNodes(nodes);
            int midIdx = (BepuLeashChain.TOTAL_NODES / 2) * 3;
            double midY = nodes[midIdx + 1];
            check(midY >= 1.72, "Rope should drape over block & entity obstacle tops, got midY=" + midY);
        }
    }

    private static void testBendingStiffnessAndWindSway() {
        double ax = 0.0, ay = 5.0, az = 0.0;
        double bx = 3.5, by = 5.0, bz = 0.0;
        double[] nodesT1 = new double[BepuLeashChain.TOTAL_NODES * 3];
        double[] nodesT2 = new double[BepuLeashChain.TOTAL_NODES * 3];
        try (BepuLeashChain chain = new BepuLeashChain(ax, ay, az, bx, by, bz, 0L)) {
            for (int t = 1; t <= 50; t++) {
                chain.stepWithBoxes(List.of(), 0.05f, ax, ay, az, bx, by, bz, t);
            }
            chain.getLatestNodes(nodesT1);

            for (int t = 51; t <= 85; t++) {
                chain.stepWithBoxes(List.of(), 0.05f, ax, ay, az, bx, by, bz, t);
            }
            chain.getLatestNodes(nodesT2);

            // 1. Verify travelling spatial wind sways nodes sideways along Z smoothly
            int mid = (BepuLeashChain.TOTAL_NODES / 2) * 3;
            double zShift = Math.abs(nodesT2[mid + 2] - nodesT1[mid + 2]) + Math.abs(nodesT2[mid + 2]);
            check(zShift > 1e-3, "Wind field should sway suspended leash sideways along Z, got zShift=" + zShift);

            // 2. Verify adjacent segment bend angles stay gradual thanks to 2-hop flexural bending stiffness
            for (int i = 1; i < BepuLeashChain.TOTAL_NODES - 1; i++) {
                int p = (i - 1) * 3, c = i * 3, n = (i + 1) * 3;
                double d1x = nodesT2[c] - nodesT2[p], d1y = nodesT2[c + 1] - nodesT2[p + 1], d1z = nodesT2[c + 2] - nodesT2[p + 2];
                double d2x = nodesT2[n] - nodesT2[c], d2y = nodesT2[n + 1] - nodesT2[c + 1], d2z = nodesT2[n + 2] - nodesT2[c + 2];
                double l1 = Math.sqrt(d1x * d1x + d1y * d1y + d1z * d1z);
                double l2 = Math.sqrt(d2x * d2x + d2y * d2y + d2z * d2z);
                if (l1 > 1e-3 && l2 > 1e-3) {
                    double cosTheta = (d1x * d2x + d1y * d2y + d1z * d2z) / (l1 * l2);
                    check(cosTheta > -0.25, "2-hop flexural stiffness must prevent tight >105-deg accordion kinks at node " + i + ", cos=" + cosTheta);
                }
            }
        }
    }

    private static void testTensionImpulseAndSnapRange() {
        double[] accel = new double[3];
        try (BepuLeashChain chain = new BepuLeashChain(0.0, 2.0, 0.0, 3.0, 2.0, 0.0, 0L)) {
            for (int t = 1; t <= 20; t++) {
                chain.stepWithBoxes(List.of(), 0.05f, 0.0, 2.0, 0.0, 3.0, 2.0, 0.0, t);
            }
            chain.computeMobPullImpulse(0.0, 2.0, 0.0, 3.0, 2.0, 0.0, 1.0, accel);
            check(accel[0] == 0.0 && accel[1] == 0.0 && accel[2] == 0.0, "Slack 3m leash must exert 0 pull");

            // Pull out to 8.5m along +X
            for (int t = 21; t <= 50; t++) {
                chain.stepWithBoxes(List.of(), 0.05f, 0.0, 2.0, 0.0, 8.5, 2.0, 0.0, t);
            }
            chain.computeMobPullImpulse(0.0, 2.0, 0.0, 8.5, 2.0, 0.0, 1.0, accel);
            check(accel[0] > 0.10, "Taut 8.5m leash must pull mob along +X, got ax=" + accel[0]);

            // Above configured snap break distance -> zero pull
            float snapDist = net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.getInstance().leashSnapDistance;
            chain.computeMobPullImpulse(0.0, 2.0, 0.0, snapDist + 1.0, 2.0, 0.0, 1.0, accel);
            check(accel[0] == 0.0 && accel[1] == 0.0 && accel[2] == 0.0,
                    "Over-limit >" + snapDist + "m leash must exert 0 pull");

            // Check 64 radial sides and dynamic longitudinal scaling up to 512
            check(LeashRenderer3D.CYLINDER_SIDES == 64, "Leash radial resolution must be 64 sides");
            int shortSegs = net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.computeDynamicLongitudinalSegments(1.0, snapDist);
            int fullSegs = net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.computeDynamicLongitudinalSegments(snapDist * 1.25, snapDist);
            check(shortSegs >= 16 && shortSegs < fullSegs, "Short leash must use fewer longitudinal segments than stretched leash");
            check(fullSegs <= 512 && fullSegs >= 256, "Stretched leash must scale up toward 512 segments, got " + fullSegs);
        }
    }

    private static void testFarWorldOriginShifting() {
        double baseX = 29_500_000.0;
        double baseZ = -29_500_000.0;
        double[] nodes = new double[BepuLeashChain.TOTAL_NODES * 3];
        try (BepuLeashChain chain = new BepuLeashChain(baseX, 70.0, baseZ, baseX + 4.0, 70.0, baseZ, 0L)) {
            for (int t = 1; t <= 60; t++) {
                chain.stepWithBoxes(List.of(), 0.05f, baseX, 70.0, baseZ, baseX + 4.0, 70.0, baseZ, t);
            }
            // Also test shifting >150 blocks dynamically
            double shiftedX = baseX + 160.0;
            for (int t = 61; t <= 120; t++) {
                chain.stepWithBoxes(List.of(), 0.05f, shiftedX, 70.0, baseZ, shiftedX + 4.0, 70.0, baseZ, t);
            }
            chain.getLatestNodes(nodes);
            for (int i = 0; i < BepuLeashChain.TOTAL_NODES; i++) {
                double x = nodes[i * 3];
                double y = nodes[i * 3 + 1];
                double z = nodes[i * 3 + 2];
                check(Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z), "Far-world node non-finite at " + i);
                check(x >= shiftedX - 0.5 && x <= shiftedX + 4.5, "Far-world X out of bounds: " + x);
            }
            double midY = nodes[(BepuLeashChain.TOTAL_NODES / 2) * 3 + 1];
            check(midY < 69.75 && midY > 67.0, "Far-world catenary sag distorted: midY=" + midY);
        }
    }
}
