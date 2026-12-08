package dev.axiomwegui.mixin;

import com.moulberry.axiom.buildertools.BuilderToolSelectionState;
import com.moulberry.axiom.buildertools.EraseBuilderTool;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.selection.SelectionSync;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The Erase builder tool is the one builder tool that keeps its own pos1/pos2 fields instead of a
 * {@code BuilderToolSelectionState}; mark the hotbar selection dirty on its mutations the same way.
 */
@Mixin(value = EraseBuilderTool.class, remap = false)
public abstract class EraseBuilderToolMixin {
    private void axiomwegui$dirty() {
        MixinPlugin.mark("commands");
        SelectionSync.markHotbarDirty();
    }

    @Inject(method = "setPos1", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$setPos1(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "setPos2", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$setPos2(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "leftClick", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$leftClick(HitResult hit, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "rightClick", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$rightClick(HitResult hit, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "middleClick", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$middleClick(HitResult hit, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "reset", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$reset(boolean inDimension, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }

    @Inject(method = "applySelectionRestore", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$applySelectionRestore(BuilderToolSelectionState.Restore restore, CallbackInfo ci) {
        try { axiomwegui$dirty(); } catch (Throwable t) { MixinPlugin.degrade("commands", t); }
    }
}
