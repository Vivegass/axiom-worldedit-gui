package dev.axiomwegui.mixin;

import com.sk89q.worldedit.coremc.internal.CoreMcServerLevelDelegateProxy;
import dev.axiomwegui.MixinPlugin;
import java.lang.reflect.Method;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * WorldEdit grows trees and features in a stand-in level that records every block into the edit, so the
 * edit can be undone. It only catches {@code setBlock}, though; features that call
 * {@code setBlockAndUpdate} (the logs of fallen trees, for one) wrote straight into the world, and undo left
 * them behind. This sends those calls into the edit as well.
 *
 * <p>On failure (a drifted {@code invoke} signature, a throwing shadow) the injection falls through to the
 * original call, which loses undo for those blocks but never crashes the game.
 */
@Mixin(value = CoreMcServerLevelDelegateProxy.class, remap = false)
public abstract class LevelDelegateProxyMixin {
    @Shadow
    private boolean setBlock(BlockPos blockPos, BlockState blockState) {
        throw new AssertionError();
    }

    @Inject(method = "invoke", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void axiomwegui$recordSetBlockAndUpdate(Object proxy, Method method, Object[] args,
                                                    CallbackInfoReturnable<Object> cir) {
        MixinPlugin.mark("journal");
        try {
            if (method.getName().equals("setBlockAndUpdate") && args != null && args.length == 2
                && args[0] instanceof BlockPos pos && args[1] instanceof BlockState state) {
                cir.setReturnValue(setBlock(pos, state));
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }
}
