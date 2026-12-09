package dev.axiomwegui.mixin;

import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.journal.WorldCapture;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Reports direct chunk-section writes ({@code OreFeature} via {@code BulkSectionAccess}, MC 26.3
 * bytecode) to {@link WorldCapture} while a capture runs: the five-argument {@code setBlockState}
 * returns the previous state, and the written section's {@code SectionPos} comes from the anchor
 * {@code BulkSectionAccessMixin} recorded when the access handed the section out. Idle calls pay one
 * volatile read.
 */
// The vanilla class is obfuscated on 1.20.1-1.21.11: there the mixin must be remapped by Loom
// (default `remap = true`, the names are baked into the built class), while the unobfuscated
// 26.x builds must not remap anything.
//? if >=26.1
@Mixin(value = LevelChunkSection.class, remap = false)
//? else
//@Mixin(LevelChunkSection.class)
public abstract class LevelChunkSectionMixin {
    //? if >=26.1 {
    @Inject(method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;",
        at = @At("TAIL"), require = 0, remap = false)
    //?} else {
    //@Inject(method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;",
    //    at = @At("TAIL"), require = 0)
    //?}
    private void axiomwegui$capture(int x, int y, int z, BlockState state, boolean locked,
                                    CallbackInfoReturnable<BlockState> cir) {
        if (!WorldCapture.isActive()) {
            return;
        }
        MixinPlugin.mark("journal");
        try {
            WorldCapture.afterSectionWrite((LevelChunkSection) (Object) this, x, y, z, cir.getReturnValue(), state);
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }
}
