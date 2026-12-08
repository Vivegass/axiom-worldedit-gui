package dev.axiomwegui.mixin;

import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.journal.SpreadTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reports server-verified block changes (scheduled fluid/gravity ticks spreading after a
 * WorldEdit edit) to {@link SpreadTracker}, so the spread becomes part of the pushed history
 * entry. Both injections are gated on an active tracking session, keeping idle packets free.
 * axiom-utilities hooks the same method for its own entries with its own capture slot; the two
 * never share state and each writes only into its own entry's buffers.
 */
@Mixin(value = ClientLevel.class, remap = false)
public abstract class ClientLevelMixin {
    @Inject(method = "setServerVerifiedBlockState", at = @At("HEAD"), require = 0, remap = false)
    private void axiomwegui$captureOldState(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        try {
            if (SpreadTracker.hasActiveSession()) {
                SpreadTracker.captureOldState(pos, ((ClientLevel) (Object) this).getBlockState(pos));
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }

    @Inject(method = "setServerVerifiedBlockState", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$afterServerVerified(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        try {
            BlockState oldState = SpreadTracker.consumeCaptured(pos);
            if (oldState == null) {
                return;
            }
            ClientLevel level = (ClientLevel) (Object) this;
            BlockState current = level.getBlockState(pos);
            if (current != state || current == oldState) {
                // Not applied (prediction verified / outside the world) or a no-op update.
                return;
            }
            SpreadTracker.onServerBlockUpdate(level, pos, oldState, state);
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }
}
