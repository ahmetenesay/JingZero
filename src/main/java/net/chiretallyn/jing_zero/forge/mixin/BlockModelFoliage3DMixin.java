package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.terrain.Foliage3DMeshBuilder;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.client.renderer.block.model.BlockElementFace;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Locale;

/**
 * Upgrades 2D planar botanical block models into volumetric 3D geometry during Minecraft model baking:
 * <ul>
 *   <li>{@code block/cross} &amp; {@code block/tinted_cross} &rarr; 3D extruded cross slabs with front,
 *       back, and silhouette side walls ({@link Foliage3DMeshBuilder#buildThickCrossBlockElements}).</li>
 *   <li>{@code block/crop} &rarr; 3D extruded 4-quad crop slabs with front, back, and side walls
 *       ({@link Foliage3DMeshBuilder#buildThickCropBlockElements}).</li>
 *   <li>{@code block/leaves} (and non-tinted {@code *_leaves} cube_all models such as cherry/azalea)
 *       &rarr; hollow 16&times;16&times;16 thick-walled leaf cubes with 2/16 inward wall thickness
 *       and inward cutout rim walls ({@link Foliage3DMeshBuilder#buildHollowThickLeavesBlockElements}).</li>
 * </ul>
 * Automatically propagates 3D foliage geometry to Hybrid Meshlet G-Buffer, Sun Shadow Map, SWPT,
 * Rasterize, and item/held-block rendering!
 */
@Mixin(value = BlockModel.class, remap = false)
public abstract class BlockModelFoliage3DMixin {

    @Shadow(aliases = {"f_111418_"})
    public BlockModel parent;
    @Shadow(aliases = {"f_111419_"})
    protected ResourceLocation parentLocation;
    @Shadow(aliases = {"f_111422_"})
    private List<BlockElement> elements;
    @Unique
    private List<BlockElement> jz$thickFoliageCache;
    @Unique
    private boolean jz$buildingThickFoliage;

    @Unique
    private static int jz$extractFirstTintIndex(List<BlockElement> elements) {
        for (BlockElement el : elements) {
            if (el == null || el.faces == null) continue;
            for (BlockElementFace f : el.faces.values()) {
                if (f != null) {
                    return f.tintIndex;
                }
            }
        }
        return -1;
    }

    @Shadow(aliases = {"m_111477_", "hasTexture"})
    public abstract boolean hasTexture(String textureName);

    @Shadow(aliases = {"m_111480_", "getMaterial"})
    public abstract Material getMaterial(String name);

    @Inject(method = {"getElements", "m_111436_"}, at = @At("RETURN"), cancellable = true)
    private void jz$upgrade2DFoliageTo3D(CallbackInfoReturnable<List<BlockElement>> cir) {
        if (jz$buildingThickFoliage) {
            return;
        }
        if (jz$thickFoliageCache != null) {
            cir.setReturnValue(jz$thickFoliageCache);
            return;
        }
        List<BlockElement> original = cir.getReturnValue();
        if (original == null || original.isEmpty()) {
            return;
        }
        // Only transform concrete child models inheriting from a template (never the template itself)
        if (this.elements != null && !this.elements.isEmpty()) {
            return;
        }
        // Wait until resolveParents() has linked the parent chain
        if (this.parent == null) {
            return;
        }

        jz$buildingThickFoliage = true;
        try {
            int kind = jz$classifyParentTemplate(); // 1=cross, 2=crop, 3=leaves, 4=cube_all_check_leaves
            if (kind == 0) {
                return;
            }
            String texKey = switch (kind) {
                case 1 -> "cross";
                case 2 -> "crop";
                default -> "all";
            };
            if (!this.hasTexture(texKey)) {
                return;
            }
            Material mat = this.getMaterial(texKey);
            if (mat == null || mat.texture() == null) {
                return;
            }
            String texPath = mat.texture().getPath().toLowerCase(Locale.ROOT);
            if (texPath.isEmpty() || texPath.contains("missingno")) {
                return;
            }
            // Keep spider cobwebs wispy 2D threads rather than solid extruded botanical planks
            if (kind == 1 && (texPath.contains("cobweb") || texPath.endsWith("/web"))) {
                return;
            }
            // For cube_all models, only upgrade actual leaf blocks (cherry_leaves, azalea_leaves, etc.)
            if (kind == 4) {
                if (!texPath.contains("leaves")) {
                    return;
                }
                kind = 3;
            }

            int tintIndex = jz$extractFirstTintIndex(original);
            String texRef = "#" + texKey;
            List<BlockElement> built = switch (kind) {
                case 1 -> Foliage3DMeshBuilder.buildThickCrossBlockElements(texRef, texPath, tintIndex);
                case 2 -> Foliage3DMeshBuilder.buildThickCropBlockElements(texRef, texPath, tintIndex);
                case 3 -> Foliage3DMeshBuilder.buildHollowThickLeavesBlockElements(texRef, texPath, tintIndex);
                default -> null;
            };
            if (built != null && !built.isEmpty()) {
                jz$thickFoliageCache = built;
                cir.setReturnValue(built);
            }
        } catch (Throwable ignored) {
            // Never disrupt model baking if a modded resource pack uses non-standard texture refs
        } finally {
            jz$buildingThickFoliage = false;
        }
    }

    @Unique
    private int jz$classifyParentTemplate() {
        BlockModel cursor = (BlockModel) (Object) this;
        for (int depth = 0; depth < 12 && cursor != null; depth++) {
            ResourceLocation pLoc = cursor.getParentLocation();
            if (pLoc != null) {
                String path = pLoc.getPath().toLowerCase(Locale.ROOT);
                if (path.equals("block/cross")
                        || path.equals("block/tinted_cross")
                        || path.equals("block/cross_emissive")
                        || path.equals("block/tinted_cross_emissive")) {
                    return 1;
                }
                if (path.equals("block/crop")) {
                    return 2;
                }
                if (path.equals("block/leaves")) {
                    return 3;
                }
                if (path.equals("block/cube_all")) {
                    return 4;
                }
            }
            cursor = cursor.parent;
        }
        return 0;
    }
}
