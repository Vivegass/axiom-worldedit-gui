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
 * Hooks into the player's WorldEdit session: edits go to the shared (Axiom) undo history, a brush
 * set up by the addon's brush tool is kept by the addon instead of being bound to the item in hand, and a
 * non-brush tool set up by the addon's click tool is kept by the addon the same way.
 *
 * <p>Brush capture: WorldEdit 7.3 (MC 1.21.1) builds brushes through {@code LocalSession.forceBrush},
 * which is intercepted before it binds anything. WorldEdit 7.2.15 (MC 1.20.1) has no such method —
 * there the brush binds itself to the addon's dummy hand item through {@code getBrushTool} ->
 * {@code setTool}, and {@code BrushBackend.Capture} picks it up from the session once the command has
 * configured it (see {@code restoreHand}); no injection cancels the binding itself.</p>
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

    /**
     * WorldEdit 7.3+: the brush command hands the brush over right before it is bound to an item;
     * while a capture runs, the addon keeps it instead. The {@code new BrushTool(brush, permission)}
     * constructor is also a 7.3 addition. This is the ONLY brush capture on 1.21.1-26.3 (verified
     * in-game on 26.3 in WorldEdit Tools 0.3.0): the returned tool is the very instance the command
     * then configures with setFill/setSize.
     */
    //? if >=1.21.1 {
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
    //?}

    /**
     * While a {@code /tool} command started by the addon runs, the tool it constructs goes to
     * {@link ClickToolBackend} instead of being bound to the item in hand. Cancelling the binding also
     * skips WorldEdit's check that the item is not a block, which the addon's editor tool does not need.
     *
     * <p>Brushes never come through here: on 1.21.1+ the {@code forceBrush} hook above captures before
     * {@code forceBrush}'s own {@code setTool} call can run, and on 1.20.1 (WorldEdit 7.2.15) the brush
     * binds itself to the addon's dummy item through {@code getBrushTool} -> {@code setTool} and is
     * captured from the session afterwards (see {@code BrushBackend.Capture}) — cancelling here would
     * break exactly that binding.</p>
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
