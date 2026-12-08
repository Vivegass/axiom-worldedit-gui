package dev.axiomwegui.mixin;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.command.tool.BrushTool;
import com.sk89q.worldedit.command.tool.brush.Brush;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.world.item.ItemType;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.brush.BrushBackend;
import dev.axiomwegui.journal.Journal;
import dev.axiomwegui.tool.ClickToolBackend;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Three hooks into the player's WorldEdit session: edits go to the shared (Axiom) undo history, a brush
 * set up by the addon's brush tool is kept by the addon instead of being bound to the item in hand, and a
 * non-brush tool set up by the addon's click tool is kept by the addon the same way.
 */
@Mixin(value = LocalSession.class, remap = false)
public abstract class LocalSessionMixin {
    @Inject(method = "remember", at = @At("HEAD"), require = 0, cancellable = true, remap = false)
    private void axiomwegui$journal(EditSession editSession, CallbackInfo ci) {
        MixinPlugin.mark("journal");
        try {
            Journal.noteRemembered(editSession);
            if (Journal.tryRecord(editSession)) {
                ci.cancel();
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }

    /**
     * Tracks the newest session this thread built, so {@link SinglePickaxeMixin} can tell whether
     * the single pickaxe's session was ever remembered (WorldEdit 7.4.6 forgets it).
     */
    @Inject(method = "createEditSession", at = @At("RETURN"), require = 0, remap = false)
    private void axiomwegui$noteCreated(Actor actor, CallbackInfoReturnable<EditSession> cir) {
        try {
            MixinPlugin.mark("journal");
            Journal.noteCreated(cir.getReturnValue());
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }

    @Inject(method = "forceBrush", at = @At("HEAD"), require = 0, cancellable = true, remap = false)
    private void axiomwegui$captureBrush(ItemType item, Brush brush, String permission,
                                         CallbackInfoReturnable<BrushTool> cir) {
        MixinPlugin.mark("brush");
        try {
            if (BrushBackend.isCapturing()) {
                BrushTool tool = new BrushTool(brush, permission);
                BrushBackend.captured(tool);
                cir.setReturnValue(tool);
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("brush", t);
        }
    }

    /**
     * While a {@code /tool} command started by the addon runs, the tool it constructs goes to
     * {@link ClickToolBackend} instead of being bound to the item in hand. Cancelling the binding also
     * skips WorldEdit's check that the item is not a block, which the addon's editor tool does not need.
     */
    @Inject(method = "setTool", at = @At("HEAD"), require = 0, cancellable = true, remap = false)
    private void axiomwegui$captureTool(ItemType item, com.sk89q.worldedit.command.tool.Tool tool, CallbackInfo ci) {
        MixinPlugin.mark("clicktools");
        try {
            if (ClickToolBackend.isCapturing()) {
                ClickToolBackend.captured(tool);
                ci.cancel();
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("clicktools", t);
        }
    }
}
