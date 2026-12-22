package net.caffeinemc.lithium.common.shapes;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Fast epsilon-exact {@code joinIsNotEmpty} matcher for single-box / simple-cube
 * {@link VoxelShape} pairs, avoiding vanilla {@code IndirectMerger} and {@code DoubleList}
 * allocations on hot collision, piston, and block-face checks.
 * <p>
 * Adapted from CaffeineMC Lithium (LGPLv3) for Minecraft 1.20.1 / JingZero.
 * See {@code LICENSE_LITHIUM.txt} &amp; {@code NOTICE_LITHIUM.txt}.
 */
public final class VoxelShapeCubeMatcher {

    private static final double EPS = 1e-7;
    private static final double TINY_THRESHOLD = 3e-7;

    private VoxelShapeCubeMatcher() {
    }

    /**
     * Evaluates {@code Shapes.joinIsNotEmpty(shapeA, shapeB, predicate)} when both shapes
     * represent single solid axis-aligned cuboids (1x1x1 voxel cell or simple {@code CubeVoxelShape}).
     *
     * @return {@code 1} if {@code true}, {@code 0} if {@code false}, or {@code -1} to fall back to vanilla.
     */
    public static int cuboidMatchesAnywhere(VoxelShape shapeA, VoxelShape shapeB, BooleanOp predicate) {
        if (shapeA == null || shapeB == null || predicate == null) {
            return -1;
        }
        if (shapeA.isEmpty() || shapeB.isEmpty()) {
            return -1;
        }

        boolean aSingle = isSingleFullCuboid(shapeA);
        boolean bSingle = isSingleFullCuboid(shapeB);
        if (!aSingle || !bSingle) {
            return -1;
        }

        double aMinX = shapeA.min(Direction.Axis.X);
        double aMinY = shapeA.min(Direction.Axis.Y);
        double aMinZ = shapeA.min(Direction.Axis.Z);
        double aMaxX = shapeA.max(Direction.Axis.X);
        double aMaxY = shapeA.max(Direction.Axis.Y);
        double aMaxZ = shapeA.max(Direction.Axis.Z);

        double bMinX = shapeB.min(Direction.Axis.X);
        double bMinY = shapeB.min(Direction.Axis.Y);
        double bMinZ = shapeB.min(Direction.Axis.Z);
        double bMaxX = shapeB.max(Direction.Axis.X);
        double bMaxY = shapeB.max(Direction.Axis.Y);
        double bMaxZ = shapeB.max(Direction.Axis.Z);

        if (isTiny(aMinX, aMaxX, aMinY, aMaxY, aMinZ, aMaxZ)
                || isTiny(bMinX, bMaxX, bMinY, bMaxY, bMinZ, bMaxZ)) {
            return -1;
        }

        boolean acceptAnd = predicate.apply(true, true);
        boolean acceptA = predicate.apply(true, false);
        boolean acceptB = predicate.apply(false, true);

        if (acceptAnd && intersects(aMinX, aMinY, aMinZ, aMaxX, aMaxY, aMaxZ,
                bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ)) {
            return 1;
        }
        if (acceptA && exceeds(aMinX, aMinY, aMinZ, aMaxX, aMaxY, aMaxZ,
                bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ)) {
            return 1;
        }
        if (acceptB && exceeds(bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ,
                aMinX, aMinY, aMinZ, aMaxX, aMaxY, aMaxZ)) {
            return 1;
        }
        return 0;
    }

    /**
     * Checks whether a {@link VoxelShape} is a single contiguous full cuboid without allocating.
     */
    private static boolean isSingleFullCuboid(VoxelShape shape) {
        return (shape instanceof LithiumVoxelShapeAccessor acc) && acc.lithium$isSingleFullCuboid();
    }

    /**
     * Overload for direct AABB pair testing (used by JingZero physics/tests and fast callers).
     */
    public static int cuboidBoundsMatch(
            double aMinX, double aMinY, double aMinZ, double aMaxX, double aMaxY, double aMaxZ,
            double bMinX, double bMinY, double bMinZ, double bMaxX, double bMaxY, double bMaxZ,
            boolean acceptAnd, boolean acceptA, boolean acceptB) {
        if (isTiny(aMinX, aMaxX, aMinY, aMaxY, aMinZ, aMaxZ)
                || isTiny(bMinX, bMaxX, bMinY, bMaxY, bMinZ, bMaxZ)) {
            return -1;
        }
        if (acceptAnd && intersects(aMinX, aMinY, aMinZ, aMaxX, aMaxY, aMaxZ,
                bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ)) {
            return 1;
        }
        if (acceptA && exceeds(aMinX, aMinY, aMinZ, aMaxX, aMaxY, aMaxZ,
                bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ)) {
            return 1;
        }
        if (acceptB && exceeds(bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ,
                aMinX, aMinY, aMinZ, aMaxX, aMaxY, aMaxZ)) {
            return 1;
        }
        return 0;
    }

    private static boolean isTiny(double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
        return minX > maxX - TINY_THRESHOLD
                || minY > maxY - TINY_THRESHOLD
                || minZ > maxZ - TINY_THRESHOLD;
    }

    private static boolean intersects(
            double aMinX, double aMinY, double aMinZ, double aMaxX, double aMaxY, double aMaxZ,
            double bMinX, double bMinY, double bMinZ, double bMaxX, double bMaxY, double bMaxZ) {
        return aMinX < bMaxX - EPS && bMinX < aMaxX - EPS
                && aMinY < bMaxY - EPS && bMinY < aMaxY - EPS
                && aMinZ < bMaxZ - EPS && bMinZ < aMaxZ - EPS;
    }

    private static boolean exceeds(
            double aMinX, double aMinY, double aMinZ, double aMaxX, double aMaxY, double aMaxZ,
            double bMinX, double bMinY, double bMinZ, double bMaxX, double bMaxY, double bMaxZ) {
        return aMinX < bMinX - EPS || bMaxX < aMaxX - EPS
                || aMinY < bMinY - EPS || bMaxY < aMaxY - EPS
                || aMinZ < bMinZ - EPS || bMaxZ < aMaxZ - EPS;
    }
}
