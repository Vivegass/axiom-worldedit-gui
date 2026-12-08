package dev.axiomwegui.mixin;

import com.moulberry.axiom.buildertools.BuilderToolSelectionState;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.selection.SelectionSync;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Marks the creative-hotbar selection dirty whenever a builder tool's selection state changes
 * (pos1/pos2 clicks, magic select, nudges, resets, restores). The per-tick sync in
 * {@link SelectionSync#tickHotbarSync()} then pushes the change into WorldEdit exactly once.
 * Every handler is a single flag write on the client thread.
 */
@Mixin(value = BuilderToolSelectionState.class, remap = false)
public abstract class BuilderToolSelectionStateMixin {
    private void axiomwegui$dirty() {
        MixinPlugin.mark("commands");
        SelectionSync.markHotbarDirty();
    }

    @Inject(method = "setPos1", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$setPos1(BlockPos pos, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "setPos2", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$setPos2(BlockPos pos, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "leftClick", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$leftClick(BlockHitResult hit, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "rightClick", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$rightClick(BlockHitResult hit, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "middleClick", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$middleClick(BlockHitResult hit, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "resetSelection", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$resetSelection(CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "nudge", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$nudge(int direction, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "restoreFrom", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$restoreFrom(BuilderToolSelectionState.Restore restore, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }
}
