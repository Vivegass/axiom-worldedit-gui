package dev.axiomwegui.we;

import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.block.BlockState;
import net.minecraft.nbt.CompoundTag;

/**
 * The only place that touches WorldEdit's block NBT representations. WorldEdit 7.3 (MC 1.21.1)
 * switched block NBT from {@code com.sk89q.jnbt.CompoundTag} ({@code BaseBlock.getNbtData()}) to
 * linbus {@code org.enginehub.linbus.tree.LinCompoundTag} behind
 * {@code LazyReference<LinCompoundTag>} ({@code BaseBlock.getNbtReference()}), and its converter
 * class moved from {@code fabric.internal.NBTConverter} to {@code coremc.internal.NBTConverter}
 * in 7.4.3. The package/class names stay inside the inactive branches here, so the 1.20.1 build
 * never sees {@code LinCompoundTag} (its WorldEdit has no bundled linbus).
 */
public final class WeNbt {
    private WeNbt() {
    }

    /**
     * A base block of {@code state} carrying {@code nbt} (a vanilla compound tag), as a null-safe
     * immutable holder.
     */
    public static BaseBlock withNbt(BlockState state, CompoundTag nbt) {
        //? if >=26.1 {
        return state.toBaseBlock(com.sk89q.worldedit.util.concurrency.LazyReference.from(
            () -> com.sk89q.worldedit.coremc.internal.NBTConverter.fromNative(nbt)));
        //?} else if >=1.21.1 {
        //return state.toBaseBlock(com.sk89q.worldedit.util.concurrency.LazyReference.from(
        //    () -> com.sk89q.worldedit.fabric.internal.NBTConverter.fromNative(nbt)));
        //?} else {
        //return state.toBaseBlock(com.sk89q.worldedit.fabric.internal.NBTConverter.fromNative(nbt));
        //?}
    }

    /** The vanilla compound tag of {@code block}'s block entity data, or null when it has none. */
    public static CompoundTag nbtOf(BaseBlock block) {
        //? if >=26.1 {
        com.sk89q.worldedit.util.concurrency.LazyReference<org.enginehub.linbus.tree.LinCompoundTag> ref =
            block.getNbtReference();
        if (ref == null) {
            return null;
        }
        org.enginehub.linbus.tree.LinCompoundTag value = ref.getValue();
        return value == null ? null : com.sk89q.worldedit.coremc.internal.NBTConverter.toNative(value);
        //?} else if >=1.21.1 {
        //com.sk89q.worldedit.util.concurrency.LazyReference<org.enginehub.linbus.tree.LinCompoundTag> ref =
        //    block.getNbtReference();
        //if (ref == null) {
        //    return null;
        //}
        //org.enginehub.linbus.tree.LinCompoundTag value = ref.getValue();
        //return value == null ? null : com.sk89q.worldedit.fabric.internal.NBTConverter.toNative(value);
        //?} else {
        //com.sk89q.jnbt.CompoundTag data = block.getNbtData();
        //return data == null || data.getValue().isEmpty() ? null
        //    : com.sk89q.worldedit.fabric.internal.NBTConverter.toNative(data);
        //?}
    }
}
