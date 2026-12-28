package net.chiretallyn.jing_zero.physics;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <h1>ClothPhysicsManager</h1>
 * Thread-safe manager owning BEPUphysics v2 {@link BepuClothGrid} instances for:
 * <ul>
 *   <li><b>World Banners (Flama):</b> Standing &amp; wall banners colliding with blocks and entities.</li>
 *   <li><b>Player Capes (Pelerin):</b> Shoulder-pinned capes coupled to player velocity, sprint/elytra airflow,
 *       and torso/leg anti-clipping colliders.</li>
 * </ul>
 */
public final class ClothPhysicsManager {

    private static final ClothPhysicsManager INSTANCE = new ClothPhysicsManager();
    private static final long STALE_TICKS = 100L;

    private final Map<Long, BepuClothGrid> bannerCloths = new ConcurrentHashMap<>();
    private final Map<UUID, BepuClothGrid> capeCloths = new ConcurrentHashMap<>();

    private ClothPhysicsManager() {
    }

    public static ClothPhysicsManager getInstance() {
        return INSTANCE;
    }

    private static List<AABB> collectWorldObstacles(
            Level level, BlockPos centerPos, double cx, double cy, double cz, double radius, Entity ignoreEntity) {
        List<AABB> boxes = new ArrayList<>(16);
        int minX = (int) Math.floor(cx - radius);
        int maxX = (int) Math.ceil(cx + radius);
        int minY = (int) Math.floor(cy - radius);
        int maxY = (int) Math.ceil(cy + radius);
        int minZ = (int) Math.floor(cz - radius);
        int maxZ = (int) Math.ceil(cz + radius);

        BlockPos.MutableBlockPos mPos = new BlockPos.MutableBlockPos();
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    if (x == centerPos.getX() && y == centerPos.getY() && z == centerPos.getZ()) continue;
                    mPos.set(x, y, z);
                    BlockState st = level.getBlockState(mPos);
                    if (st.isAir() || !st.blocksMotion()) continue;
                    VoxelShape shape = st.getCollisionShape(level, mPos);
                    if (shape.isEmpty()) continue;
                    for (AABB localBb : shape.toAabbs()) {
                        boxes.add(localBb.move(x, y, z));
                        if (boxes.size() >= 36) return boxes;
                    }
                }
            }
        }

        AABB search = new AABB(cx - radius, cy - radius, cz - radius, cx + radius, cy + radius, cz + radius);
        for (Entity e : level.getEntities(ignoreEntity, search)) {
            if (!e.isSpectator() && e.isAlive()) {
                boxes.add(e.getBoundingBox());
                if (boxes.size() >= 46) break;
            }
        }
        return boxes;
    }

    private static <K> void pruneMap(Map<K, BepuClothGrid> map, long currentTick) {
        Iterator<Map.Entry<K, BepuClothGrid>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<K, BepuClothGrid> e = it.next();
            if (currentTick - e.getValue().getLastActiveTick() > STALE_TICKS) {
                e.getValue().close();
                it.remove();
            }
        }
    }

    /**
     * Steps and samples a Banner's BEPU cloth lattice in world space.
     */
    public BepuClothGrid updateAndSampleBanner(
            BannerBlockEntity banner,
            float yawRad,
            boolean wallBanner,
            float partialTick,
            double[] outNodes) {
        Level level = banner.getLevel();
        if (level == null) return null;
        BlockPos pos = banner.getBlockPos();
        long nowTick = level.getGameTime();
        long key = pos.asLong();

        float width = 0.875f;  // ~14/16 block banner width
        float length = 1.75f;  // ~28/16 block banner length
        float thickness = 0.0625f; // 1/16 block (exact 1 pixel thickness in 16x model scale)

        double cx = pos.getX() + 0.5;
        double cy = pos.getY() + (wallBanner ? 0.92 : 1.92);
        double cz = pos.getZ() + 0.5;
        double rightX = Math.cos(yawRad) * (width * 0.5);
        double rightZ = Math.sin(yawRad) * (width * 0.5);

        double tlX = cx - rightX, tlY = cy, tlZ = cz - rightZ;
        double trX = cx + rightX, trY = cy, trZ = cz + rightZ;

        BepuClothGrid cloth = bannerCloths.computeIfAbsent(key,
                k -> new BepuClothGrid(width, length, thickness, 1.35f, tlX, tlY, tlZ, trX, trY, trZ, nowTick));

        if (cloth.getLastActiveTick() != nowTick) {
            List<AABB> obstacles = collectWorldObstacles(level, pos, cx, cy - 0.9, cz, 1.8, null);
            cloth.step(obstacles, 0.05f, tlX, tlY, tlZ, trX, trY, trZ, 0.0f, 0.0f, 0.0f, nowTick);
        }
        cloth.sampleInterpolatedNodes(partialTick, outNodes);
        return cloth;
    }

    /**
     * Steps and samples a Player Cape's BEPU cloth lattice in world space.
     */
    public BepuClothGrid updateAndSampleCape(
            AbstractClientPlayer player,
            float partialTick,
            double[] outNodes) {
        Level level = player.level();
        if (level == null) return null;
        long nowTick = level.getGameTime();
        UUID key = player.getUUID();

        double px = Mth.lerp(partialTick, player.xo, player.getX());
        double py = Mth.lerp(partialTick, player.yo, player.getY());
        double pz = Mth.lerp(partialTick, player.zo, player.getZ());
        float bodyYawRad = (float) Math.toRadians(Mth.lerp(partialTick, player.yBodyRotO, player.yBodyRot));

        float width = 0.58f;
        float length = 1.02f;
        float thickness = 0.0625f; // 1/16 block (exact 1 pixel thickness in 16x model scale)

        double backX = Math.sin(bodyYawRad) * 0.16;
        double backZ = -Math.cos(bodyYawRad) * 0.16;
        double rightX = Math.cos(bodyYawRad) * (width * 0.5);
        double rightZ = Math.sin(bodyYawRad) * (width * 0.5);
        double shoulderY = py + (player.isCrouching() ? 1.18 : 1.40);

        double tlX = px + backX - rightX, tlY = shoulderY, tlZ = pz + backZ - rightZ;
        double trX = px + backX + rightX, trY = shoulderY, trZ = pz + backZ + rightZ;

        BepuClothGrid cloth = capeCloths.computeIfAbsent(key,
                k -> new BepuClothGrid(width, length, thickness, 1.45f, tlX, tlY, tlZ, trX, trY, trZ, nowTick));

        if (cloth.getLastActiveTick() != nowTick) {
            List<AABB> obstacles = collectWorldObstacles(level, player.blockPosition(), px, py + 0.8, pz, 1.5, player);
            // Add player torso & legs anti-clipping collider box so cape flows cleanly over back
            obstacles.add(new AABB(px - 0.24, py + 0.05, pz - 0.24, px + 0.24, py + 1.36, pz + 0.24));
            Vec3 vel = player.getDeltaMovement();
            // Relative airflow from player motion (scaled to m/s from blocks/tick)
            float airX = (float) (-vel.x * 20.0);
            float airY = (float) (-vel.y * 20.0);
            float airZ = (float) (-vel.z * 20.0);
            cloth.step(obstacles, 0.05f, tlX, tlY, tlZ, trX, trY, trZ, airX, airY, airZ, nowTick);
        }
        cloth.sampleInterpolatedNodes(partialTick, outNodes);
        return cloth;
    }

    public void pruneStale(long currentTick) {
        pruneMap(bannerCloths, currentTick);
        pruneMap(capeCloths, currentTick);
    }

    public void clearAll() {
        for (BepuClothGrid c : bannerCloths.values()) c.close();
        bannerCloths.clear();
        for (BepuClothGrid c : capeCloths.values()) c.close();
        capeCloths.clear();
        ClothRenderer3D.clearHwrtClothCache();
    }
}
