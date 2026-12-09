package dev.axiomwegui.selection;

import com.moulberry.axiom.buildertools.BuilderTool;
import com.moulberry.axiom.buildertools.BuilderToolManager;
import com.moulberry.axiom.buildertools.BuilderToolSelectionState;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.regions.selector.CuboidRegionSelector;
import com.sk89q.worldedit.world.World;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.Tr;
import dev.axiomwegui.we.CommandContext;
import dev.axiomwegui.we.SelectionState;
import dev.axiomwegui.we.Singleplayer;
import dev.axiomwegui.we.WePlatform;
import dev.axiomwegui.we.WeResult;
import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Keeps WorldEdit's selection equal to Axiom's, with Axiom as the source of truth.
 * <ul>
 *   <li>Axiom → WorldEdit: right before a command is sent (from the addon or the chat), the client thread
 *   publishes a copy of the Axiom selection if it changed; the server thread puts it into the session.</li>
 *   <li>WorldEdit → Axiom: after a command, if WorldEdit's selection changed (//expand, //shift, //chunk,
 *   //paste -s...), the new shape is sent back and becomes the Axiom selection.</li>
 *   <li>Axiom creative hotbar (builder tools, <em>outside</em> the editor) ↔ WorldEdit: the builder
 *   tools keep their selection in their own {@code BuilderToolSelectionState}, not in the editor's
 *   {@code Selection} buffer, so neither direction above sees it. Mutation hooks mark the hotbar
 *   selection dirty; {@link #tickHotbarSync()} (per client tick, editor closed or not) then pushes
 *   it into WorldEdit's session once per actual change, and a WorldEdit-side change is also applied
 *   to the active builder tool. Idle ticks only read the dirty flag.</li>
 * </ul>
 */
public final class SelectionSync {
    /** Largest WorldEdit selection turned into an exact Axiom voxel selection; bigger ones become a box. */
    private static final long MAX_RASTERIZE = 16_000_000L;

    /** Client → server. Set on the client thread, taken on the server thread. */
    private static volatile Snapshot pending = null;
    /** Client thread only: fingerprint of the Axiom selection that WorldEdit already has. */
    private static Fingerprint synced = null;

    /** Client thread: a builder-tool selection mutation happened since the last tick check. */
    private static volatile boolean hotbarDirty = false;
    /** Client thread only: fingerprint of the hotbar selection last pushed into WorldEdit. */
    private static HotbarFingerprint hotbarSynced = null;
    /** Client thread only: world the per-tick sync last ran in (reset detection outside the editor). */
    private static MinecraftServer tickServer = null;
    private static ClientLevel tickLevel = null;

    /** Cheap identity of a hotbar selection: bounds + set size (the set itself is a fresh copy per read). */
    private record HotbarFingerprint(BlockPos min, BlockPos max, long setCount, BlockPos setCenter) {
    }

    /**
     * {@code PositionSet.count()} was {@code int} in Axiom 6.1.5 and {@code long} in 6.2.0; resolved
     * by name once, like {@link #SIZE_METHOD}, so one binary runs on both.
     */
    private static final Method COUNT_METHOD = findCountMethod();

    private static Method findCountMethod() {
        try {
            return PositionSet.class.getMethod("count");
        } catch (ReflectiveOperationException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not find PositionSet.count()", e);
            return null;
        }
    }

    /** {@code PositionSet.addAABB} only exists in Axiom 6.2.0; resolved once, loop fallback below. */
    private static final Method ADD_AABB_METHOD = findAddAabbMethod();

    private static Method findAddAabbMethod() {
        try {
            return PositionSet.class.getMethod("addAABB", BlockPos.class, BlockPos.class);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** Adds every position of the box to the set (volume already bounded by the caller). */
    private static void addBox(PositionSet positions, BlockPos min, BlockPos max) {
        if (ADD_AABB_METHOD != null) {
            try {
                ADD_AABB_METHOD.invoke(positions, min, max);
                return;
            } catch (ReflectiveOperationException e) {
                AxiomWorldEditGui.LOGGER.warn("Could not add the box to the hotbar set", e);
            }
        }
        for (int x = min.getX(); x <= max.getX(); x++) {
            for (int y = min.getY(); y <= max.getY(); y++) {
                for (int z = min.getZ(); z <= max.getZ(); z++) {
                    positions.add(x, y, z);
                }
            }
        }
    }

    /** The position count of a set, on either Axiom version; -1 when unresolved. */
    private static long countOf(PositionSet positions) {
        if (positions == null || COUNT_METHOD == null) {
            return positions == null ? -1 : -1;
        }
        try {
            return ((Number) COUNT_METHOD.invoke(positions)).longValue();
        } catch (ReflectiveOperationException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not read the PositionSet count", e);
            return -1;
        }
    }

    /**
     * {@code SelectionBuffer.size()} was {@code int} in Axiom 6.1.5 and {@code long} in 6.2.0, so a direct
     * call would be binary-incompatible with one of them. Resolved by name once; works on both.
     */
    private static final Method SIZE_METHOD = findSizeMethod();

    private static Method findSizeMethod() {
        try {
            return SelectionBuffer.class.getMethod("size");
        } catch (ReflectiveOperationException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not find SelectionBuffer.size()", e);
            return null;
        }
    }

    /** The selection size, on either Axiom version; -1 if the size method could not be resolved. */
    public static long sizeOf(SelectionBuffer buffer) {
        if (SIZE_METHOD == null) {
            return -1;
        }
        try {
            return ((Number) SIZE_METHOD.invoke(buffer)).longValue();
        } catch (ReflectiveOperationException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not read the Axiom selection size", e);
            return -1;
        }
    }

    private SelectionSync() {
    }

    /** A copy of the Axiom selection that the server thread may read. {@code positions} is null for a box. */
    private record Snapshot(BlockPos min, BlockPos max, PositionSet positions) {
    }

    private record Fingerprint(int identity, long size, BlockPos min, BlockPos max) {
        static Fingerprint of(SelectionBuffer buffer) {
            return new Fingerprint(System.identityHashCode(buffer), sizeOf(buffer), buffer.min(), buffer.max());
        }
    }

    // ------------------------------------------------------------------ client thread

    /** Call on the client thread right before a WorldEdit command is sent. */
    public static void publish() {
        try {
            SelectionBuffer buffer = Selection.getSelectionBuffer();
            if (buffer == null || buffer.isEmpty()) {
                // Leave WorldEdit's own selection alone, so //pos1 + //pos2 typed in chat still work.
                return;
            }
            Fingerprint fingerprint = Fingerprint.of(buffer);
            if (fingerprint.equals(synced)) {
                return;
            }
            if (buffer instanceof SelectionBuffer.Set set) {
                pending = new Snapshot(buffer.min(), buffer.max(), set.selectionRegion.copyPositionSet());
            } else {
                pending = new Snapshot(buffer.min(), buffer.max(), null);
            }
            synced = fingerprint;
        } catch (RuntimeException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not read the Axiom selection", e);
        }
    }

    /** Forget everything when the world changes. */
    public static void reset() {
        pending = null;
        synced = null;
        hotbarDirty = false;
        hotbarSynced = null;
    }

    // ------------------------------------------------------------------ creative hotbar <-> WorldEdit

    /** Called from the builder-tool mutation hooks (client thread): the hotbar selection changed. */
    public static void markHotbarDirty() {
        hotbarDirty = true;
    }

    /**
     * Per client tick (editor open or closed): pushes a changed builder-tool selection into
     * WorldEdit's session. Idle ticks return after the dirty-flag read, with no allocation and no
     * Axiom calls; only an actual mutation makes the tick read the tool's restore record, fingerprint
     * it and queue one server task. World changes are also detected here, so state from the previous
     * world never syncs after a dimension change made outside the editor.
     */
    public static void tickHotbarSync() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.player == null) {
                return;
            }
            MinecraftServer server = mc.getSingleplayerServer();
            ClientLevel level = mc.level;
            if (server != tickServer || level != tickLevel) {
                tickServer = server;
                tickLevel = level;
                reset();
                if (server == null || level == null) {
                    return;
                }
            }
            if (!hotbarDirty) {
                return;
            }
            hotbarDirty = false;
            if (server == null || !Singleplayer.active() || !BuilderToolManager.isToolSlotActive()) {
                return;
            }
            BuilderTool tool = BuilderToolManager.getToolForIndex(BuilderToolManager.getToolSlotSelected());
            if (tool == null) {
                return;
            }
            BuilderToolSelectionState.Restore restore = tool.getSelectionRestore();
            if (restore == null) {
                return;
            }
            Snapshot snapshot = hotbarSnapshot(restore);
            if (snapshot == null) {
                return;
            }
            HotbarFingerprint fingerprint = new HotbarFingerprint(snapshot.min(), snapshot.max(),
                countOf(snapshot.positions()), restore.setCenter());
            if (fingerprint.equals(hotbarSynced)) {
                return;
            }
            hotbarSynced = fingerprint;
            pending = snapshot;
            UUID uuid = mc.player.getUUID();
            server.execute(() -> {
                try {
                    ServerPlayer serverPlayer = server.getPlayerList().getPlayer(uuid);
                    if (serverPlayer == null || !Singleplayer.active()) {
                        return;
                    }
                    var actor = WePlatform.player(serverPlayer);
                    applyPending(WorldEdit.getInstance().getSessionManager().get(actor), actor.getWorld());
                } catch (Throwable t) {
                    AxiomWorldEditGui.LOGGER.warn("Could not push the hotbar selection to WorldEdit", t);
                }
            });
        } catch (RuntimeException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not sync the hotbar selection", e);
        }
    }

    /**
     * The builder selection as a snapshot, mirroring {@code BuilderToolSelectionState
     * .createSelectionBuffer()}: the pos1–pos2 box unioned with the magic-select set when both are
     * present. Null for a partial selection (only one corner), which WorldEdit cannot use yet.
     */
    private static Snapshot hotbarSnapshot(BuilderToolSelectionState.Restore restore) {
        boolean hasBox = restore.pos1() != null && restore.pos2() != null;
        boolean hasSet = restore.set() != null && !restore.set().isEmpty();
        if (hasSet) {
            PositionSet positions = restore.set().copy();
            int[] bounds = setBounds(positions);
            BlockPos min = new BlockPos(bounds[0], bounds[1], bounds[2]);
            BlockPos max = new BlockPos(bounds[3], bounds[4], bounds[5]);
            if (hasBox) {
                BlockPos boxMin = minOf(restore.pos1(), restore.pos2());
                BlockPos boxMax = maxOf(restore.pos1(), restore.pos2());
                long volume = volumeOf(boxMin, boxMax);
                if (volume > MAX_RASTERIZE) {
                    // Union would rasterize an enormous box on the server; keep the exact set only
                    // when it stays bounded, otherwise fall back to the box like the shape limit does.
                    return new Snapshot(boxMin, boxMax, null);
                }
                addBox(positions, boxMin, boxMax);
                min = minOf(min, boxMin);
                max = maxOf(max, boxMax);
            }
            return new Snapshot(min, max, positions);
        }
        if (hasBox) {
            return new Snapshot(minOf(restore.pos1(), restore.pos2()), maxOf(restore.pos1(), restore.pos2()), null);
        }
        return null;
    }

    /** Component-wise minimum of two positions (older BlockPos builds have no min/max helpers). */
    private static BlockPos minOf(BlockPos a, BlockPos b) {
        return new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()),
            Math.min(a.getZ(), b.getZ()));
    }

    /** Component-wise maximum of two positions. */
    private static BlockPos maxOf(BlockPos a, BlockPos b) {
        return new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()),
            Math.max(a.getZ(), b.getZ()));
    }

    /** {minX,minY,minZ,maxX,maxY,maxZ} of a non-empty set, by one iteration. */
    private static int[] setBounds(PositionSet positions) {
        int[] bounds = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
            Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        positions.forEach((x, y, z) -> {
            if (x < bounds[0]) bounds[0] = x;
            if (y < bounds[1]) bounds[1] = y;
            if (z < bounds[2]) bounds[2] = z;
            if (x > bounds[3]) bounds[3] = x;
            if (y > bounds[4]) bounds[4] = y;
            if (z > bounds[5]) bounds[5] = z;
        });
        return bounds;
    }

    private static long volumeOf(BlockPos min, BlockPos max) {
        long dx = (long) max.getX() - min.getX() + 1;
        long dy = (long) max.getY() - min.getY() + 1;
        long dz = (long) max.getZ() - min.getZ() + 1;
        if (dx <= 0 || dy <= 0 || dz <= 0 || dx > MAX_RASTERIZE) {
            return Long.MAX_VALUE;
        }
        long area = dx * dy;
        return area > MAX_RASTERIZE / dz ? Long.MAX_VALUE : area * dz;
    }

    /**
     * WorldEdit → hotbar: applies a selection WorldEdit just changed to the active builder tool, so
     * the creative hotbar render follows {@code //pos1}/{@code //expand}/wand changes made in chat.
     * Client thread. Box-only tools (Erase) receive the bounding box; set-based tools also receive
     * the exact positions as their magic-select set. The synced fingerprint is set to the applied
     * shape so the next tick does not push the same selection straight back.
     */
    private static void applyToHotbarTool(Snapshot shape, BlockPos center) {
        try {
            if (!BuilderToolManager.isToolSlotActive()) {
                return;
            }
            BuilderTool tool = BuilderToolManager.getToolForIndex(BuilderToolManager.getToolSlotSelected());
            if (tool == null) {
                return;
            }
            PositionSet set = shape.positions() == null ? null : shape.positions().copy();
            tool.applySelectionRestore(new BuilderToolSelectionState.Restore(
                shape.min(), shape.max(), set, set == null ? null : center));
            hotbarSynced = new HotbarFingerprint(shape.min(), shape.max(), countOf(shape.positions()),
                set == null ? null : center);
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.warn("Could not apply WorldEdit's selection to the hotbar tool", t);
        }
    }

    private static void applyFromWorldEdit(SelectionBuffer buffer) {
        Selection.setBufferWithHistory(buffer);
        SelectionBuffer now = Selection.getSelectionBuffer();
        synced = now == null || now.isEmpty() ? null : Fingerprint.of(now);
        // WorldEdit just moved the selection itself; any hotbar fingerprint is stale until the
        // builder tool's new state is pushed (applyToHotbarTool re-syncs it when a tool is active).
        hotbarSynced = null;
        hotbarDirty = false;
    }

    // ------------------------------------------------------------------ server thread

    /** Before a command: put the pending Axiom selection into the session. Server thread. */
    public static void beforeCommand(LocalSession session, World world, CommandContext ctx) {
        applyPending(session, world);
        ctx.selectionBefore = SelectionState.of(session, world);
    }

    /** Puts the pending snapshot (editor publish or hotbar push) into the session. Server thread. */
    private static void applyPending(LocalSession session, World world) {
        Snapshot snapshot = pending;
        pending = null;
        if (snapshot == null) {
            return;
        }
        BlockVector3 min = BlockVector3.at(snapshot.min().getX(), snapshot.min().getY(), snapshot.min().getZ());
        BlockVector3 max = BlockVector3.at(snapshot.max().getX(), snapshot.max().getY(), snapshot.max().getZ());
        if (snapshot.positions() == null) {
            session.setRegionSelector(world, new CuboidRegionSelector(world, min, max));
        } else {
            session.setRegionSelector(world, new AxiomRegionSelector(world,
                new AxiomShapeRegion(world, snapshot.positions(), snapshot.min(), snapshot.max())));
        }
    }

    /** After a command: if WorldEdit changed the selection, send the new one to Axiom. Server thread. */
    public static void afterCommand(LocalSession session, World world, CommandContext ctx) {
        if (ctx.selectionBefore != null) {
            afterChange(session, world, ctx.selectionBefore, ctx);
        }
    }

    /** After anything that may have changed WorldEdit's selection (a command, a wand click). Server thread. */
    public static void afterChange(LocalSession session, World world, SelectionState before) {
        afterChange(session, world, before, null);
    }

    private static void afterChange(LocalSession session, World world, SelectionState before, CommandContext ctx) {
        SelectionState after = SelectionState.of(session, world);
        if (after.sameAs(before) || !after.defined()) {
            return;
        }
        Snapshot shape = toAxiom(after.region(), ctx);
        // Axiom's selection buffers own render resources, so they are built on the client thread.
        Minecraft.getInstance().execute(() -> {
            SelectionBuffer buffer = shape.positions() == null
                ? new SelectionBuffer.AABB(shape.min(), shape.max())
                : new SelectionBuffer.Set(new ChunkedBooleanRegion(shape.positions()));
            applyFromWorldEdit(buffer);
            // The same change also reaches the creative-hotbar builder tool when one is active, so
            // chat-made selections (//pos1, //expand, wand) show in the first-person hotbar render.
            applyToHotbarTool(shape, buffer.center());
        });
    }

    private static Snapshot toAxiom(Region region, CommandContext ctx) {
        BlockVector3 min = region.getMinimumPoint();
        BlockVector3 max = region.getMaximumPoint();
        BlockPos minPos = new BlockPos(min.getX(), min.getY(), min.getZ());
        BlockPos maxPos = new BlockPos(max.getX(), max.getY(), max.getZ());
        if (region instanceof CuboidRegion) {
            return new Snapshot(minPos, maxPos, null);
        }
        if (region.getVolume() > MAX_RASTERIZE) {
            if (ctx != null) ctx.lines.add(new WeResult.Line(Tr.t("selection.too_big_for_shape"), false));
            return new Snapshot(minPos, maxPos, null);
        }
        PositionSet positions = new PositionSet();
        if (region instanceof AxiomShapeRegion shape) {
            shape.forEachPosition(positions::add);
        } else {
            for (BlockVector3 v : region) {
                positions.add(v.getX(), v.getY(), v.getZ());
            }
        }
        if (positions.isEmpty()) {
            return new Snapshot(minPos, maxPos, null);
        }
        return new Snapshot(minPos, maxPos, positions);
    }
}
