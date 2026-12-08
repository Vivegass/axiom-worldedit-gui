package dev.axiomwegui.mixin;

import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.selection.SelectionSync;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Runs the creative-hotbar ↔ WorldEdit selection sync once per client tick, whether or not the
 * Axiom editor is open. Idle ticks cost one dirty-flag read inside {@link SelectionSync}.
 */
@Mixin(value = Minecraft.class, remap = false)
public abstract class ClientTickMixin {
    @Inject(method = "tick", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$tickHotbarSync(CallbackInfo ci) {
        try {
            MixinPlugin.mark("commands");
            SelectionSync.tickHotbarSync();
        } catch (Throwable t) {
            MixinPlugin.degrade("commands", t);
        }
    }
}
