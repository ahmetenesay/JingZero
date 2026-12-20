package net.chiretallyn.jing_zero.physics;

import net.minecraft.world.level.Level;

/**
 * <h1>BepuPhysicsEngine</h1>
 * Central JingZero runtime coordinator for BEPUphysics v2 world physics subsystems
 * under {@code net.chiretallyn.jing_zero.physics} (presently driving physical Leash / Tasma simulation).
 */
public final class BepuPhysicsEngine {

    private static final BepuPhysicsEngine INSTANCE = new BepuPhysicsEngine();

    private BepuPhysicsEngine() {
    }

    public static BepuPhysicsEngine getInstance() {
        return INSTANCE;
    }

    public void tickClient(Level clientLevel) {
        if (clientLevel != null) {
            WindFieldSystem.getInstance().updateFromLevel(clientLevel);
            long gt = clientLevel.getGameTime();
            LeashPhysicsManager.getInstance().pruneStaleClientChains(gt);
            ClothPhysicsManager.getInstance().pruneStale(gt);
        }
    }

    public void tickServer(Level serverLevel) {
        if (serverLevel != null) {
            LeashPhysicsManager.getInstance().pruneStaleServerChains(serverLevel.getGameTime());
        }
    }

    public void onWorldUnload(Level level) {
        if (level == null || level.isClientSide()) {
            LeashPhysicsManager.getInstance().clearClientChains();
            ClothPhysicsManager.getInstance().clearAll();
        } else {
            LeashPhysicsManager.getInstance().clearAll();
            ClothPhysicsManager.getInstance().clearAll();
        }
    }

    public void shutdown() {
        LeashPhysicsManager.getInstance().clearAll();
        ClothPhysicsManager.getInstance().clearAll();
    }
}
