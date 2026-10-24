package net.chiretallyn.jing_zero.anvil;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Anvil Durability & Progressive Damage Subsystem.
 * <p>
 * Scales anvil durability to 256 uses with deterministic stage degradation:
 * - 256..171 uses: Fully pristine (Blocks.ANVIL)
 * - 170..86 uses: Slightly chipped (Blocks.CHIPPED_ANVIL)
 * - 85..1 uses: Heavily damaged (Blocks.DAMAGED_ANVIL)
 * - 0 uses: Anvil breaks (destruction sound + removal)
 */
public final class AnvilDurabilityManager {

    public static final int MAX_DURABILITY = 256;
    public static final int CHIPPED_THRESHOLD = 170;
    public static final int DAMAGED_THRESHOLD = 85;

    private static final ConcurrentHashMap<String, Integer> DURABILITY_MAP = new ConcurrentHashMap<>();

    private AnvilDurabilityManager() {}

    private static String getKey(Level level, BlockPos pos) {
        return level.dimension().location() + ":" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    public static int getDurability(Level level, BlockPos pos, BlockState state) {
        String key = getKey(level, pos);
        return DURABILITY_MAP.computeIfAbsent(key, k -> getInitialDurability(state));
    }

    public static int getInitialDurability(BlockState state) {
        if (state.is(Blocks.DAMAGED_ANVIL)) {
            return DAMAGED_THRESHOLD;
        } else if (state.is(Blocks.CHIPPED_ANVIL)) {
            return CHIPPED_THRESHOLD;
        }
        return MAX_DURABILITY;
    }

    public static void setDurability(Level level, BlockPos pos, int durability) {
        String key = getKey(level, pos);
        if (durability <= 0) {
            DURABILITY_MAP.remove(key);
        } else {
            DURABILITY_MAP.put(key, durability);
        }
    }

    public static void remove(Level level, BlockPos pos) {
        DURABILITY_MAP.remove(getKey(level, pos));
    }

    /**
     * Applies a single usage degradation to the anvil at pos.
     *
     * @return true if the anvil survived, false if destroyed
     */
    public static boolean applyAnvilUse(Level level, BlockPos pos, BlockState currentState) {
        if (!currentState.is(Blocks.ANVIL) && !currentState.is(Blocks.CHIPPED_ANVIL) && !currentState.is(Blocks.DAMAGED_ANVIL)) {
            return true;
        }

        int current = getDurability(level, pos, currentState);
        int remaining = current - 1;

        if (remaining <= 0) {
            remove(level, pos);
            level.removeBlock(pos, false);
            level.levelEvent(1029, pos, 0); // Anvil destroyed sound
            return false;
        }

        setDurability(level, pos, remaining);
        BlockState targetState = getProgressiveState(currentState, remaining);
        if (targetState != currentState) {
            level.setBlock(pos, targetState, 2);
        }
        level.levelEvent(1030, pos, 0); // Anvil used sound
        return true;
    }

    /**
     * Applies falling impact damage to the anvil at pos.
     */
    public static void applyFallDamage(Level level, BlockPos pos, BlockState currentState, float fallDistance) {
        int damage = Math.max(1, (int) (fallDistance * 10.0F));
        int current = getDurability(level, pos, currentState);
        int remaining = current - damage;

        if (remaining <= 0) {
            remove(level, pos);
            level.removeBlock(pos, false);
            level.levelEvent(1029, pos, 0);
        } else {
            setDurability(level, pos, remaining);
            BlockState targetState = getProgressiveState(currentState, remaining);
            if (targetState != currentState) {
                level.setBlock(pos, targetState, 2);
            }
        }
    }

    /**
     * Determines the visual stage based on remaining durability, preserving orientation.
     */
    public static BlockState getProgressiveState(BlockState currentState, int remainingDurability) {
        Direction facing = currentState.hasProperty(AnvilBlock.FACING)
                ? currentState.getValue(AnvilBlock.FACING)
                : Direction.NORTH;

        Block targetBlock;
        if (remainingDurability > CHIPPED_THRESHOLD) {
            targetBlock = Blocks.ANVIL;
        } else if (remainingDurability > DAMAGED_THRESHOLD) {
            targetBlock = Blocks.CHIPPED_ANVIL;
        } else {
            targetBlock = Blocks.DAMAGED_ANVIL;
        }

        if (currentState.is(targetBlock)) {
            return currentState;
        }

        return targetBlock.defaultBlockState().setValue(AnvilBlock.FACING, facing);
    }
}
