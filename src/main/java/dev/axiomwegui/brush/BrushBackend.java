package dev.axiomwegui.brush;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.LocalConfiguration;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.MaxChangedBlocksException;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.command.tool.BrushTool;
import com.sk89q.worldedit.command.tool.Tool;
import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.blocks.BaseItemStack;
import com.sk89q.worldedit.extension.input.InputParseException;
import com.sk89q.worldedit.extension.input.ParserContext;
import com.sk89q.worldedit.function.mask.Mask;
import com.sk89q.worldedit.function.mask.MaskIntersection;
import com.sk89q.worldedit.history.change.BlockChange;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.util.HandSide;
import com.sk89q.worldedit.util.formatting.WorldEditText;
import com.sk89q.worldedit.world.item.ItemType;
import com.sk89q.worldedit.world.item.ItemTypes;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.Tr;
import dev.axiomwegui.compat.McInventory;
import dev.axiomwegui.compat.McItemName;
import dev.axiomwegui.journal.WorldCapture;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.List;
import dev.axiomwegui.we.CommandContext;
import dev.axiomwegui.we.DirectBackend;
import dev.axiomwegui.we.WePlatform;
import dev.axiomwegui.we.WeResult;
import dev.axiomwegui.we.WeWorlds;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * WorldEdit brushes for the Axiom brush tool. A brush is set up by running WorldEdit's own
 * {@code //brush ...} command; instead of binding it to the item in hand, the resulting brush is kept here
 * (see the {@code forceBrush} hook in LocalSessionMixin). Painting then calls the brush directly at the block
 * under the Axiom cursor. One stroke (mouse down to mouse up) is one WorldEdit edit, so it is one entry in
 * the undo history.
 */
public final class BrushBackend {
    /** Server thread: true while a //brush command from the addon runs, so forceBrush hands the brush to us. */
    private static final ThreadLocal<Boolean> CAPTURING = ThreadLocal.withInitial(() -> false);

    // Server thread only.
    private static BrushTool tool = null;
    /** Whether the //brush command now running produced a new brush (it may fail before that). */
    private static boolean capturedThisRun = false;
    /** The brush uses an item on the world (//brush apply|paint ... item): its changes are captured. */
    private static boolean usesItems = false;
    private static String toolDescription = null;
    private static EditSession stroke = null;
    private static LocalSession strokeSession = null;

    /** Client-visible summary of the configured brush, or null. */
    private static volatile String summary = null;

    private BrushBackend() {
    }

    public static boolean isCapturing() {
        return CAPTURING.get();
    }

    /** Called from the forceBrush hook on the server thread. */
    public static void captured(BrushTool brushTool) {
        tool = brushTool;
        capturedThisRun = true;
    }

    public static String summary() {
        return summary;
    }

    /**
     * Runs a //brush command and keeps the brush it builds. {@code maskInput} may be empty; otherwise only
     * blocks matching it are changed.
     */
    public static CompletableFuture<WeResult> configure(String commandLine, String maskInput) {
        UUID playerId = Minecraft.getInstance().player == null ? null : Minecraft.getInstance().player.getUUID();
        return DirectBackend.run(commandLine, new Capture(playerId, commandLine, maskInput));
    }

    /**
     * One {@code //brush} run. The two WorldEdit lines build brushes differently:
     *
     * <ul>
     *   <li>WorldEdit 7.3+ (MC 1.21.1-26.3): the command hands the brush over through
     *       {@code LocalSession.forceBrush}, which the {@code LocalSessionMixin} hook intercepts
     *       before anything binds — the hand is never touched. This is the exact path 0.3.0 ran
     *       in-game on 26.3.</li>
     *   <li>WorldEdit 7.2.15 (MC 1.20.1): the command reads the main-hand item and binds the brush
     *       to it ({@code getBrushTool} → {@code setTool}), so an empty hand (air) or a held block
     *       aborts the command with "Blocks can't be used". While the command runs the hand holds a
     *       free non-block tool item; {@code restoreHand} picks the configured brush up from the
     *       session ({@code session.getTool(dummyType)}), unbinds the dummy and puts the original
     *       stack back — it runs in {@code after}, which {@link DirectBackend} always reaches in a
     *       {@code finally}.</li>
     * </ul>
     */
    private static final class Capture implements DirectBackend.ServerHook {
        private final UUID uuid;
        private final String commandLine;
        private final String maskInput;
        private ItemStack previousHand = null;
        private ItemType dummyType = null;
        private boolean swapped = false;

        private Capture(UUID uuid, String commandLine, String maskInput) {
            this.uuid = uuid;
            this.commandLine = commandLine;
            this.maskInput = maskInput;
        }

        @Override
        public void before(Player actor, LocalSession session) {
            endStroke(session);
            capturedThisRun = false;
            CAPTURING.set(true);
            swapHand(session);
        }

        /**
         * 1.20.1 only: replaces the hand with a free tool item, whatever the player held — the dummy
         * is the only bind target, so the capture stays deterministic and the player's real item
         * never gets the brush.
         */
        private void swapHand(LocalSession session) {
            if (!WePlatform.brushBindsToItem()) {
                // forceBrush path: the hook captures before any binding, the hand stays as it is.
                return;
            }
            try {
                ServerPlayer player = serverPlayer();
                if (player == null) {
                    return;
                }
                Inventory inventory = player.getInventory();
                previousHand = McInventory.selected(inventory);
                ItemType type = freeToolType(session);
                McInventory.setSelected(inventory, new ItemStack(WePlatform.item(type)));
                dummyType = type;
                swapped = true;
                player.inventoryMenu.sendAllDataToRemote();
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.warn("Could not put a tool item into the hand for the brush command", t);
            }
        }

        /** The first pool item WorldEdit has no tool on; the wand items are never taken. */
        private static ItemType freeToolType(LocalSession session) {
            Set<String> reserved = new HashSet<>();
            reserved.add(normalizeId(WorldEdit.getInstance().getConfiguration().wandItem));
            reserved.add(normalizeId(WorldEdit.getInstance().getConfiguration().navigationWand));
            for (ItemType candidate : POOL) {
                if (!reserved.contains(candidate.getId()) && session.getTool(candidate) == null) {
                    return candidate;
                }
            }
            return ItemTypes.WOODEN_SHOVEL;
        }

        private ServerPlayer serverPlayer() {
            MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
            return server == null || uuid == null ? null : server.getPlayerList().getPlayer(uuid);
        }

        /**
         * Picks the brush the command bound to the dummy item up from the session (the command's own
         * setFill/setSize landed on that instance), removes the binding and puts the original item
         * back. 1.20.1 only — {@code swapped} is never true on the forceBrush path.
         */
        private void restoreHand(LocalSession session) {
            if (!swapped) {
                return;
            }
            swapped = false;
            try {
                if (dummyType != null) {
                    Tool bound = session.getTool(dummyType);
                    if (bound instanceof BrushTool brushTool) {
                        // The command bound and configured the brush on the dummy item: keep the
                        // instance, then remove the binding so the dummy stays clean.
                        BrushBackend.captured(brushTool);
                    }
                    session.setTool(dummyType, null);
                }
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.warn("Could not unbind the temporary brush item", t);
            }
            try {
                ServerPlayer player = serverPlayer();
                if (player != null) {
                    McInventory.setSelected(player.getInventory(), previousHand == null ? ItemStack.EMPTY : previousHand);
                    player.inventoryMenu.sendAllDataToRemote();
                }
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.warn("Could not give the main hand back after the brush command", t);
            } finally {
                previousHand = null;
                dummyType = null;
            }
        }

        @Override
        public void after(Player actor, LocalSession session, WeResult result) {
            CAPTURING.set(false);
            restoreHand(session);
            // WorldEdit's hint about unbinding a held item does not apply to the Axiom tool.
            result.lines().removeIf(l -> l.text().contains("unbind"));
            if (tool == null || !capturedThisRun) {
                // The command failed; the previous brush stays as it was.
                return;
            }
            toolDescription = commandLine;
            usesItems = List.of(commandLine.trim().split("\\s+")).contains("item");
            // Some brushes come with a mask of their own (extinguish only touches fire); the player's mask
            // narrows it further instead of replacing it.
            Mask own = tool.getMask();
            if (maskInput != null && !maskInput.isBlank()) {
                try {
                    Mask player = parseMask(actor, session, maskInput);
                    tool.setMask(own == null ? player : new MaskIntersection(own, player));
                } catch (InputParseException e) {
                    result.lines().add(new WeResult.Line(
                        Tr.t("brush.bad_mask", WorldEditText.reduceToText(e.getRichMessage(), actor.getLocale())), true));
                }
            }
            String text = commandLine + (maskInput == null || maskInput.isBlank() ? "" : "  mask " + maskInput);
            summary = text;
        }
    }

    /**
     * Parses a mask the way WorldEdit would read it in a command; throws {@link InputParseException}
     * with WorldEdit's message when the mask is bad.
     */
    private static Mask parseMask(Player actor, LocalSession session, String maskInput) throws InputParseException {
        ParserContext context = new ParserContext();
        context.setActor(actor);
        context.setWorld(actor.getWorld());
        context.setExtent(actor.getWorld());
        context.setSession(session);
        context.setRestricted(true);
        return WorldEdit.getInstance().getMaskFactory().parseFromInput(maskInput, context);
    }

    /** The tool items a brush can be given on, in the order they are tried. Server thread only. */
    private static final List<ItemType> POOL = List.of(
        ItemTypes.WOODEN_SHOVEL, ItemTypes.STONE_SHOVEL, ItemTypes.GOLDEN_SHOVEL,
        ItemTypes.IRON_SHOVEL, ItemTypes.DIAMOND_SHOVEL, ItemTypes.NETHERITE_SHOVEL,
        ItemTypes.FEATHER, ItemTypes.BLAZE_ROD, ItemTypes.STICK, ItemTypes.BONE,
        ItemTypes.FLINT, ItemTypes.BRUSH);

    /**
     * Gives the brush the {@code commandLine} builds to the player as an item: WorldEdit binds it to a
     * fresh non-block tool item and a named copy of that item goes into the inventory, so the brush works
     * outside the editor like any WorldEdit brush. Singleplayer only; runs without the {@code CAPTURING}
     * interception, so the Axiom brush tool keeps its own brush.
     *
     * <p>WorldEdit's {@code //brush} reads the item in the main hand, so the server side first puts the
     * target item there; its queued tasks run in order, which guarantees that the restore runs after the
     * command no matter what the command does.</p>
     *
     * @param maskInput optional mask, applied to the brush WorldEdit bound to the item type
     */
    public static CompletableFuture<WeResult> give(String commandLine, String maskInput) {
        String command = commandLine.trim();
        if (!command.startsWith("/")) {
            command = "/" + command;
        }
        String line = command;
        boolean hasMask = maskInput != null && !maskInput.isBlank();
        String body = command.startsWith("/brush ") ? command.substring("/brush ".length()) : command.substring(1);
        String name = Tr.t("brush.item_name", hasMask ? body + "  mask " + maskInput : body);
        CompletableFuture<WeResult> future = new CompletableFuture<>();
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            future.complete(new WeResult(command, new ArrayList<>(List.of(
                new WeResult.Line(Tr.t("status.multiplayer"), true))), WeResult.Journal.NONE, 0));
            return future;
        }
        Give give = new Give(mc.player.getUUID(), maskInput, name);
        server.execute(() -> {
            give.prepare(server);
            mc.execute(() -> {
                if (give.failure != null) {
                    future.complete(new WeResult(line, new ArrayList<>(List.of(
                        new WeResult.Line(give.failure, true))), WeResult.Journal.NONE, 0));
                    return;
                }
                DirectBackend.run(line).whenComplete((result, error) -> {
                    WeResult done = result != null ? result : new WeResult(line,
                        new ArrayList<>(List.of(new WeResult.Line(
                            error == null ? "no result" : error.toString(), true))),
                        WeResult.Journal.NONE, 0);
                    server.execute(() -> {
                        give.finish(server, done);
                        mc.execute(() -> future.complete(done));
                    });
                });
            });
        });
        return future;
    }

    /** Server-thread state of one "give the brush as an item" run; alive only for the run. */
    private static final class Give {
        private final UUID uuid;
        private final String maskInput;
        private final String name;
        /** Why the give did not happen; set on the server thread before or after the command. */
        private String failure = null;
        /** Set when an already used item had to be taken after all. */
        private String note = null;
        private ItemType type = null;
        private ItemStack stack = null;
        private ItemStack previousHand = null;
        private boolean handWasEmpty = true;
        /** The inventory slot the item is moved to after the command: 0-8 hotbar, 9-35 main inventory,
         * -1 when it stays in the main hand. */
        private int slot = -1;

        private Give(UUID uuid, String maskInput, String name) {
            this.uuid = uuid;
            this.maskInput = maskInput;
            this.name = name;
        }

        /** Picks the item type and puts its named stack into the main hand for the command to read. */
        private void prepare(MinecraftServer server) {
            Inventory inventory = null;
            try {
                ServerPlayer player = server.getPlayerList().getPlayer(uuid);
                if (player == null) {
                    failure = Tr.t("status.no_player");
                    return;
                }
                Player actor = WePlatform.player(player);
                LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
                type = pickType(actor, session);
                if (type == null) {
                    return;
                }
                stack = new ItemStack(WePlatform.item(type));
                McItemName.setCustomName(stack, Component.literal(name));
                inventory = player.getInventory();
                previousHand = McInventory.selected(inventory);
                handWasEmpty = previousHand.isEmpty();
                if (!handWasEmpty && McInventory.firstFreeSlot(inventory) < 0) {
                    // Nowhere to put the item back once the hand is taken: fail before touching anything.
                    failure = Tr.t("brush.give_full");
                    stack = null;
                    return;
                }
                McInventory.setSelected(inventory, stack);
                player.inventoryMenu.sendAllDataToRemote();
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.error("Preparing the brush item failed", t);
                failure = Tr.t("brush.give_failed", t.toString());
                if (inventory != null && stack != null) {
                    // The hand may already hold the brush stack: the player must not lose their item.
                    try {
                        McInventory.setSelected(inventory, handWasEmpty ? ItemStack.EMPTY : previousHand);
                    } catch (RuntimeException e) {
                        AxiomWorldEditGui.LOGGER.warn("Could not give the main hand back", e);
                    }
                }
                stack = null;
            }
        }

        /**
         * The first tool item of the pool without a WorldEdit tool; when the pool is used up, the item in
         * the main hand if it is a valid non-block tool item, else a wooden shovel overwriting its tool.
         * WorldEdit's configured wand items are never taken.
         */
        private ItemType pickType(Player actor, LocalSession session) {
            LocalConfiguration config = WorldEdit.getInstance().getConfiguration();
            Set<String> reserved = new HashSet<>();
            reserved.add(normalizeId(config.wandItem));
            reserved.add(normalizeId(config.navigationWand));
            for (ItemType candidate : POOL) {
                if (reserved.contains(candidate.getId()) || session.getTool(candidate) != null) {
                    continue;
                }
                return candidate;
            }
            ItemType held = actor.getItemInHand(HandSide.MAIN_HAND).getType();
            ItemType type = held.hasBlockType() || reserved.contains(held.getId())
                ? ItemTypes.WOODEN_SHOVEL : held;
            Tool bound = session.getTool(type);
            if (bound != null && !(bound instanceof BrushTool)) {
                failure = Tr.t("brush.give_no_item");
                return null;
            }
            if (bound != null) {
                note = Tr.t("brush.give_overwrite", type.getId());
            }
            return type;
        }

        /** Applies the mask, puts the item where it belongs, gives the hand back and reports. */
        private void finish(MinecraftServer server, WeResult result) {
            try {
                if (result.hasError()) {
                    // WorldEdit refused the //brush command, so nothing was bound: undo the give.
                    rollback(server);
                    return;
                }
                ServerPlayer player = server.getPlayerList().getPlayer(uuid);
                if (player == null) {
                    result.lines().add(new WeResult.Line(Tr.t("status.no_player"), true));
                    return;
                }
                boolean placedInHand = handWasEmpty;
                if (!handWasEmpty) {
                    // The hand holds the brush stack: find its slot again (rarely, something could have
                    // taken it meanwhile), give the previous item back and move the stack there.
                    Inventory inventory = player.getInventory();
                    slot = McInventory.firstFreeSlot(inventory);
                    if (slot >= 0) {
                        if (McInventory.selected(inventory) == stack) {
                            McInventory.setSelected(inventory, previousHand);
                        }
                        inventory.setItem(slot, stack);
                    } else {
                        // No slot left: the brush item stays in the main hand after all.
                        placedInHand = true;
                    }
                }
                if (maskInput != null && !maskInput.isBlank()) {
                    Player actor = WePlatform.player(player);
                    LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
                    try {
                        Mask playerMask = parseMask(actor, session, maskInput);
                        // WorldEdit 7.2.15 has no session.getBrush: the bound brush tool is a plain tool.
                        Tool boundTool = session.getTool(type);
                        BrushTool bound = boundTool instanceof BrushTool brush ? brush : null;
                        if (bound != null) {
                            Mask own = bound.getMask();
                            bound.setMask(own == null ? playerMask : new MaskIntersection(own, playerMask));
                        }
                    } catch (InputParseException e) {
                        result.lines().add(new WeResult.Line(
                            Tr.t("brush.bad_mask", WorldEditText.reduceToText(e.getRichMessage(), actor.getLocale())),
                            true));
                    }
                }
                player.inventoryMenu.sendAllDataToRemote();
                // WorldEdit's hint about unbinding a held item does not apply to the addon.
                result.lines().removeIf(l -> l.text().contains("unbind"));
                if (failure != null) {
                    result.lines().add(new WeResult.Line(failure, true));
                    return;
                }
                String status = placedInHand ? Tr.t("brush.given_hand", type.getId())
                    : Inventory.isHotbarSlot(slot) ? Tr.t("brush.given_slot", type.getId(), slot + 1)
                    : Tr.t("brush.given_inventory", type.getId());
                if (note != null) {
                    status = note + "; " + status;
                }
                result.lines().add(new WeResult.Line(status, false));
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.error("Giving the brush item failed", t);
                result.lines().add(new WeResult.Line(Tr.t("brush.give_failed", t.toString()), true));
                rollback(server);
            }
        }

        /** The command failed: give the hand back and drop the brush item. Server thread. */
        private void rollback(MinecraftServer server) {
            try {
                ServerPlayer player = server.getPlayerList().getPlayer(uuid);
                if (player == null || stack == null) {
                    return;
                }
                Inventory inventory = player.getInventory();
                if (handWasEmpty) {
                    McInventory.setSelected(inventory, ItemStack.EMPTY);
                } else if (McInventory.selected(inventory) == stack) {
                    McInventory.setSelected(inventory, previousHand);
                }
                player.inventoryMenu.sendAllDataToRemote();
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.warn("Could not undo the brush item", t);
            }
        }
    }

    /** Wand item ids in WorldEdit's configuration may lack the namespace. */
    private static String normalizeId(String id) {
        if (id == null || id.isBlank()) {
            return "";
        }
        return id.contains(":") ? id : "minecraft:" + id;
    }

    /** Client thread: paint once at a block. Starts a stroke if none is open. */
    public static void dab(BlockPos target) {
        onServer((actor, session) -> {
            if (tool == null || tool.getBrush() == null) {
                return;
            }
            if (stroke == null) {
                stroke = session.createEditSession(actor);
                strokeSession = session;
                Mask mask = tool.getMask();
                if (mask != null) {
                    Mask existing = stroke.getMask();
                    stroke.setMask(existing == null ? mask : new MaskIntersection(existing, mask));
                }
            }
            ServerLevel level = usesItems ? WeWorlds.serverLevel(actor.getWorld()) : null;
            if (level != null) {
                WorldCapture.begin(level);
            }
            try {
                tool.getBrush().build(stroke, BlockVector3.at(target.getX(), target.getY(), target.getZ()),
                    tool.getMaterial(), tool.getSize());
                stroke.flushSession();
            } catch (MaxChangedBlocksException e) {
                AxiomWorldEditGui.LOGGER.info("Brush stroke hit WorldEdit's block change limit");
            } finally {
                if (level != null) {
                    addToEdit(stroke, level, WorldCapture.end());
                }
            }
        });
    }

    /**
     * The item brush (and apply/paint with an item) uses the item on the world itself, so whatever grows
     * from it is not in WorldEdit's edit. The blocks that changed are added to the stroke's edit here, so
     * they become part of the undo entry.
     */
    private static void addToEdit(EditSession edit, ServerLevel level, Long2ObjectLinkedOpenHashMap<BlockState> before) {
        for (Long2ObjectLinkedOpenHashMap.Entry<BlockState> entry : before.long2ObjectEntrySet()) {
            BlockPos pos = BlockPos.of(entry.getLongKey());
            BlockState old = entry.getValue();
            BlockState now = level.getBlockState(pos);
            if (!old.equals(now)) {
                edit.getChangeSet().add(new BlockChange(BlockVector3.at(pos.getX(), pos.getY(), pos.getZ()),
                    WePlatform.weState(old).toBaseBlock(), WePlatform.weState(now).toBaseBlock()));
            }
        }
    }

    /** Client thread: the mouse was released; the stroke becomes one undo entry. */
    public static void finishStroke() {
        onServer((actor, session) -> endStroke(session));
    }

    private static void endStroke(LocalSession session) {
        if (stroke == null) {
            return;
        }
        EditSession done = stroke;
        LocalSession owner = strokeSession != null ? strokeSession : session;
        stroke = null;
        strokeSession = null;
        CommandContext.begin("brush " + (toolDescription == null ? "" : toolDescription), false);
        try {
            owner.remember(done);
        } finally {
            CommandContext.end();
            CommandContext.takeLast();
            done.close();
        }
    }

    private interface ServerAction {
        void run(Player actor, LocalSession session);
    }

    private static void onServer(ServerAction action) {
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            return;
        }
        UUID uuid = mc.player.getUUID();
        server.execute(() -> {
            try {
                ServerPlayer serverPlayer = server.getPlayerList().getPlayer(uuid);
                if (serverPlayer == null) {
                    return;
                }
                Player actor = WePlatform.player(serverPlayer);
                action.run(actor, WorldEdit.getInstance().getSessionManager().get(actor));
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.error("WorldEdit brush failed", t);
            }
        });
    }
}
