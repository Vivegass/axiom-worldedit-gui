package dev.axiomwegui.mixin;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.LocalConfiguration;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.MaxChangedBlocksException;
import com.sk89q.worldedit.command.tool.BlockTool;
import com.sk89q.worldedit.command.tool.SinglePickaxe;
import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.extension.platform.Platform;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.util.formatting.text.TranslatableComponent;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockType;
import com.sk89q.worldedit.world.block.BlockTypes;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.journal.Journal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * WorldEdit 7.4.6's {@code SinglePickaxe.actPrimary} (bytecode-verified with {@code javap -c}) runs
 * the break through a real edit session — {@code BlockTool.createEditSession} (which calls
 * {@code LocalSession.createEditSession}) + {@code SurvivalModeExtent.setToolUse(superPickaxeDrop)} +
 * {@code EditSession.setBlock(pos, air)}, wrapped in try-with-resources — but, unlike
 * {@code AreaPickaxe}/{@code RecursivePickaxe}/{@code StackTool}/{@code TreePlanter}, it never calls
 * {@code LocalSession.remember}. The edit therefore reached no history at all.
 *
 * <p>This mixin takes the method over at HEAD (cancellable) and performs the same break with the
 * bytecode-verified semantics — bedrock check, survival extent, the max-changes error message — and
 * then hands the session to {@code session.remember}, which routes it through the shared journal
 * ({@code Journal.tryRecord}) like every other edit. One broken block produces exactly one history
 * entry, undoable with Ctrl+Z (editor tool) and {@code //undo} is left untouched. If the replacement
 * itself degrades, the original body runs and the TAIL fallback below still remembers the session it
 * built.</p>
 */
@Mixin(value = SinglePickaxe.class, remap = false)
public abstract class SinglePickaxeMixin {
    @Inject(method = "actPrimary", at = @At("HEAD"), require = 0, cancellable = true, remap = false)
    private void axiomwegui$breakWithRemember(Platform platform, LocalConfiguration config, Player player,
                                              LocalSession session, com.sk89q.worldedit.util.Location location,
                                              com.sk89q.worldedit.util.Direction direction,
                                              CallbackInfoReturnable<Boolean> cir) {
        // Forget sessions created before this call: when the replacement below degrades, the TAIL
        // fallback must not pick up an unrelated session created earlier on this thread.
        Journal.takeLastCreated();
        try {
            MixinPlugin.mark("journal");
            // WorldEdit 7.3.11+ (MC 1.21.4) has BlockTool.requireWorld/createEditSession helpers;
            // older versions mirror WE's own SinglePickaxe bytecode: cast the location's extent to
            // the world and build the session through LocalSession.createEditSession(Actor).
            //? if >=1.21.4 {
            World world = BlockTool.requireWorld(location);
            //?} else {
            //World world = (World) location.getExtent();
            //?}
            BlockVector3 pos = location.toVector().toBlockPoint();
            BlockType type = world.getBlock(pos).getBlockType();
            if (type == BlockTypes.BEDROCK && !player.canDestroyBedrock()) {
                cir.setReturnValue(false);
                return;
            }
            //? if >=1.21.4 {
            EditSession edit = BlockTool.createEditSession(player, session, location);
            //?} else {
            //EditSession edit = session.createEditSession(player);
            //?}
            try {
                edit.getSurvivalExtent().setToolUse(config.superPickaxeDrop);
                edit.setBlock(pos, BlockTypes.AIR.getDefaultState());
                // Flush first: the change set is filled by the flush (reorder/batching extents sit
                // below it), and the journal reads the session when remember runs. Without this the
                // session can still look empty here and the break would be missing from Ctrl+Z.
                edit.flushSession();
                // WorldEdit forgets the single pickaxe's session (bytecode: no remember call); the
                // journal records it — into the merged stroke entry for the editor tool, into its
                // own entry for the vanilla held pickaxe.
                session.remember(edit);
            } catch (MaxChangedBlocksException e) {
                player.printError(TranslatableComponent.of("worldedit.tool.max-block-changes"));
            } finally {
                edit.close();
            }
            cir.setReturnValue(true);
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
            // Fall through to the original body; the TAIL fallback below still remembers its session.
        }
    }

    @Inject(method = "actPrimary", at = @At("TAIL"), require = 0, remap = false)
    private void axiomwegui$rememberSingle(Platform platform, LocalConfiguration config, Player player,
                                           LocalSession session, com.sk89q.worldedit.util.Location location,
                                           com.sk89q.worldedit.util.Direction direction,
                                           CallbackInfoReturnable<Boolean> cir) {
        try {
            MixinPlugin.mark("journal");
            EditSession created = Journal.takeLastCreated();
            if (created != null && !Journal.wasRemembered(created)) {
                try {
                    if (created.size() > 0) {
                        session.remember(created);
                    }
                } catch (Throwable t) {
                    AxiomWorldEditGui.LOGGER.warn("Could not remember the single-pickaxe edit", t);
                }
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("journal", t);
        }
    }
}
