package dev.axiomwegui.mixin;

import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.coremc.internal.CoreMcWorld;
import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.event.platform.CommandEvent;
import com.sk89q.worldedit.extension.platform.PlatformCommandManager;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.journal.Journal;
import dev.axiomwegui.journal.WorldCapture;
import dev.axiomwegui.selection.SelectionSync;
import dev.axiomwegui.we.AsyncOutput;
import dev.axiomwegui.we.CommandContext;
import dev.axiomwegui.we.Singleplayer;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Wraps every WorldEdit command of the local player, typed in chat or sent by the addon:
 * the Axiom selection goes in before it, and a changed WorldEdit selection comes back after it.
 *
 * <p>While a command runs, {@code WorldCapture} records every block the command changes outside its
 * edit session — {@code //feature} ({@code ore_*}) and {@code //structure} generation writes straight
 * into chunk sections (MC 26.3 bytecode, see {@code LevelChunkSectionMixin}), so the edit session sees
 * none of it. When the command ends, capture content the command's {@code remember} did not already
 * fold in becomes its own Axiom history entry (see {@code Journal.tryRecord}); the client update
 * packets for those positions go out when the capture closes ({@code WorldCapture.end}).</p>
 */
@Mixin(value = PlatformCommandManager.class, remap = false)
public abstract class PlatformCommandManagerMixin {
    @Inject(method = "handleCommand", at = @At("HEAD"), require = 0, remap = false)
    private void axiomwegui$before(CommandEvent event, CallbackInfo ci) {
        MixinPlugin.mark("commands");
        try {
            boolean fromAddon = CommandContext.isNextFromAddon();
            CommandContext.markNextFromAddon(false);
            CommandContext ctx = CommandContext.begin(event.getArguments(), fromAddon);
            if (!fromAddon && Singleplayer.isLocal(event.getActor())) {
                AsyncOutput.clear();
            }
            try {
                if (Singleplayer.isLocal(event.getActor()) && event.getActor() instanceof Player player) {
                    LocalSession session = WorldEdit.getInstance().getSessionManager().get(player);
                    SelectionSync.beforeCommand(session, player.getWorld(), ctx);
                    // Capture the command's world writes that bypass its edit session.
                    if (player.getWorld() instanceof CoreMcWorld world) {
                        WorldCapture.begin(world.getWorld());
                    }
                }
            } catch (RuntimeException e) {
                AxiomWorldEditGui.LOGGER.warn("Could not give the Axiom selection to WorldEdit", e);
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("commands", t);
        }
    }

    @Inject(method = "handleCommand", at = @At("RETURN"), require = 0, remap = false)
    private void axiomwegui$after(CommandEvent event, CallbackInfo ci) {
        MixinPlugin.mark("commands");
        try {
            CommandContext ctx = CommandContext.current();
            if (Singleplayer.isLocal(event.getActor()) && event.getActor() instanceof Player player) {
                // Leftover capture content: blocks the command changed after (or entirely outside) the
                // remember of its edit session. Feature/structure generation lands here when the
                // command's session itself recorded nothing to remember.
                ServerLevel level = player.getWorld() instanceof CoreMcWorld world ? world.getWorld() : null;
                Long2ObjectLinkedOpenHashMap<BlockState> leftover = WorldCapture.end();
                if (level != null && leftover != null && !leftover.isEmpty() && !WorldCapture.wasConsumed()) {
                    try {
                        Journal.pushCapturedOnly(ctx, level, leftover);
                    } catch (Throwable t) {
                        AxiomWorldEditGui.LOGGER.warn("Could not journal the blocks a command generated outside WorldEdit", t);
                    }
                }
                if (ctx != null && ctx.selectionBefore != null) {
                    LocalSession session = WorldEdit.getInstance().getSessionManager().get(player);
                    SelectionSync.afterCommand(session, player.getWorld(), ctx);
                }
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("commands", t);
        } finally {
            // A capture may still be open when the actor is not the local player or begin() failed.
            WorldCapture.end();
            CommandContext.end();
        }
    }
}
