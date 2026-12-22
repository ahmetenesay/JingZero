package net.caffeinemc.lithium.mixin.alloc.nbt;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.Map;

/**
 * Replaces {@link java.util.HashMap} with FastUtil {@link Object2ObjectOpenHashMap} inside
 * {@link CompoundTag#copy()} to cut NBT heap overhead and speed up tag iteration.
 * Adapted from CaffeineMC Lithium ({@code alloc/nbt}, LGPLv3) for MC 1.20.1 / JingZero.
 */
@Mixin(value = CompoundTag.class, remap = false)
public abstract class CompoundTagMixin {

    @Shadow(aliases = {"f_128329_"})
    @Final
    private Map<String, Tag> tags;

    @Invoker("<init>")
    private static CompoundTag lithium$construct(Map<String, Tag> tags) {
        throw new AssertionError();
    }

    /**
     * @author Lithium / JingZero
     * @reason Use FastUtil Object2ObjectOpenHashMap with exact initial capacity in CompoundTag.copy()
     */
    @Overwrite(aliases = {"m_6426_"})
    public CompoundTag copy() {
        int size = this.tags.size();
        Object2ObjectOpenHashMap<String, Tag> newTags = new Object2ObjectOpenHashMap<>(size);
        this.tags.forEach((key, tag) -> newTags.put(key, tag.copy()));
        return lithium$construct(newTags);
    }
}
