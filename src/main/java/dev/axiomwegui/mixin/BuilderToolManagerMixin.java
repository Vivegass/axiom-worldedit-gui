package dev.axiomwegui.mixin;

import com.moulberry.axiom.buildertools.BuilderToolManager;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.selection.SelectionSync;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Switching the selected builder tool carries the selection over to the new tool
 * ({@code setToolSlotSelected} saves the old restore and applies it to the new one); mark the
 * hotbar selection dirty so the tick sync re-reads it from the newly active tool. The signature
 * {@code setToolSlotSelected(int)} is identical in Axiom 6.1.5 and 6.2.0 (unlike
 * {@code setToolSlotActive}, which gained a parameter in 6.2.0 and is therefore not hooked).
 */
@Mixin(value = BuilderToolManager.class, remap = false)
public abstract class BuilderToolManagerMixin {
    @Inject(method = "setToolSlotSelected", at = @At("TAIL"), require = 0, remap = false)
    private static void axiomwegui$toolSwitched(int index, CallbackInfo ci) {
        try {
            MixinPlugin.mark("commands");
            SelectionSync.markHotbarDirty();
        } catch (Throwable t) {
            MixinPlugin.degrade("commands", t);
        }
    }
}
