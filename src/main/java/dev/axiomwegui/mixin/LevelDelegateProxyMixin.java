package dev.axiomwegui.mixin;

import java.lang.reflect.Method;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import dev.axiomwegui.MixinPlugin;

/**
 * WorldEdit grows trees and features in a stand-in level that records every block into the edit, so the
 * edit can be undone. It only catches {@code setBlock}, though; features that call
 * {@code setBlockAndUpdate} (the logs of fallen trees, for one) wrote straight into the world, and undo left
 * them behind. This sends those calls into the edit as well.
 *
 * <p>The stand-in level's InvocationHandler is WorldEdit's own internal class:
 * {@code fabric.internal.FabricServerLevelDelegateProxy} from WorldEdit 7.3.8, renamed
 * {@code coremc.internal.CoreMcServerLevelDelegateProxy} in 7.4.3 (MC 26.1). WorldEdit 7.2.15
 * (MC 1.20.1) has no such class: there the annotation addresses the class by name, the absent
 * target makes Mixin skip the mixin, and {@code journal.proxy} degrades while the rest of the
 * journal keeps working. Below 26.1 {@code remap = true} bakes the intermediary types of the
 * shadow descriptor into the built class.</p>
 *
 * <p>On failure (a drifted {@code invoke} signature, a throwing shadow) the injection falls through to the
 * original call, which loses undo for those blocks but never crashes the game.</p>
 */
//? if >=26.1 {
@Mixin(value = com.sk89q.worldedit.coremc.internal.CoreMcServerLevelDelegateProxy.class, remap = false)
//?} else {
//@Mixin(targets = "com.sk89q.worldedit.fabric.internal.FabricServerLevelDelegateProxy", remap = true)
//?}
public abstract class LevelDelegateProxyMixin {
    @Shadow
    private boolean setBlock(BlockPos blockPos, BlockState blockState) {
        throw new AssertionError();
    }

    //? if >=26.1 {
    @Inject(method = "invoke", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    //?} else {
    //@Inject(method = "invoke", at = @At("HEAD"), cancellable = true, require = 0)
    //?}
    private void axiomwegui$recordSetBlockAndUpdate(Object proxy, Method method, Object[] args,
                                                    CallbackInfoReturnable<Object> cir) {
        MixinPlugin.mark("journal.proxy");
        try {
            if (method.getName().equals("setBlockAndUpdate") && args != null && args.length == 2
                && args[0] instanceof BlockPos pos && args[1] instanceof BlockState state) {
                cir.setReturnValue(setBlock(pos, state));
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("journal.proxy", t);
        }
    }
}
