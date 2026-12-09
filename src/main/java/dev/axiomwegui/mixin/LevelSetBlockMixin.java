package dev.axiomwegui.mixin;

import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.journal.WorldCapture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lets {@link WorldCapture} see block changes that bypass WorldEdit (the item brush). Runs for every
 * {@code setBlock} in the game, so the body stays as cheap as the self-gated {@code WorldCapture} call.
 */
// The vanilla class is obfuscated on 1.20.1-1.21.11: there the mixin must be remapped by Loom
// (default `remap = true`, the names are baked into the built class), while the unobfuscated
// 26.x builds must not remap anything.
//? if >=26.1
@Mixin(value = Level.class, remap = false)
//? else
//@Mixin(Level.class)
public abstract class LevelSetBlockMixin {
    //? if >=26.1 {
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At("HEAD"), require = 0, remap = false)
    //?} else {
    //@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
    //    at = @At("HEAD"), require = 0)
    //?}
    private void axiomwegui$capture(BlockPos pos, BlockState state, int flags, int recursionLeft,
                                    CallbackInfoReturnable<Boolean> cir) {
        MixinPlugin.mark("journal");
        try {
            WorldCapture.beforeSetBlock((Level) (Object) this, pos);
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }
}
