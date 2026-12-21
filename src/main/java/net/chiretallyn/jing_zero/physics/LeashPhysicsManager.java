package net.chiretallyn.jing_zero.physics;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <h1>LeashPhysicsManager</h1>
 * Thread-safe manager owning BEPUphysics v2 {@link BepuLeashChain} instances for both
 * client-side visual/collision simulation (with block collision &amp; partialTick interpolation)
 * and server-side physical tension feedback.
 */
public final class LeashPhysicsManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-LeashPhysics");
    private static final LeashPhysicsManager INSTANCE = new LeashPhysicsManager();
    private static final long STALE_TTL_TICKS = 10L;
    private final Map<Long, BepuLeashChain> clientChains = new ConcurrentHashMap<>();
    private final Map<Long, Long> clientChainLastStepNanos = new ConcurrentHashMap<>();
    private final Map<Long, BepuLeashChain> serverChains = new ConcurrentHashMap<>();
    private final AtomicLong clientTickCounter = new AtomicLong(0L);
    private final AtomicLong serverTickCounter = new AtomicLong(0L);
    private volatile long lastClientStepNanos = 0L;
    private LeashPhysicsManager() {
    }

    public static LeashPhysicsManager getInstance() {
        return INSTANCE;
    }

    private static long chainKey(int mobId, int holderId) {
        return (((long) mobId) << 32) | (holderId & 0xFFFFFFFFL);
    }

    private static void closeMatchingPrefix(Map<Long, BepuLeashChain> map, int mobId) {
        Iterator<Map.Entry<Long, BepuLeashChain>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, BepuLeashChain> e = it.next();
            if ((int) (e.getKey() >> 32) == mobId) {
                BepuLeashChain c = e.getValue();
                it.remove();
                if (c != null) c.close();
            }
        }
    }

    private static void pruneStale(Map<Long, BepuLeashChain> map, long currentTick) {
        if (map.isEmpty()) return;
        Iterator<Map.Entry<Long, BepuLeashChain>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, BepuLeashChain> e = it.next();
            BepuLeashChain chain = e.getValue();
            if (chain == null || Math.abs(currentTick - chain.getLastTickTimestamp()) > STALE_TTL_TICKS) {
                it.remove();
                if (chain != null) chain.close();
            }
        }
    }

    private static void clearMap(Map<Long, BepuLeashChain> map) {
        for (BepuLeashChain c : map.values()) {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
        map.clear();
    }

    private static Vec3 computeMobWorldAttach(Mob mob, float partialTick) {
        double bodyRotRad = Math.toRadians(net.minecraft.util.Mth.lerp(partialTick, mob.yBodyRotO, mob.yBodyRot)) + (Math.PI * 0.5);
        Vec3 offset = mob.getLeashOffset(partialTick);
        double dx = Math.cos(bodyRotRad) * offset.z + Math.sin(bodyRotRad) * offset.x;
        double dz = Math.sin(bodyRotRad) * offset.z - Math.cos(bodyRotRad) * offset.x;
        double mx = net.minecraft.util.Mth.lerp(partialTick, mob.xo, mob.getX()) + dx;
        double my = net.minecraft.util.Mth.lerp(partialTick, mob.yo, mob.getY()) + offset.y;
        double mz = net.minecraft.util.Mth.lerp(partialTick, mob.zo, mob.getZ()) + dz;
        return new Vec3(mx, my, mz);
    }

    /**
     * Advances/creates a client-side BEPU leash chain for the given mob &amp; holder and fills
     * {@code outNodes54} with smooth frame-interpolated or latest node world coordinates.
     */
    public void updateAndSampleClientLeash(
            Mob mob,
            Entity holder,
            float partialTick,
            double[] outNodes54) {
        if (mob == null || holder == null) return;

        Level level = mob.level();
        Vec3 mobAttach = computeMobWorldAttach(mob, partialTick);
        Vec3 holderAttach = holder.getRopeHoldPosition(partialTick);

        long key = chainKey(mob.getId(), holder.getId());
        long nowTick = (level != null) ? level.getGameTime() : clientTickCounter.get();

        BepuLeashChain chain = clientChains.get(key);
        if (chain == null) {
            BepuLeashChain created = new BepuLeashChain(
                    mobAttach.x, mobAttach.y, mobAttach.z,
                    holderAttach.x, holderAttach.y, holderAttach.z,
                    nowTick);
            BepuLeashChain prev = clientChains.putIfAbsent(key, created);
            if (prev != null) {
                created.close();
                chain = prev;
            } else {
                chain = created;
            }
        }

        long nowNanos = System.nanoTime();
        Long prevChainNanos = clientChainLastStepNanos.get(key);
        long elapsedNanos = (prevChainNanos == null) ? 16_666_667L : (nowNanos - prevChainNanos);
        // Step each leash at most once per ~15ms (60 Hz cap) so multi-pass rendering or high FPS never over-steps BEPU
        if (prevChainNanos == null || elapsedNanos >= 15_000_000L) {
            clientChainLastStepNanos.put(key, nowNanos);
            float dt = (float) Math.max(1.0 / 120.0, Math.min(0.025, elapsedNanos * 1e-9));
            chain.step(level, mob, holder, dt,
                    mobAttach.x, mobAttach.y, mobAttach.z,
                    holderAttach.x, holderAttach.y, holderAttach.z,
                    nowTick);
        }
        chain.getLatestNodes(outNodes54);
        // Lock endpoints cleanly to exact partialTick interpolated entity poses so zero sub-tick gap appears
        outNodes54[0] = mobAttach.x;
        outNodes54[1] = mobAttach.y;
        outNodes54[2] = mobAttach.z;
        int last = (BepuLeashChain.TOTAL_NODES - 1) * 3;
        outNodes54[last] = holderAttach.x;
        outNodes54[last + 1] = holderAttach.y;
        outNodes54[last + 2] = holderAttach.z;
    }

    /**
     * Marks frame end timing for client leash step delta calculation and prunes disconnected/dropped leashes.
     */
    public void onClientFrameEnd() {
        lastClientStepNanos = System.nanoTime();
    }

    /**
     * Steps server-side BEPU leash physics and computes real spring-tension velocity delta for the attached mob.
     * Safe to invoke from parallel TBB tick regions (each chain uses its own synchronized BEPU simulation).
     */
    public void stepServerLeashTension(Mob mob, Entity holder, double followLeashSpeed, double[] outAccel3) {
        outAccel3[0] = 0.0;
        outAccel3[1] = 0.0;
        outAccel3[2] = 0.0;
        if (mob == null || holder == null) return;

        Level level = mob.level();
        Vec3 mobAttach = computeMobWorldAttach(mob, 1.0f);
        Vec3 holderAttach = holder.getRopeHoldPosition(1.0f);

        long key = chainKey(mob.getId(), holder.getId());
        long nowTick = (level != null) ? level.getGameTime() : serverTickCounter.get();

        BepuLeashChain chain = serverChains.get(key);
        if (chain == null) {
            BepuLeashChain created = new BepuLeashChain(
                    mobAttach.x, mobAttach.y, mobAttach.z,
                    holderAttach.x, holderAttach.y, holderAttach.z,
                    nowTick);
            BepuLeashChain prev = serverChains.putIfAbsent(key, created);
            if (prev != null) {
                created.close();
                chain = prev;
            } else {
                chain = created;
            }
        }

        chain.step(level, mob, holder, 1.0f / 20.0f,
                mobAttach.x, mobAttach.y, mobAttach.z,
                holderAttach.x, holderAttach.y, holderAttach.z,
                nowTick);
        chain.computeMobPullImpulse(
                mob.getX(), mob.getY(), mob.getZ(),
                holder.getX(), holder.getY(), holder.getZ(),
                followLeashSpeed,
                outAccel3);
    }

    /**
     * Releases any BEPU chain associated with a mob when its leash drops or the mob despawns.
     */
    public void releaseMobLeashes(int mobEntityId) {
        closeMatchingPrefix(clientChains, mobEntityId);
        closeMatchingPrefix(serverChains, mobEntityId);
    }

    public void pruneStaleClientChains(long currentTick) {
        clientTickCounter.set(currentTick);
        pruneStale(clientChains, currentTick);
    }

    public void pruneStaleServerChains(long currentTick) {
        serverTickCounter.set(currentTick);
        pruneStale(serverChains, currentTick);
    }

    public void clearClientChains() {
        clearMap(clientChains);
        clientChainLastStepNanos.clear();
        lastClientStepNanos = 0L;
    }

    public void clearAll() {
        clearMap(clientChains);
        clientChainLastStepNanos.clear();
        clearMap(serverChains);
        lastClientStepNanos = 0L;
        LOGGER.debug("[LeashPhysicsManager] Released all BEPU leash simulations.");
    }

    public int getActiveClientChainCount() {
        return clientChains.size();
    }

    public int getActiveServerChainCount() {
        return serverChains.size();
    }
}
