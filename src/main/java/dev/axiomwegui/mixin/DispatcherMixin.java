package dev.axiomwegui.mixin;

import com.moulberry.axiom.world_modification.Dispatcher;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.journal.SpreadTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Runs the spread tracker's per-tick housekeeping at the tail of Axiom's {@code Dispatcher.tick}
 * (one session drop check per tick). axiom-utilities hooks the same tick for its own tracker; the
 * two handlers are independent.
 */
@Mixin(value = Dispatcher.class, remap = false)
public abstract class DispatcherMixin {
    @Inject(method = "tick", at = @At("TAIL"), require = 0, remap = false)
    private static void axiomwegui$onTick(CallbackInfo ci) {
        try {
            MixinPlugin.mark("journal");
            SpreadTracker.onClientTick();
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }
}
