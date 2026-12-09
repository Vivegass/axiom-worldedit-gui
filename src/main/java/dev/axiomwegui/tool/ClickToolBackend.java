package dev.axiomwegui.tool;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.LocalConfiguration;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.MaxChangedBlocksException;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.command.tool.BlockDataCyler;
import com.sk89q.worldedit.command.tool.BlockTool;
import com.sk89q.worldedit.command.tool.DoubleActionBlockTool;
import com.sk89q.worldedit.command.tool.QueryTool;
import com.sk89q.worldedit.command.tool.StackTool;
import com.sk89q.worldedit.command.tool.Tool;
import com.sk89q.worldedit.command.tool.TreePlanter;
import com.sk89q.worldedit.command.tool.AreaPickaxe;
import com.sk89q.worldedit.command.tool.RecursivePickaxe;
import com.sk89q.worldedit.command.tool.SinglePickaxe;
import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.extension.platform.Capability;
import com.sk89q.worldedit.extension.platform.Platform;
import com.sk89q.worldedit.extension.platform.PlatformManager;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.util.HandSide;
import com.sk89q.worldedit.world.block.BaseBlock;
import com.sk89q.worldedit.world.item.ItemType;
import com.sk89q.worldedit.world.item.ItemTypes;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.Tr;
import dev.axiomwegui.compat.McInventory;
import dev.axiomwegui.compat.McItemName;
import dev.axiomwegui.compat.McLevels;
import dev.axiomwegui.compat.McRegistry;
import dev.axiomwegui.journal.Journal;
import dev.axiomwegui.journal.WorldCapture;
import dev.axiomwegui.ui.ClickToolsSection;
import dev.axiomwegui.we.CommandContext;
import dev.axiomwegui.we.Console;
import dev.axiomwegui.we.DirectBackend;
import dev.axiomwegui.we.Singleplayer;
import dev.axiomwegui.we.WePlatform;
import dev.axiomwegui.we.WeRequest;
import dev.axiomwegui.we.WeResult;
import dev.axiomwegui.we.WeWorlds;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * WorldEdit's non-brush tools ({@code /tool deltree}, {@code /tool tree}, {@code /tool cycler},
 * {@code /tool floodfill}, {@code /tool stacker}, {@code /tool repl}, {@code /tool info}) for the Axiom
 * editor and the hotbar.
 *
 * <p>A tool is set up by running WorldEdit's own {@code /tool ...} command; while it runs, a hook in
 * {@code LocalSession.setTool} (active only while {@link #isCapturing()} is true) hands the constructed
 * WorldEdit tool to this backend instead of binding it to the item in hand. Clicking in the editor then
 * calls the tool's {@code actPrimary} / {@code actSecondary} directly on the integrated-server thread, the
 * same way {@code PlatformManager.handleBlockInteract} dispatches clicks for a bound item: primary (right
 * click) for every block tool, secondary (left click) only for double-action tools such as the cycler and
 * the block replacer. The tools create and remember their own edit sessions, so the changes land in the
 * shared Axiom undo history via the {@code LocalSession.remember} hook.</p>
 *
 * <p>For hotbar use the tool can be given as a named item instead: the command then runs without the
 * capture flag, with the player's main hand temporarily holding a free tool item so held blocks never
 * prevent the binding.</p>
 *
 * <p>Server-thread state: the captured tool and its description. Client thread: everything else.</p>
 */
public final class ClickToolBackend {
    /** Server thread: true while a {@code /tool} command from the addon runs, so setTool hands the tool to us. */
    private static final ThreadLocal<Boolean> CAPTURING = ThreadLocal.withInitial(() -> false);

    /** Safety ceiling the addon raises WorldEdit's floodfill/superpickaxe range cap to (bytecode cap: 5). */
    public static final int MAX_SPHERE_RANGE = 64;
    /** Safety ceiling for stacker's block walk; WorldEdit itself does not cap it (bytecode audit). */
    public static final int MAX_STACKER_DEPTH = 100;

    // Server thread only.
    private static Tool tool = null;
    private static String description = null;
    private static boolean capturedThisRun = false;

    /** Server thread: the open drag stroke (see {@link #dab}), if any. */
    private static boolean strokeOpen = false;
    /** Server thread: clicked positions already applied in the open stroke (dedupe). */
    private static LongOpenHashSet strokeVisited = null;
    /**
     * Server thread: every block position the open stroke has changed so far — the tool's own edits
     * and everything WorldCapture saw around them. A dab at a modified position is skipped, so a tool
     * can never act on the very blocks a previous dab of the same stroke just created: the stacker
     * does not chain onto its own extrusion on the next frame, and the cycler never re-cycles a block
     * it already cycled while the button is held. A fresh stroke starts fresh.
     */
    private static LongOpenHashSet strokeModified = null;
    /** Server thread: before-states captured outside WorldEdit during the open stroke. */
    private static Long2ObjectLinkedOpenHashMap<BlockState> strokeCaptured = null;
    /**
     * Server thread: the stacker stroke's locked face and the coordinate of the clicked plane along
     * that face's axis. Any later dab must hit the same face and must not lie ahead of that plane in
     * the extrusion direction, so a stroke can never chain onto the column it just extruded,
     * regardless of client/server chunk latency.
     */
    private static Direction strokeAnchorFace = null;
    private static int strokeAnchorPlane = 0;
    /** Server thread: ground positions of the trees planted in the open stroke (minimum spacing). */
    private static LongOpenHashSet strokeTreeAnchors = null;
    /** Server thread: last WorldEdit message shown for the stroke, so repeats are not spammed. */
    private static String strokeLastMessage = null;

    /** Minimum squared distance between two trees of one held drag (4 blocks apart). */
    private static final int TREE_MIN_DIST_SQ = 16;

    /** {@code BlockDataCyler.selectedProperties}, read reflectively for the radius cycler; may be null. */
    private static final Field CYCLER_PROPERTIES = findCyclerProperties();

    private static Field findCyclerProperties() {
        try {
            Field field = BlockDataCyler.class.getDeclaredField("selectedProperties");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not find BlockDataCyler.selectedProperties", e);
            return null;
        }
    }

    /** Client-visible command line of the configured tool, or null when none is configured. */
    private static volatile String summary = null;
    /** Whether the configured tool also has a secondary action (cycler, block replacer). */
    private static volatile boolean hasSecondary = false;
    /** Last {@code /tool info} snapshot, produced on the server thread and shown on the client. */
    private static volatile BlockInfo lastInfo = null;

    /** The tool items a tool can be given on, in the order they are tried. Server thread only. */
    private static final List<ItemType> POOL = List.of(
        ItemTypes.WOODEN_SHOVEL, ItemTypes.STONE_SHOVEL, ItemTypes.GOLDEN_SHOVEL,
        ItemTypes.IRON_SHOVEL, ItemTypes.DIAMOND_SHOVEL, ItemTypes.NETHERITE_SHOVEL,
        ItemTypes.FEATHER, ItemTypes.BLAZE_ROD, ItemTypes.STICK, ItemTypes.BONE,
        ItemTypes.FLINT, ItemTypes.BRUSH);

    private ClickToolBackend() {
    }

    // ------------------------------------------------------------------ capture

    /** True while a {@code /tool} command started by the addon is running (server thread). */
    public static boolean isCapturing() {
        return CAPTURING.get();
    }

    /** Called from the setTool hook on the server thread. */
    public static void captured(Tool captured) {
        tool = captured;
        capturedThisRun = true;
        hasSecondary = captured instanceof DoubleActionBlockTool;
    }

    /** The configured tool's command line, or null when nothing is configured. */
    public static String summary() {
        return summary;
    }

    /** Whether the configured tool has a secondary (Shift + Right click) action. */
    public static boolean supportsSecondary() {
        return hasSecondary;
    }

    /** True when the configured tool is {@code /tool info} (client thread; reads the volatile summary). */
    public static boolean summaryIsInfo() {
        return summary != null && summary.startsWith("/tool info");
    }

    /** The last {@code /tool info} snapshot, or null before the first click. Client thread. */
    public static BlockInfo lastInfo() {
        return lastInfo;
    }

    /** World change / tool deselection: the inspected block belongs to the previous click. */
    public static void clearInfo() {
        lastInfo = null;
    }

    /** Client thread: stores the snapshot made by {@code /tool info} for the HUD and Tool Options. */
    public static void rememberInfo(BlockInfo info) {
        lastInfo = info;
    }

    /**
     * Runs a {@code /tool ...} command and keeps the tool it builds, without binding it to any item.
     * On failure the previously configured tool stays as it was.
     */
    public static CompletableFuture<WeResult> configure(String commandLine) {
        String command = commandLine.trim();
        if (!command.startsWith("/")) {
            command = "/" + command;
        }
        String line = command;
        Limits limits = new Limits(line);
        return DirectBackend.run(line, new DirectBackend.ServerHook() {
            @Override
            public void before(Player actor, LocalSession session) {
                // Reconfiguring mid-drag must not orphan the collected stroke sessions.
                finishStrokeOnServer(actor, session);
                capturedThisRun = false;
                limits.before(actor, session);
                CAPTURING.set(true);
            }

            @Override
            public void after(Player actor, LocalSession session, WeResult result) {
                limits.restore(actor, session);
                CAPTURING.set(false);
                // WorldEdit's hint about unbinding a held item does not apply to the Axiom tool.
                result.lines().removeIf(l -> l.text().contains("unbind"));
                if (tool != null && capturedThisRun) {
                    description = line;
                    summary = line;
                }
            }
        });
    }

    // ------------------------------------------------------------------ clicks

    /**
     * Temporarily lifts WorldEdit's command-time range check while one of the addon's own {@code /tool}
     * commands runs: {@code /tool floodfill} otherwise stops at {@code maxSuperPickaxeSize} (default 5 in
     * the 7.4.6 bytecode), although the constructed tool itself never re-reads the setting. The addon only
     * offers up to {@link #MAX_SPHERE_RANGE}, and the value is restored immediately after the command.
     *
     * <p>Note the stacker limit does NOT belong here: the {@code /tool stacker} command only constructs
     * the tool; its edit session is created later, at click time ({@code StackTool.actPrimary} ->
     * {@code BlockTool.createEditSession} -> {@code LocalSession.createEditSession} reads
     * {@code getBlockChangeLimit()}). The temporary per-click cap therefore lives in the click path
     * ({@link #withStackerLimit}), restored in a {@code finally} on the same server task. The previous
     * version set the limit here around the configure command and restored it behind a {@code >= 0}
     * guard — but the unlimited sentinel of a fresh session is {@code -1}, so the guard mistook the
     * saved value for "nothing saved" and the {@code 100} leaked into the session permanently,
     * truncating every later edit (spheres, cylinders) to 100 blocks. Both restores below use explicit
     * boolean flags so a legitimately saved {@code -1} can never collide with "unset" again.
     */
    private static final class Limits implements DirectBackend.ServerHook {
        private final String line;
        private boolean pickaxeRangeLifted = false;
        private int previousPickaxeRange = 0;

        private Limits(String line) {
            this.line = line;
        }

        @Override
        public void before(Player actor, LocalSession session) {
            try {
                if (line.startsWith("/tool floodfill")) {
                    LocalConfiguration config = WorldEdit.getInstance().getConfiguration();
                    previousPickaxeRange = config.maxSuperPickaxeSize;
                    config.maxSuperPickaxeSize = MAX_SPHERE_RANGE;
                    pickaxeRangeLifted = true;
                }
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.warn("Could not lift WorldEdit's tool range caps", t);
            }
        }

        @Override
        public void after(Player actor, LocalSession session, WeResult result) {
            restore(actor, session);
        }

        private void restore(Player actor, LocalSession session) {
            try {
                if (pickaxeRangeLifted) {
                    WorldEdit.getInstance().getConfiguration().maxSuperPickaxeSize = previousPickaxeRange;
                    pickaxeRangeLifted = false;
                }
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.warn("Could not restore WorldEdit's tool range caps", t);
            }
        }
    }

    /**
     * Runs one tool action with the stacker's temporary per-click block-change budget applied.
     * {@code StackTool} has no command-time cap and walks up to its configured depth, so a hand-typed
     * huge value could grow one click without bound; the cap is {@link #MAX_STACKER_DEPTH}. The
     * session's own limit (including {@code -1} = unlimited) is captured first and restored to that
     * exact value in {@code finally}, on the same server task, whatever the tool does — the limit
     * WorldEdit reads when it builds the click's edit session is the temporary one, and nothing
     * leaks into later commands. A user-set smaller limit is respected ({@code min}).
     */
    private interface ToolAction {
        void run() throws Throwable;
    }

    private static void withStackerLimit(Tool bound, LocalSession session, ToolAction action) throws Throwable {
        if (!(bound instanceof StackTool)) {
            action.run();
            return;
        }
        int previous = session.getBlockChangeLimit();
        int effective = previous == -1 ? MAX_STACKER_DEPTH : Math.min(previous, MAX_STACKER_DEPTH);
        session.setBlockChangeLimit(effective);
        try {
            action.run();
        } finally {
            session.setBlockChangeLimit(previous);
        }
    }

    /**
     * Client thread: one Right Mouse click on the block under the Axiom cursor. {@code secondary} is
     * Shift + Right click (WorldEdit's "hit" interaction, only for double-action tools); otherwise it is
     * the primary action (WorldEdit's "open" interaction, Right click). One click is one edit of the
     * tool's own session — or, for the radius cycler, one spherical edit — so one entry in the shared
     * undo history. {@code radius} is the cycler slider value (0 = native single block).
     */
    public static void use(BlockPos pos, Direction face, boolean secondary, int radius) {
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            return;
        }
        UUID uuid = mc.player.getUUID();
        server.execute(() -> {
            try {
                clickOnServer(server, uuid, pos, face, secondary, radius);
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.error("WorldEdit tool click failed", t);
            }
        });
    }

    /**
     * Client thread: one dab of a drag stroke (Right Mouse held). The first dab opens the stroke on
     * the server thread; {@link #finishStroke()} closes it. Positions already visited in this stroke
     * are skipped on the server, so holding the button on one block applies the tool once per block,
     * never repeatedly. The whole stroke merges into one edit session per dab collected by the
     * journal and pushed as a single Ctrl+Z entry on release.
     */
    public static void dab(BlockPos pos, Direction face, boolean secondary, int radius) {
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            return;
        }
        UUID uuid = mc.player.getUUID();
        server.execute(() -> {
            try {
                dabOnServer(server, uuid, pos, face, secondary, radius);
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.error("WorldEdit tool stroke dab failed", t);
            }
        });
    }

    /** Client thread: the mouse was released; the open stroke becomes one undo entry. */
    public static void finishStroke() {
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            return;
        }
        UUID uuid = mc.player.getUUID();
        server.execute(() -> {
            try {
                ServerPlayer serverPlayer = server.getPlayerList().getPlayer(uuid);
                if (serverPlayer != null) {
                    Player actor = WePlatform.player(serverPlayer);
                    LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
                    finishStrokeOnServer(actor, session);
                }
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.error("WorldEdit tool stroke finish failed", t);
            }
        });
    }

    /**
     * Server thread: closes the open stroke (if any) — the collected per-dab sessions plus every
     * block changed outside WorldEdit during the stroke become one merged history entry.
     */
    private static void finishStrokeOnServer(Player actor, LocalSession session) {
        if (!strokeOpen) {
            return;
        }
        strokeOpen = false;
        LongOpenHashSet visited = strokeVisited;
        LongOpenHashSet modified = strokeModified;
        Long2ObjectLinkedOpenHashMap<BlockState> captured = strokeCaptured;
        strokeVisited = null;
        strokeModified = null;
        strokeCaptured = null;
        strokeAnchorFace = null;
        strokeTreeAnchors = null;
        strokeLastMessage = null;
        String name = description == null ? "tool" : description;
        ServerLevel level = WeWorlds.serverLevel(actor.getWorld());
        CommandContext.begin(name, true);
        try {
            Journal.endMerge(session, level, captured);
        } finally {
            CommandContext.end();
            CommandContext taken = CommandContext.takeLast();
            if (taken != null && taken.journaledBlocks > 0) {
                WeResult result = new WeResult(name, new ArrayList<>(taken.lines), taken.journal, taken.journaledBlocks);
                Minecraft.getInstance().execute(() -> Console.add(result));
            }
        }
        if (visited != null) {
            visited.clear();
        }
        if (modified != null) {
            modified.clear();
        }
    }

    private static void dabOnServer(MinecraftServer server, UUID uuid, BlockPos pos, Direction face,
                                    boolean secondary, int radius) {
        ServerPlayer serverPlayer = server.getPlayerList().getPlayer(uuid);
        if (serverPlayer == null || !Singleplayer.active()) {
            return;
        }
        Tool bound = tool;
        if (bound == null || (secondary && !hasSecondary)) {
            return;
        }
        if (!strokeOpen) {
            Journal.beginMerge();
            strokeVisited = new LongOpenHashSet();
            strokeModified = new LongOpenHashSet();
            strokeCaptured = new Long2ObjectLinkedOpenHashMap<>();
            strokeAnchorFace = null;
            strokeTreeAnchors = new LongOpenHashSet();
            strokeLastMessage = null;
            strokeOpen = true;
        }
        // Skip dabs at positions this stroke already changed (see strokeModified) as well as repeats.
        if (strokeModified.contains(pos.asLong()) || !strokeVisited.add(pos.asLong())) {
            return;
        }
        // Stacker: after the first dab the stroke is locked to the clicked face and plane. Dabs on
        // another face or ahead of the plane in the extrusion direction are the just-created column
        // (latency makes the client raycast hit it) and are skipped, so it cannot chain onto itself.
        if (bound instanceof StackTool) {
            int coord = pos.get(face.getAxis());
            if (strokeAnchorFace == null) {
                strokeAnchorFace = face;
                strokeAnchorPlane = coord;
            } else if (face != strokeAnchorFace
                || (coord - strokeAnchorPlane) * stepAlong(face) > 0) {
                return;
            }
        }
        // Tree: one held stroke plants trees at least TREE_MIN_DIST_SQ apart; a fresh click (new
        // stroke) may plant anywhere again. This also ignores raycasts that land on the canopy the
        // stroke just generated right next to its trunk.
        if (bound instanceof TreePlanter && strokeTreeAnchors != null) {
            long key = pos.asLong();
            for (long anchor : strokeTreeAnchors) {
                if (blockDistanceSq(anchor, key) < TREE_MIN_DIST_SQ) {
                    return;
                }
            }
            strokeTreeAnchors.add(key);
        }
        Player actor = WePlatform.player(serverPlayer);
        if (!bound.canUse(actor)) {
            return;
        }
        LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
        String name = description == null ? "tool" : description;
        CommandContext.begin(name, true);
        WorldCapture.begin(serverPlayer.level());
        try {
            actOnServer(actor, session, bound, uuid, pos, face, secondary, radius);
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.error("WorldEdit tool {} dab failed", name, t);
        } finally {
            // Blocks changed outside WorldEdit (neighbour updates of the flush, item effects) join
            // the stroke's captured befores; positions inside a dab's change set keep that pair.
            // Every position whose state actually moved joins strokeModified, so the next frame's
            // raycast over the just-created blocks (stacker extrusion, new tree, cycled sphere) can
            // never trigger the tool on them again within this stroke.
            ServerLevel level = McLevels.serverLevel(serverPlayer);
            Long2ObjectLinkedOpenHashMap<BlockState> captured = WorldCapture.end();
            for (Long2ObjectLinkedOpenHashMap.Entry<BlockState> entry : captured.long2ObjectEntrySet()) {
                long key = entry.getLongKey();
                strokeCaptured.putIfAbsent(key, entry.getValue());
                if (strokeModified.contains(key)) {
                    // Already known from an earlier overlapping dab: skip the world read.
                    continue;
                }
                if (!level.getBlockState(BlockPos.of(key)).equals(entry.getValue())) {
                    strokeModified.add(key);
                }
            }
            CommandContext.end();
            CommandContext done = CommandContext.takeLast();
            // Forward WorldEdit's own feedback of this dab (e.g. deltree's "not a floating tree",
            // max-block-changes) to our console instead of dropping it; identical repeats of one
            // stroke are suppressed.
            if (done != null && !done.lines.isEmpty()) {
                List<WeResult.Line> lines = new ArrayList<>();
                for (WeResult.Line line : done.lines) {
                    if (!line.text().equals(strokeLastMessage)) {
                        lines.add(line);
                        strokeLastMessage = line.text();
                    }
                }
                if (!lines.isEmpty()) {
                    WeResult result = new WeResult(name, lines, done.journal, done.journaledBlocks);
                    Minecraft.getInstance().execute(() -> Console.add(result));
                }
            }
        }
    }

    private static void clickOnServer(MinecraftServer server, UUID uuid, BlockPos pos, Direction face,
                                      boolean secondary, int radius) {
        ServerPlayer serverPlayer = server.getPlayerList().getPlayer(uuid);
        if (serverPlayer == null || !Singleplayer.active()) {
            return;
        }
        Tool bound = tool;
        if (bound == null || (secondary && !hasSecondary)) {
            return;
        }
        // /tool info produces no world edit: WorldEdit prints to the Actor, which is invisible during a
        // tool click. Read the block here instead and hand one immutable snapshot to the client.
        if (bound instanceof QueryTool || (description != null && description.startsWith("/tool info"))) {
            BlockInfo info = inspect(serverPlayer, pos);
            Minecraft.getInstance().execute(() -> {
                lastInfo = info;
                ClickToolsSection.showBlockInfo(info);
            });
            return;
        }
        Player actor = WePlatform.player(serverPlayer);
        if (!bound.canUse(actor)) {
            return;
        }
        LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
        String name = description == null ? "tool" : description;
        CommandContext.begin(name, true);
        // Capture every block changed outside the tool's own edit (neighbour shape updates and
        // breakages from the flush, growth from items...): the journal takes the snapshot while
        // capture is still open at remember time and folds the extras into the same undo entry.
        WorldCapture.begin(serverPlayer.level());
        try {
            actOnServer(actor, session, bound, uuid, pos, face, secondary, radius);
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.error("WorldEdit tool {} failed", name, t);
        } finally {
            WorldCapture.end();
            CommandContext.end();
            CommandContext taken = CommandContext.takeLast();
            List<WeResult.Line> lines = taken == null ? List.of() : taken.lines;
            if (!lines.isEmpty()) {
                WeResult result = new WeResult(name, new ArrayList<>(lines), taken.journal, taken.journaledBlocks);
                Minecraft.getInstance().execute(() -> Console.add(result));
            }
        }
    }

    /**
     * Server thread: runs one tool action inside the dispatcher's request context, with the
     * stacker's temporary limit around it (see {@link #withStackerLimit}). The radius cycler
     * ({@code radius > 0}, primary only) cycles the selected property over a sphere itself; every
     * other action is the tool's own, exactly as a held-item click would run it.
     */
    private static void actOnServer(Player actor, LocalSession session, Tool bound, UUID uuid,
                                    BlockPos pos, Direction face, boolean secondary, int radius) throws Throwable {
        PlatformManager platforms = WorldEdit.getInstance().getPlatformManager();
        Platform platform = platforms.queryCapability(Capability.WORLD_EDITING);
        LocalConfiguration configuration = platforms.getConfiguration();
        com.sk89q.worldedit.util.Location location = new com.sk89q.worldedit.util.Location(
            actor.getWorld(), pos.getX(), pos.getY(), pos.getZ());
        com.sk89q.worldedit.util.Direction weFace = direction(face);
        // Forget any session created earlier on this thread: the catch-all below must only see the
        // one this action builds.
        Journal.takeLastCreated();
        // The dispatcher's request context, the way every WorldEdit version provides it. 7.4.3+ (26.x)
        // keeps the request in a ScopedValue: Request.request() throws when none is bound, so the
        // scope must come from runWithRequest. Older lines auto-create the ThreadLocal request.
        WeRequest.withRequest(session, actor.getWorld(), () -> {
            try {
                withStackerLimit(bound, session, () -> {
                    if (secondary) {
                        ((DoubleActionBlockTool) bound).actSecondary(platform, configuration, actor, session,
                            location, weFace);
                    } else if (!secondary && radius > 0 && bound instanceof BlockDataCyler cycler
                        && cycleRadius(cycler, configuration, actor, session, uuid, pos, radius)) {
                        // Spherical cycling done; one edit session remembered inside.
                    } else if (bound instanceof BlockTool blockTool) {
                        blockTool.actPrimary(platform, configuration, actor, session, location, weFace);
                    }
                });
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.error("WorldEdit tool action failed", t);
            } finally {
                // Undo safety net that does not depend on any single tool's remember call (the single
                // pickaxe of WorldEdit 7.4.6 never remembers its own session): whatever session this
                // action created and did not hand to LocalSession.remember is remembered here, inside
                // the stroke merge of the click tool.
                EditSession leftover = Journal.takeLastCreated();
                if (leftover != null && !Journal.wasRemembered(leftover)) {
                    try {
                        if (leftover.size() > 0) {
                            session.remember(leftover);
                        }
                    } catch (Throwable t) {
                        AxiomWorldEditGui.LOGGER.warn("Could not remember the tool's edit session", t);
                    }
                }
            }
        });
    }

    /**
     * The radius cycler: cycles the property the player selected (Shift + Right click, stored by
     * WorldEdit in the tool's per-player map) on every block in the sphere around {@code center}
     * that has that exact property, in one edit session. Returns false when no property is known
     * yet, so the caller falls back to the native single-block cycle on the clicked block.
     *
     * <p>Positions the open stroke has already changed (overlapping spheres of neighbouring dabs)
     * are skipped, so every touched block cycles exactly once per stroke — no scrambling when the
     * button is held and dragged. The freshly cycled positions join {@code strokeModified} through
     * the capture right after this returns.</p>
     */
    private static boolean cycleRadius(BlockDataCyler cycler, LocalConfiguration configuration,
                                       Player actor, LocalSession session, UUID uuid, BlockPos center, int radius) {
        com.sk89q.worldedit.registry.state.Property<?> selected = selectedCyclerProperty(cycler, uuid);
        if (selected == null) {
            return false;
        }
        LongOpenHashSet modified = strokeModified;
        EditSession edit = session.createEditSession(actor);
        edit.disableBuffering();
        try {
            int rangeSquared = radius * radius;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -radius; dy <= radius; dy++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (dx * dx + dy * dy + dz * dz > rangeSquared) {
                            continue;
                        }
                        BlockVector3 v = BlockVector3.at(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                        if (modified != null && modified.contains(BlockPos.asLong(v.getX(), v.getY(), v.getZ()))) {
                            continue;
                        }
                        BaseBlock base = edit.getFullBlock(v);
                        if (base == null || !configuration.allowedDataCycleBlocks.isEmpty()
                            && !actor.hasPermission("worldedit.override.data-cycler")
                            && !configuration.allowedDataCycleBlocks.contains(base.getBlockType())) {
                            continue;
                        }
                        cycleOne(edit, base, v, selected);
                    }
                }
            }
            edit.flushSession();
        } catch (MaxChangedBlocksException e) {
            // Like the native tools: remember the partial edit instead of losing it.
            AxiomWorldEditGui.LOGGER.info("Cycler radius edit hit WorldEdit's block change limit");
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.error("Cycler radius edit failed", t);
        }
        try {
            session.remember(edit);
        } finally {
            edit.close();
        }
        return true;
    }

    /** Cycles {@code selected} on one block in place; blocks without the property are skipped. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void cycleOne(EditSession edit, BaseBlock base, BlockVector3 v,
                                 com.sk89q.worldedit.registry.state.Property<?> selected) throws MaxChangedBlocksException {
        com.sk89q.worldedit.registry.state.Property<?> property = null;
        Object current = null;
        for (Map.Entry<com.sk89q.worldedit.registry.state.Property<?>, Object> entry : base.getStates().entrySet()) {
            // WorldEdit 7.4.2+ renamed Property.getName to name (MC 1.21.11 builds).
            //? if >=1.21.11 {
            if (entry.getKey().name().equals(selected.name())) {
            //?} else {
            //if (entry.getKey().getName().equals(selected.getName())) {
            //?}
                property = entry.getKey();
                current = entry.getValue();
                break;
            }
        }
        if (property == null || current == null) {
            return;
        }
        // WorldEdit 7.4.2+ renamed Property.getName/getValues to name/values (MC 1.21.11 builds).
        //? if >=1.21.11 {
        List values = property.values();
        //?} else {
        //List values = property.getValues();
        //?}
        int index = values.indexOf(current);
        if (index < 0 || values.isEmpty()) {
            return;
        }
        Object next = values.get((index + 1) % values.size());
        edit.setBlock(v, (BaseBlock) base.with((com.sk89q.worldedit.registry.state.Property) property, next));
    }

    /** The property WorldEdit's cycler currently has selected for this player, or null when unset. */
    @SuppressWarnings("unchecked")
    private static com.sk89q.worldedit.registry.state.Property<?> selectedCyclerProperty(BlockDataCyler cycler, UUID uuid) {
        if (CYCLER_PROPERTIES == null) {
            return null;
        }
        try {
            Map<UUID, com.sk89q.worldedit.registry.state.Property<?>> map =
                (Map<UUID, com.sk89q.worldedit.registry.state.Property<?>>) CYCLER_PROPERTIES.get(cycler);
            return map == null ? null : map.get(uuid);
        } catch (ReflectiveOperationException | ClassCastException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not read the cycler's selected property", e);
            return null;
        }
    }

    /** +1 when the face points towards increasing coordinates of its axis, -1 otherwise. */
    private static int stepAlong(Direction face) {
        return switch (face) {
            case EAST, SOUTH, UP -> 1;
            default -> -1;
        };
    }

    /** Squared distance between two BlockPos packed as longs. */
    private static int blockDistanceSq(long a, long b) {
        int dx = BlockPos.getX(a) - BlockPos.getX(b);
        int dy = BlockPos.getY(a) - BlockPos.getY(b);
        int dz = BlockPos.getZ(a) - BlockPos.getZ(b);
        return dx * dx + dy * dy + dz * dz;
    }

    /** Native click face to WorldEdit's direction, for tools that build along the face (stacker). */
    private static com.sk89q.worldedit.util.Direction direction(net.minecraft.core.Direction face) {
        return switch (face) {
            case NORTH -> com.sk89q.worldedit.util.Direction.NORTH;
            case SOUTH -> com.sk89q.worldedit.util.Direction.SOUTH;
            case WEST -> com.sk89q.worldedit.util.Direction.WEST;
            case EAST -> com.sk89q.worldedit.util.Direction.EAST;
            case UP -> com.sk89q.worldedit.util.Direction.UP;
            case DOWN -> com.sk89q.worldedit.util.Direction.DOWN;
        };
    }

    /** The value of {@code property} on {@code state}, named the way {@code Property.getName} wants it. */
    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    /**
     * Server thread: everything {@code /tool info} should have shown, as plain strings. No world change;
     * all read methods only touch already loaded chunks.
     */
    private static BlockInfo inspect(ServerPlayer player, BlockPos pos) {
        ServerLevel level = McLevels.serverLevel(player);
        BlockState state = level.getBlockState(pos);
        String blockState;
        String properties;
        try {
            String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            StringBuilder props = new StringBuilder();
            for (Property<?> property : state.getProperties()) {
                if (props.length() > 0) {
                    props.append(',');
                }
                props.append(property.getName()).append('=').append(valueName(state, property));
            }
            blockState = props.isEmpty() ? id : id + "[" + props + "]";
            properties = props.toString();
        } catch (Throwable t) {
            // StateHolder.toString is "Block{minecraft:x}[p=v,...]" on this Minecraft version: keep it
            // as the fallback rather than failing the whole inspection.
            blockState = state.toString().replace("Block{", "").replace("}", "");
            properties = "";
        }
        String biome = "unknown";
        int blockLight = -1;
        int skyLight = -1;
        String blockEntity = "";
        try {
            biome = McRegistry.biomeId(level, pos);
            blockLight = level.getLightEngine().getLayerListener(LightLayer.BLOCK).getLightValue(pos);
            skyLight = level.getLightEngine().getLayerListener(LightLayer.SKY).getLightValue(pos);
            BlockEntity entity = level.getBlockEntity(pos);
            if (entity != null) {
                blockEntity = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()).toString();
            }
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.warn("Could not read all block info", t);
        }
        return new BlockInfo(blockState, pos.getX() + " " + pos.getY() + " " + pos.getZ(), biome,
            blockLight, skyLight, blockEntity, System.currentTimeMillis());
    }

    // ------------------------------------------------------------------ superpickaxe

    /** The enabled superpickaxe mode: "off", "single", "area" or "recursive". */
    public static CompletableFuture<String> querySuperpickaxe() {
        return onServerQuery(actor -> {
            LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
            if (!session.hasSuperPickAxe()) {
                return "off";
            }
            BlockTool pickaxe = session.getSuperPickaxe();
            if (pickaxe == null) {
                return "off";
            }
            String className = pickaxe.getClass().getSimpleName();
            if (className.contains("Area")) {
                return "area";
            }
            if (className.contains("Recursive")) {
                return "recursive";
            }
            return "single";
        }, "off");
    }

    /** Turns the superpickaxe off; a session change, not a world edit. */
    public static CompletableFuture<WeResult> superpickaxeOff() {
        CompletableFuture<WeResult> future = new CompletableFuture<>();
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            future.complete(new WeResult("superpickaxe off", new ArrayList<>(List.of(
                new WeResult.Line(Tr.t("status.multiplayer"), true))), WeResult.Journal.NONE, 0));
            return future;
        }
        UUID uuid = mc.player.getUUID();
        server.execute(() -> {
            WeResult result;
            try {
                ServerPlayer serverPlayer = server.getPlayerList().getPlayer(uuid);
                if (serverPlayer == null) {
                    result = error("superpickaxe off", Tr.t("status.no_player"));
                } else {
                    Player actor = WePlatform.player(serverPlayer);
                    WorldEdit.getInstance().getSessionManager().get(actor).disableSuperPickAxe();
                    result = new WeResult("superpickaxe off", new ArrayList<>(List.of(
                        new WeResult.Line(Tr.t("tool.sp.off_done"), false))), WeResult.Journal.NONE, 0);
                }
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.warn("Turning the superpickaxe off failed", t);
                result = error("superpickaxe off", t.toString());
            }
            WeResult done = result;
            mc.execute(() -> {
                Console.add(done);
                future.complete(done);
            });
        });
        return future;
    }

    /**
     * Runs one of WorldEdit's superpickaxe commands ({@code /single}, {@code /area <r>}, {@code /recur <r>}).
     * The tools are constructed directly: WorldEdit's command path would stop at
     * {@code maxSuperPickaxeSize} (default 5), while {@link #MAX_SPHERE_RANGE} is the addon's safety clamp.
     */
    public static CompletableFuture<WeResult> superpickaxeMode(String mode, int range) {
        String line = switch (mode) {
            case "area" -> "/sp area " + range;
            case "recursive" -> "/sp recur " + range;
            default -> "/sp single";
        };
        return onServerQuery(actor -> {
            if (!Singleplayer.active()) {
                return error(line, Tr.t("status.multiplayer"));
            }
            LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
            session.setSuperPickaxe(pickaxe(mode, range));
            session.enableSuperPickAxe();
            return new WeResult(line, new ArrayList<>(List.of(
                new WeResult.Line(Tr.t("tool.sp.mode_done", pickaxeLabel(mode), line), false))),
                WeResult.Journal.NONE, 0);
        }, error(line, Tr.t("status.no_player")));
    }

    /** The editor's own superpickaxe: Right Mouse in Axiom breaks blocks with one undoable edit per click. */
    public static CompletableFuture<WeResult> configureSuperpickaxe(String mode, int range) {
        String command = switch (mode) {
            case "area" -> "/sp area " + range;
            case "recursive" -> "/sp recur " + range;
            default -> "/sp single";
        };
        return onServerQuery(actor -> {
            if (!Singleplayer.active()) {
                return error(command, Tr.t("status.multiplayer"));
            }
            tool = pickaxe(mode, range);
            description = command;
            capturedThisRun = true;
            hasSecondary = false;
            summary = command;
            return new WeResult(command, new ArrayList<>(), WeResult.Journal.NONE, 0);
        }, error(command, Tr.t("status.no_player")));
    }

    /** WorldEdit's pickaxe tools are public and constructible; this is how the command itself equips them. */
    private static BlockTool pickaxe(String mode, int range) {
        return switch (mode) {
            case "area" -> new AreaPickaxe(range);
            case "recursive" -> new RecursivePickaxe(range);
            default -> new SinglePickaxe();
        };
    }

    private static String pickaxeLabel(String mode) {
        return switch (mode) {
            case "area" -> Tr.t("tool.sp.area");
            case "recursive" -> Tr.t("tool.sp.recursive");
            default -> Tr.t("tool.sp.single");
        };
    }

    // ------------------------------------------------------------------ give as item

    /**
     * Gives the tool the {@code commandLine} builds to the player as an item: WorldEdit binds it to a fresh
     * non-block tool item and a named copy of that item goes into the inventory, so the tool works outside
     * the editor like any WorldEdit tool. Singleplayer only; runs without the capture interception, so the
     * Axiom tool keeps its own tool.
     *
     * <p>WorldEdit's {@code /tool} reads the item in the main hand and refuses block items, so the server
     * side first puts a free tool item there; queued tasks run in order, and the restore in
     * {@code finish} runs after the command no matter what it does.</p>
     */
    public static CompletableFuture<WeResult> give(String commandLine) {
        String command = commandLine.trim();
        if (!command.startsWith("/")) {
            command = "/" + command;
        }
        String line = command;
        CompletableFuture<WeResult> future = new CompletableFuture<>();
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null || !Singleplayer.active()) {
            future.complete(new WeResult(line, new ArrayList<>(List.of(
                new WeResult.Line(Tr.t("status.multiplayer"), true))), WeResult.Journal.NONE, 0));
            return future;
        }
        Give give = new Give(mc.player.getUUID(), line);
        server.execute(() -> {
            give.prepare(server);
            mc.execute(() -> {
                if (give.failure != null) {
                    future.complete(new WeResult(line, new ArrayList<>(List.of(
                        new WeResult.Line(give.failure, true))), WeResult.Journal.NONE, 0));
                    return;
                }
                DirectBackend.run(line, new Limits(line)).whenComplete((result, error) -> {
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

    /** Server-thread state of one "give the tool as an item" run; alive only for the run. */
    private static final class Give {
        private final UUID uuid;
        private final String line;
        /** Why the give did not happen; set on the server thread before or after the command. */
        private String failure = null;
        private ItemType type = null;
        private ItemStack stack = null;
        private ItemStack previousHand = null;
        private boolean handWasEmpty = true;

        private Give(UUID uuid, String line) {
            this.uuid = uuid;
            this.line = line;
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
                String body = line.startsWith("/tool ") ? line.substring("/tool ".length()) : line.substring(1);
                stack = new ItemStack(WePlatform.item(type));
                McItemName.setCustomName(stack, Component.literal(Tr.t("brush.item_name", body)));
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
                AxiomWorldEditGui.LOGGER.error("Preparing the tool item failed", t);
                failure = Tr.t("tool.give_failed", t.toString());
                if (inventory != null && stack != null) {
                    // The hand may already hold the tool stack: the player must not lose their item.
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
            Set<String> reserved = new HashSet<>();
            reserved.add(normalizeId(WorldEdit.getInstance().getConfiguration().wandItem));
            reserved.add(normalizeId(WorldEdit.getInstance().getConfiguration().navigationWand));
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
            if (bound != null) {
                failure = Tr.t("brush.give_no_item");
                return null;
            }
            return type;
        }

        /** Puts the item where it belongs, gives the hand back and reports. */
        private void finish(MinecraftServer server, WeResult result) {
            try {
                // WorldEdit's hint about unbinding a held item does not apply to the addon.
                result.lines().removeIf(l -> l.text().contains("unbind"));
                if (result.hasError()) {
                    // WorldEdit refused the /tool command, so nothing was bound: undo the give.
                    rollback(server);
                    return;
                }
                ServerPlayer player = server.getPlayerList().getPlayer(uuid);
                if (player == null) {
                    result.lines().add(new WeResult.Line(Tr.t("status.no_player"), true));
                    return;
                }
                boolean placedInHand = handWasEmpty;
                int slot = -1;
                if (!handWasEmpty) {
                    // The hand holds the tool stack: find its slot again (rarely, something could have
                    // taken it meanwhile), give the previous item back and move the stack there.
                    Inventory inventory = player.getInventory();
                    slot = McInventory.firstFreeSlot(inventory);
                    if (slot >= 0) {
                        if (McInventory.selected(inventory) == stack) {
                            McInventory.setSelected(inventory, previousHand);
                        }
                        inventory.setItem(slot, stack);
                    } else {
                        // No slot left: the tool item stays in the main hand after all.
                        placedInHand = true;
                    }
                }
                player.inventoryMenu.sendAllDataToRemote();
                if (failure != null) {
                    result.lines().add(new WeResult.Line(failure, true));
                    return;
                }
                String status = placedInHand ? Tr.t("tool.given_hand", type.getId())
                    : Inventory.isHotbarSlot(slot) ? Tr.t("tool.given_slot", type.getId(), slot + 1)
                    : Tr.t("tool.given_inventory", type.getId());
                result.lines().add(new WeResult.Line(status, false));
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.error("Giving the tool item failed", t);
                result.lines().add(new WeResult.Line(Tr.t("tool.give_failed", t.toString()), true));
                rollback(server);
            }
        }

        /** The command failed: give the hand back and drop the tool item. Server thread. */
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
                AxiomWorldEditGui.LOGGER.warn("Could not undo the tool item", t);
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

    // ------------------------------------------------------------------ misc

    private static WeResult error(String line, String message) {
        return new WeResult(line, new ArrayList<>(List.of(new WeResult.Line(message, true))),
            WeResult.Journal.NONE, 0);
    }

    /** A read-only query on the server thread; the future completes on the client thread. */
    private static <T> CompletableFuture<T> onServerQuery(Function<Player, T> body, T fallback) {
        Minecraft mc = Minecraft.getInstance();
        CompletableFuture<T> future = new CompletableFuture<>();
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            future.complete(fallback);
            return future;
        }
        UUID uuid = mc.player.getUUID();
        server.execute(() -> {
            T value = fallback;
            try {
                ServerPlayer serverPlayer = server.getPlayerList().getPlayer(uuid);
                if (serverPlayer != null) {
                    value = body.apply(WePlatform.player(serverPlayer));
                }
            } catch (Throwable t) {
                AxiomWorldEditGui.LOGGER.warn("WorldEdit tool query failed", t);
            }
            T done = value;
            mc.execute(() -> future.complete(done));
        });
        return future;
    }

    /**
     * World change: the captured tool belongs to the previous session. Transient client state goes with
     * it; the player picks the tool again for the new world. Call from the world-change reset.
     */
    public static void reset() {
        summary = null;
        hasSecondary = false;
        lastInfo = null;
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server != null) {
            server.execute(() -> {
                // An open stroke belongs to the previous world: drop its collected sessions
                // instead of pushing them into the new world's history.
                if (strokeOpen) {
                    Journal.discardMerge();
                    strokeOpen = false;
                    strokeVisited = null;
                    strokeModified = null;
                    strokeCaptured = null;
                    strokeAnchorFace = null;
                    strokeTreeAnchors = null;
                    strokeLastMessage = null;
                }
                tool = null;
                description = null;
                capturedThisRun = false;
            });
        }
    }
}
