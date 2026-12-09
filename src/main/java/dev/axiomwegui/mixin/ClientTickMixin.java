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
// The vanilla class is obfuscated on 1.20.1-1.21.11: there the mixin must be remapped by Loom
// (default `remap = true`, the names are baked into the built class), while the unobfuscated
// 26.x builds must not remap anything.
//? if >=26.1
@Mixin(value = Minecraft.class, remap = false)
//? else
//@Mixin(Minecraft.class)
public abstract class ClientTickMixin {
    //? if >=26.1
    @Inject(method = "tick", at = @At("TAIL"), require = 0, remap = false)
    //? else
    //@Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void axiomwegui$tickHotbarSync(CallbackInfo ci) {
        try {
            MixinPlugin.mark("commands");
            SelectionSync.tickHotbarSync();
        } catch (Throwable t) {
            MixinPlugin.degrade("commands", t);
        }
    }
}
