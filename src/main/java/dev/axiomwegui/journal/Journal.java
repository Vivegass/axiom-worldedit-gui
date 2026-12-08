package dev.axiomwegui.journal;

import com.moulberry.axiom.world_modification.BiomeBuffer;
import com.moulberry.axiom.world_modification.BlockBuffer;
import com.moulberry.axiom.world_modification.BlockOrBiomeBuffer;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import com.moulberry.axiom.world_modification.HistoryEntry;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.coremc.internal.CoreMcWorld;
import com.sk89q.worldedit.coremc.internal.NBTConverter;
import com.sk89q.worldedit.fabric.FabricAdapter;
import com.sk89q.worldedit.history.change.BiomeChange3D;
import com.sk89q.worldedit.history.change.BlockChange;
import com.sk89q.worldedit.history.change.Change;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.util.concurrency.LazyReference;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.block.BaseBlock;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.GuiConfig;
import dev.axiomwegui.we.CommandContext;
import dev.axiomwegui.we.Singleplayer;
import dev.axiomwegui.we.WeResult;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.ByteArrayOutputStream;
import java.util.Iterator;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import org.enginehub.linbus.tree.LinCompoundTag;

/**
 * The shared undo history. When WorldEdit is about to remember an edit in its own history, the edit is
 * turned into an Axiom history entry instead, so Ctrl+Z and the History window in Axiom undo it.
 * Biome changes become an Axiom biome entry. Edits that touch entities stay in WorldEdit's history,
 * because Axiom's history cannot restore them.
 */
public final class Journal {
    private Journal() {
    }

    // ------------------------------------------------------------------ stroke merging & session tracking
    // Server thread only (every remember/createEditSession runs there).

    /** Sessions collected while a click-tool drag stroke merges into one history entry; null when idle. */
    private static java.util.List<EditSession> mergeSessions = null;

    /** Every session ever passed to {@code LocalSession.remember} on this thread (weak keys). */
    private static final java.util.Set<EditSession> REMEMBERED =
        java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    /** The session {@code LocalSession.createEditSession} built most recently on this thread. */
    private static final ThreadLocal<EditSession> LAST_CREATED = new ThreadLocal<>();

    /** Called from the {@code createEditSession} RETURN hook: the newest session on this thread. */
    public static void noteCreated(EditSession editSession) {
        if (editSession != null) {
            LAST_CREATED.set(editSession);
        }
    }

    /** The newest created session on this thread, forgotten. Used by the SinglePickaxe hook. */
    public static EditSession takeLastCreated() {
        EditSession editSession = LAST_CREATED.get();
        LAST_CREATED.remove();
        return editSession;
    }

    /** Called from the {@code remember} hook for every edit about to be remembered. */
    public static void noteRemembered(EditSession editSession) {
        if (editSession != null) {
            REMEMBERED.add(editSession);
        }
    }

    /** True if {@code LocalSession.remember} already ran for this session. */
    public static boolean wasRemembered(EditSession editSession) {
        return editSession != null && REMEMBERED.contains(editSession);
    }

    /** Opens stroke merging: {@code remember} calls are collected instead of pushed, until {@link #endMerge}. */
    public static void beginMerge() {
        mergeSessions = new java.util.ArrayList<>();
    }

    /** True while stroke merging collects sessions. */
    public static boolean isMerging() {
        return mergeSessions != null;
    }

    /** Drops a collected stroke without recording anything (world change mid-stroke). */
    public static void discardMerge() {
        mergeSessions = null;
    }

    /**
     * Closes stroke merging and pushes the collected sessions as ONE Axiom history entry (the drag
     * stroke is one Ctrl+Z step). {@code capturedBefore} holds the before-states {@code WorldCapture}
     * recorded for blocks changed outside WorldEdit during the stroke (neighbour updates, item
     * effects); positions the change sets already know keep their change-set pair. If any session
     * cannot be merged (entities, missing before-blocks), every session falls back to being
     * remembered on its own — merged ones individually through this journal, entity ones in
     * WorldEdit's own history. Server thread; a {@code CommandContext} should be current.
     *
     * @return true if one merged entry was pushed
     */
    public static boolean endMerge(LocalSession owner, ServerLevel level,
                                   Long2ObjectLinkedOpenHashMap<BlockState> capturedBefore) {
        java.util.List<EditSession> sessions = mergeSessions;
        mergeSessions = null;
        if (sessions == null || sessions.isEmpty()) {
            return false;
        }
        CommandContext ctx = CommandContext.current();
        try {
            Long2ObjectLinkedOpenHashMap<BaseBlock[]> changes = new Long2ObjectLinkedOpenHashMap<>();
            Long2ObjectLinkedOpenHashMap<BiomeType[]> biomes = new Long2ObjectLinkedOpenHashMap<>();
            for (EditSession session : sessions) {
                Collected collected = collect(session);
                if (collected.bad()) {
                    // One unmergeable session: give every session its individual remember back.
                    for (EditSession each : sessions) {
                        try {
                            owner.remember(each);
                        } catch (Throwable t) {
                            AxiomWorldEditGui.LOGGER.warn("Could not remember a stroke session individually", t);
                        }
                    }
                    return false;
                }
                // Chronological merge: the first session's before and the last session's after win.
                for (Long2ObjectLinkedOpenHashMap.Entry<BaseBlock[]> entry : collected.changes().long2ObjectEntrySet()) {
                    BaseBlock[] pair = changes.get(entry.getLongKey());
                    if (pair == null) {
                        changes.put(entry.getLongKey(), entry.getValue().clone());
                    } else {
                        pair[1] = entry.getValue()[1];
                    }
                }
                for (Long2ObjectLinkedOpenHashMap.Entry<BiomeType[]> entry : collected.biomes().long2ObjectEntrySet()) {
                    BiomeType[] pair = biomes.get(entry.getLongKey());
                    if (pair == null) {
                        biomes.put(entry.getLongKey(), entry.getValue().clone());
                    } else {
                        pair[1] = entry.getValue()[1];
                    }
                }
            }
            return pushCollected(changes, biomes, ctx, level, capturedBefore);
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.error("Could not merge a tool stroke into one history entry; sessions stay unrecorded", t);
            if (ctx != null) {
                ctx.journal = WeResult.Journal.WORLDEDIT;
            }
            return false;
        }
    }

    /** One edit session read into before/after pairs; {@code bad} means "keep it out of Axiom history". */
    private record Collected(Long2ObjectLinkedOpenHashMap<BaseBlock[]> changes,
                             Long2ObjectLinkedOpenHashMap<BiomeType[]> biomes, boolean bad) {
    }

    /**
     * Reads one session's change set. WorldEdit's default change set (BlockOptimizedHistory) keeps
     * old and new blocks in separate lists: the forward iterator only knows the new block of each
     * position and the backward iterator only the old one (both sides of each BlockChange hold the
     * same block). So "after" is read going forward (the last write wins) and "before" going
     * backward (the earliest write wins). Biomes are stored per 4x4x4 cell; WorldEdit records them
     * per block, keyed by cell with the earliest old and latest new biome.
     */
    private static Collected collect(EditSession editSession) {
        editSession.flushSession();
        Long2ObjectLinkedOpenHashMap<BaseBlock[]> changes = new Long2ObjectLinkedOpenHashMap<>();
        Long2ObjectLinkedOpenHashMap<BiomeType[]> biomes = new Long2ObjectLinkedOpenHashMap<>();
        Iterator<Change> forward = editSession.getChangeSet().forwardIterator();
        while (forward.hasNext()) {
            Change change = forward.next();
            if (change instanceof BiomeChange3D biome) {
                BlockVector3 p = biome.position();
                long key = BlockPos.asLong(p.x() >> 2, p.y() >> 2, p.z() >> 2);
                BiomeType[] pair = biomes.get(key);
                if (pair == null) {
                    biomes.put(key, new BiomeType[] {biome.previous(), biome.current()});
                } else {
                    pair[1] = biome.current();
                }
                continue;
            }
            if (!(change instanceof BlockChange block)) {
                // Entities: Axiom's history cannot restore them.
                return new Collected(changes, biomes, true);
            }
            BlockVector3 p = block.position();
            long key = BlockPos.asLong(p.x(), p.y(), p.z());
            BaseBlock[] pair = changes.get(key);
            if (pair == null) {
                changes.put(key, new BaseBlock[] {null, block.current()});
            } else {
                pair[1] = block.current();
            }
        }
        Iterator<Change> backward = editSession.getChangeSet().backwardIterator();
        while (backward.hasNext()) {
            if (backward.next() instanceof BlockChange block) {
                BlockVector3 p = block.position();
                BaseBlock[] pair = changes.get(BlockPos.asLong(p.x(), p.y(), p.z()));
                if (pair != null) {
                    pair[0] = block.previous();
                }
            }
        }
        for (BaseBlock[] pair : changes.values()) {
            if (pair[0] == null) {
                AxiomWorldEditGui.LOGGER.warn("WorldEdit's history has no old block for a change; keeping the edit in WorldEdit's history");
                return new Collected(changes, biomes, true);
            }
        }
        return new Collected(changes, biomes, false);
    }

    /**
     * Pushes one Axiom history entry from capture content alone: blocks a command (or session-less
     * path) changed entirely outside any WorldEdit edit session, with the after-state read from the
     * world. Used for {@code //feature}/{@code //structure} generation that bypasses the edit
     * session, and for leftovers after the command's own remember. Server thread.
     *
     * @return true if a non-empty entry was pushed
     */
    public static boolean pushCapturedOnly(CommandContext ctx, ServerLevel level,
                                           Long2ObjectLinkedOpenHashMap<BlockState> capturedBefore) {
        if (!GuiConfig.isJournalEnabled() || !AxiomHistory.isAvailable() || !Singleplayer.active()) {
            return false;
        }
        try {
            return pushCollected(new Long2ObjectLinkedOpenHashMap<>(), new Long2ObjectLinkedOpenHashMap<>(),
                ctx, level, capturedBefore);
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.warn("Could not record generated blocks into the Axiom history", t);
            return false;
        }
    }

    /**
     * Turns before/after pairs into Axiom history entries and pushes them on the client thread.
     * {@code capturedBefore} (nullable) adds positions changed outside WorldEdit while a
     * {@code WorldCapture} ran — their after-state is read from {@code level} now.
     *
     * @return true if everything went to the Axiom history
     */
    private static boolean pushCollected(Long2ObjectLinkedOpenHashMap<BaseBlock[]> changes,
                                         Long2ObjectLinkedOpenHashMap<BiomeType[]> biomes,
                                         CommandContext ctx, ServerLevel level,
                                         Long2ObjectLinkedOpenHashMap<BlockState> capturedBefore) {
        FabricAdapter adapter = FabricAdapter.get();
        int captured = 0;
        if (level != null && capturedBefore != null) {
            for (Long2ObjectLinkedOpenHashMap.Entry<BlockState> entry : capturedBefore.long2ObjectEntrySet()) {
                long key = entry.getLongKey();
                if (changes.containsKey(key)) {
                    continue;
                }
                BlockState now = level.getBlockState(BlockPos.of(key));
                if (!now.equals(entry.getValue())) {
                    changes.put(key, new BaseBlock[] {
                        adapter.fromNativeBlockState(entry.getValue()).toBaseBlock(),
                        adapter.fromNativeBlockState(now).toBaseBlock()});
                    captured++;
                }
            }
        }
        if (changes.isEmpty() && biomes.isEmpty()) {
            return false;
        }
        HistoryEntry<BlockOrBiomeBuffer> biomeEntry = biomes.isEmpty() ? null : biomeEntry(biomes, ctx);
        if (changes.isEmpty()) {
            if (ctx != null) {
                ctx.journal = WeResult.Journal.AXIOM;
                ctx.journaledBlocks += biomes.size();
            }
            Minecraft.getInstance().execute(() -> AxiomHistory.push(biomeEntry));
            return true;
        }
        BlockBuffer forwards = new BlockBuffer();
        BlockBuffer backwards = new BlockBuffer();
        ByteArrayOutputStream scratch = new ByteArrayOutputStream();
        long first = changes.firstLongKey();
        for (Long2ObjectLinkedOpenHashMap.Entry<BaseBlock[]> entry : changes.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);
            put(backwards, x, y, z, entry.getValue()[0], adapter, scratch);
            put(forwards, x, y, z, entry.getValue()[1], adapter, scratch);
        }
        int reshaped = 0;
        for (Long2ObjectLinkedOpenHashMap.Entry<BlockState[]> entry
            : neighbourShapes(level, changes, adapter).long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);
            backwards.set(x, y, z, entry.getValue()[0]);
            forwards.set(x, y, z, entry.getValue()[1]);
            reshaped++;
        }

        String command = ctx != null ? ctx.command : null;
        String description = "WorldEdit" + (command == null ? "" : ": " + shorten(command));
        BlockPos origin = BlockPos.of(first);
        HistoryEntry<BlockOrBiomeBuffer> historyEntry = new HistoryEntry<>(forwards, backwards, origin, description,
            HistoryEntry.MODIFIER_CAN_BE_UNDONE_INGAME);
        int count = changes.size() + reshaped;
        if (ctx != null) {
            ctx.journal = WeResult.Journal.AXIOM;
            ctx.journaledBlocks += count;
        }
        Minecraft.getInstance().execute(() -> {
            AxiomHistory.push(historyEntry);
            // Scheduled server ticks (water, falling sand) spread after this push; track them into
            // the same entry so Ctrl+Z reverts the spread too (see SpreadTracker).
            SpreadTracker.begin(historyEntry);
            if (biomeEntry != null) {
                // Blocks and biomes are separate Axiom history entries; undoing all of it takes two steps.
                AxiomHistory.push(biomeEntry);
            }
        });
        return true;
    }

    /** The native level behind an edit session's world, or null for non-Minecraft worlds. */
    private static ServerLevel levelOf(EditSession editSession) {
        return editSession.getWorld() instanceof CoreMcWorld world ? world.getWorld() : null;
    }

    /**
     * Called on the server thread from {@code LocalSession.remember}. Returns true if the edit went to
     * the Axiom history, in which case WorldEdit must not remember it. While a click-tool stroke
     * merges, the session is only collected (see {@link #endMerge}); the true keeps WorldEdit from
     * remembering every dab separately.
     *
     * <p>An empty session with a running {@link WorldCapture} is still worth recording: commands such
     * as {@code //feature} ({@code ore_*}) and {@code //structure} can change the world entirely
     * outside their edit session — the features write into chunk sections directly (MC 26.3
     * bytecode), so the change set stays empty while the capture holds every before-state. Those
     * captures become their own Axiom history entry here.</p>
     */
    public static boolean tryRecord(EditSession editSession) {
        if (!GuiConfig.isJournalEnabled() || !AxiomHistory.isAvailable() || !Singleplayer.active()) {
            return false;
        }
        CommandContext ctx = CommandContext.current();
        if (isMerging()) {
            if (editSession.size() == 0) {
                return true;
            }
            mergeSessions.add(editSession);
            if (ctx != null) {
                ctx.journal = WeResult.Journal.AXIOM;
            }
            return true;
        }
        if (editSession.size() == 0) {
            if (WorldCapture.isActive() && !WorldCapture.wasConsumed()) {
                // Blocks changed outside the edit (feature/structure generation): one entry from the
                // capture alone. WorldEdit's remember would ignore an empty session anyway.
                WorldCapture.markConsumed();
                try {
                    return pushCollected(new Long2ObjectLinkedOpenHashMap<>(),
                        new Long2ObjectLinkedOpenHashMap<>(), ctx, levelOf(editSession),
                        WorldCapture.snapshotBefore());
                } catch (Throwable t) {
                    AxiomWorldEditGui.LOGGER.error("Could not record the blocks a command generated outside WorldEdit", t);
                    if (ctx != null) {
                        ctx.journal = WeResult.Journal.WORLDEDIT;
                    }
                    return false;
                }
            }
            return false;
        }
        try {
            Collected collected = collect(editSession);
            if (collected.bad()) {
                if (ctx != null) {
                    ctx.journal = WeResult.Journal.WORLDEDIT;
                }
                return false;
            }
            // A WorldCapture may be running around this very remember (a click tool): the flush in
            // collect() just applied the edit to the world, so neighbour updates and other blocks
            // changed outside WorldEdit are recorded in the capture; take them along. The brush
            // backend ends its capture before remembering, so its stroke is not double-counted.
            Long2ObjectLinkedOpenHashMap<BlockState> captured = null;
            if (WorldCapture.isActive()) {
                WorldCapture.markConsumed();
                captured = WorldCapture.snapshotBefore();
            }
            return pushCollected(collected.changes(), collected.biomes(), ctx, levelOf(editSession), captured);
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.error("Could not move a WorldEdit edit into the Axiom history; it stays in WorldEdit's", t);
            if (ctx != null) {
                ctx.journal = WeResult.Journal.WORLDEDIT;
            }
            return false;
        }
    }

    private static void put(BlockBuffer buffer, int x, int y, int z, BaseBlock block, FabricAdapter adapter,
                            ByteArrayOutputStream scratch) {
        BlockState state = adapter.toNativeBlockState(block.toImmutableState());
        buffer.set(x, y, z, state);
        LazyReference<LinCompoundTag> nbt = block.getNbtReference();
        if (nbt != null) {
            LinCompoundTag value = nbt.getValue();
            if (value != null) {
                CompoundTag tag = NBTConverter.toNative(value);
                // Axiom stores only the block entity's own data, like a schematic does.
                for (String key : new String[] {"id", "Id", "x", "y", "z", "Pos", "keepPacked"}) {
                    tag.remove(key);
                }
                scratch.reset();
                buffer.putBlockEntity(x, y, z, CompressedBlockEntity.compress(tag, scratch));
            }
        }
    }

    /** Edits larger than this skip the neighbour check below; it reads six neighbours per changed block. */
    private static final int MAX_NEIGHBOUR_CHECK = 500_000;
    private static final Direction[] DIRECTIONS = Direction.values();

    /**
     * Blocks next to the edit that Minecraft changed by itself when the edit was placed: grass turning snowy
     * under new snow, fences and panes connecting, stairs changing shape. WorldEdit does not record those, and
     * Axiom's undo places blocks without such updates, so undo would leave them changed. For each neighbour
     * the state it had before is worked out by updating its shape against the old blocks next to it.
     *
     * <p>A neighbour is only taken if its current state is exactly what the new blocks next to it make it,
     * so blocks the player left unconnected on purpose (placed without updates) are not touched.
     *
     * @return position to {before, after}
     */
    private static Long2ObjectLinkedOpenHashMap<BlockState[]> neighbourShapes(
            ServerLevel level, Long2ObjectLinkedOpenHashMap<BaseBlock[]> changes, FabricAdapter adapter) {
        Long2ObjectLinkedOpenHashMap<BlockState[]> out = new Long2ObjectLinkedOpenHashMap<>();
        if (level == null || changes.size() > MAX_NEIGHBOUR_CHECK) {
            return out;
        }
        RandomSource random = RandomSource.create();
        LongOpenHashSet checked = new LongOpenHashSet();
        BlockPos.MutableBlockPos neighbour = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
        it.unimi.dsi.fastutil.longs.LongIterator keyIterator = changes.keySet().iterator();
        while (keyIterator.hasNext()) {
            BlockPos changed = BlockPos.of(keyIterator.nextLong());
            for (Direction direction : DIRECTIONS) {
                neighbour.setWithOffset(changed, direction);
                long neighbourKey = neighbour.asLong();
                if (changes.containsKey(neighbourKey) || !checked.add(neighbourKey)) {
                    continue;
                }
                BlockState current = level.getBlockState(neighbour);
                if (current.isAir()) {
                    continue;
                }
                BlockState before = current;
                BlockState expected = current;
                for (Direction towards : DIRECTIONS) {
                    next.setWithOffset(neighbour, towards);
                    BaseBlock[] pair = changes.get(next.asLong());
                    if (pair == null) {
                        continue;
                    }
                    BlockState old = adapter.toNativeBlockState(pair[0].toImmutableState());
                    BlockState now = adapter.toNativeBlockState(pair[1].toImmutableState());
                    BlockPos fixed = neighbour.immutable();
                    before = before.updateShape(level, level, fixed, towards, next.immutable(), old, random);
                    expected = expected.updateShape(level, level, fixed, towards, next.immutable(), now, random);
                }
                if (!before.equals(current) && expected.equals(current)) {
                    out.put(neighbourKey, new BlockState[] {before, current});
                }
            }
        }
        return out;
    }

    private static HistoryEntry<BlockOrBiomeBuffer> biomeEntry(Long2ObjectLinkedOpenHashMap<BiomeType[]> biomes,
                                                               CommandContext ctx) {
        BiomeBuffer forwards = new BiomeBuffer();
        BiomeBuffer backwards = new BiomeBuffer();
        for (Long2ObjectLinkedOpenHashMap.Entry<BiomeType[]> entry : biomes.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            int x = BlockPos.getX(key);
            int y = BlockPos.getY(key);
            int z = BlockPos.getZ(key);
            backwards.set(x, y, z, biomeKey(entry.getValue()[0]));
            forwards.set(x, y, z, biomeKey(entry.getValue()[1]));
        }
        long first = biomes.firstLongKey();
        BlockPos origin = new BlockPos(BlockPos.getX(first) << 2, BlockPos.getY(first) << 2, BlockPos.getZ(first) << 2);
        String command = ctx != null ? ctx.command : null;
        String description = "WorldEdit biomes" + (command == null ? "" : ": " + shorten(command));
        return new HistoryEntry<>(forwards, backwards, origin, description, HistoryEntry.MODIFIER_CAN_BE_UNDONE_INGAME);
    }

    private static ResourceKey<Biome> biomeKey(BiomeType biome) {
        return ResourceKey.create(Registries.BIOME, Identifier.parse(biome.id()));
    }

    private static String shorten(String command) {
        return command.length() <= 48 ? command : command.substring(0, 45) + "...";
    }
}
