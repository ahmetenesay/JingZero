package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.math.MklWorldMath;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.Target;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * Accelerates multi-target A* heuristic evaluation in {@link PathFinder#getBestH(Node, Set)}
 * using Intel oneMKL FP32 VML 3D Euclidean distances ({@link MklWorldMath#computeDistances3DFloat}).
 */
@Mixin(value = PathFinder.class, remap = false)
public abstract class PathFinderMixin {

    @Inject(method = {"getBestH", "m_77444_"}, at = @At("HEAD"), cancellable = true)
    private void onGetBestH(Node node, Set<Target> targets, CallbackInfoReturnable<Float> cir) {
        int n = targets.size();
        if (n < 8) {
            return; // Single/small target set stays scalar with zero array packing overhead
        }
        Target[] arr = targets.toArray(new Target[0]);
        float[] tx = new float[n];
        float[] ty = new float[n];
        float[] tz = new float[n];
        float[] dists = new float[n];
        for (int i = 0; i < n; i++) {
            tx[i] = arr[i].x;
            ty[i] = arr[i].y;
            tz[i] = arr[i].z;
        }
        float best = MklWorldMath.computeDistances3DFloat(node.x, node.y, node.z, tx, ty, tz, dists, n);
        for (int i = 0; i < n; i++) {
            arr[i].updateBest(dists[i], node);
        }
        cir.setReturnValue(best);
    }
}
