package dev.axiomwegui.journal;

import dev.axiomwegui.GuiConfig;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Notes the old state of every block a level changes while capturing is on (server thread only).
 *
 * <p>WorldEdit's item brush uses the item on the world directly, like a player would: bone meal growing
 * grass and flowers, saplings growing into trees. Those blocks never pass through WorldEdit's edit, so
 * nothing could undo them. The brush backend captures them here and adds them to the stroke's edit.
 *
 * <p>The same capture also covers world generation writes that bypass {@code Level.setBlock} entirely:
 * {@code OreFeature} and friends write straight into {@code LevelChunkSection} through a
 * {@code BulkSectionAccess} (bytecode-verified for MC 26.3), which no change set records and no client
 * update packet announces — that is why {@code //feature ore_*} ores were invisible until a neighbour
 * update and missing from Ctrl+Z. {@code BulkSectionAccessMixin} anchors every section it hands out to
 * its {@code SectionPos}, {@code LevelChunkSectionMixin} reports the section writes through
 * {@link #afterSectionWrite}, the before-states land in the same map as every other capture, and the
 * touched positions are remembered in {@link #dirty} so {@link #end()} can send the missing
 * {@code ServerChunkCache.blockChanged} notifications the moment the capture closes.
 */
public final class WorldCapture {
    /** Cheap check for every setBlock in the game; only true while a capture runs. */
    private static volatile boolean active = false;
    /** True once the journal folded the snapshot into a history entry (avoids a second push). */
    private static volatile boolean consumed = false;
    private static Level level = null;
    private static Thread owner = null;
    private static Long2ObjectLinkedOpenHashMap<BlockState> before = null;
    /** Positions written directly into chunk sections during the capture (need a blockChanged). */
    private static final LongOpenHashSet dirty = new LongOpenHashSet();
    /**
     * LevelChunkSection identity to the SectionPos it was handed out for (BulkSectionAccessMixin).
     * Reference-keyed (== comparison), primitive values; cleared with the capture. A ThreadLocal
     * because the section mixin also fires on world-generation worker threads while a server-thread
     * capture is active: their sections are never anchored, so their writes are skipped with one
     * empty-map check, and nobody races on the map.
     */
    private static final ThreadLocal<Reference2LongOpenHashMap<LevelChunkSection>> SECTION_ANCHORS =
        ThreadLocal.withInitial(Reference2LongOpenHashMap::new);

    private WorldCapture() {
    }

    public static void begin(Level target) {
        level = target;
        owner = Thread.currentThread();
        before = new Long2ObjectLinkedOpenHashMap<>();
        dirty.clear();
        SECTION_ANCHORS.get().clear();
        consumed = false;
        active = true;
    }

    /** Ends the capture: position to the state the block had before the first change. */
    public static Long2ObjectLinkedOpenHashMap<BlockState> end() {
        active = false;
        notifyDirty();
        Long2ObjectLinkedOpenHashMap<BlockState> out = before;
        before = null;
        level = null;
        owner = null;
        return out == null ? new Long2ObjectLinkedOpenHashMap<>() : out;
    }

    /** True while a capture runs on some thread; the journal checks this before taking a snapshot. */
    public static boolean isActive() {
        return active;
    }

    /** True when the journal still has to fold this capture (the click/brush backends consume it themselves). */
    public static boolean wasConsumed() {
        return consumed;
    }

    /** Called by the journal right after it folded the live snapshot into a history entry. */
    public static void markConsumed() {
        consumed = true;
    }

    /**
     * True when a capture should keep before-states at all: without the shared history they would
     * only ever be thrown away. The dirty set (client updates) is tracked regardless.
     */
    static boolean journalActive() {
        return GuiConfig.isJournalEnabled() && AxiomHistory.isAvailable();
    }

    /**
     * The live before-map of the running capture (empty when none runs). Same-thread contract: the
     * journal reads it on the server thread while the capture is still open — every {@code setBlock}
     * that bypassed WorldEdit up to this moment (neighbour updates of the flush the journal just did,
     * items growing blocks, ...) is already recorded in it.
     */
    public static Long2ObjectLinkedOpenHashMap<BlockState> snapshotBefore() {
        if (!active || before == null) {
            return new Long2ObjectLinkedOpenHashMap<>();
        }
        return before;
    }

    /** Called from the start of {@code Level.setBlock}. */
    public static void beforeSetBlock(Level changed, BlockPos pos) {
        if (!active || changed != level || Thread.currentThread() != owner || !journalActive()) {
            return;
        }
        long key = pos.asLong();
        if (!before.containsKey(key)) {
            before.put(key, changed.getBlockState(pos));
        }
    }

    /**
     * Called from the tail of {@code BulkSectionAccess.getSection}: remembers which section of the
     * world the handed-out section object belongs to, so the raw {@code LevelChunkSection.setBlockState}
     * writes of features can later be located. No-op when no capture runs or the section is null.
     */
    public static void noteSection(LevelChunkSection section, BlockPos pos) {
        if (!active || section == null) {
            return;
        }
        long key = SectionPos.asLong(pos);
        Reference2LongOpenHashMap<LevelChunkSection> anchors = SECTION_ANCHORS.get();
        if (!anchors.containsKey(section)) {
            anchors.put(section, key);
        }
    }

    /**
     * Called from the tail of {@code LevelChunkSection.setBlockState(x, y, z, state, locked)}: records
     * the change if the written section belongs to an anchored access of the running capture. The
     * before-state goes into the capture map (undo), the position into the dirty set (client update).
     */
    public static void afterSectionWrite(LevelChunkSection section, int x, int y, int z,
                                         BlockState oldState, BlockState newState) {
        if (!active) {
            return;
        }
        Reference2LongOpenHashMap<LevelChunkSection> anchors = SECTION_ANCHORS.get();
        if (anchors.isEmpty()) {
            return;
        }
        if (!anchors.containsKey(section)) {
            return;
        }
        long anchor = anchors.getLong(section);
        SectionPos sectionPos = SectionPos.of(anchor);
        BlockPos pos = new BlockPos(sectionPos.getX() * 16 + x, sectionPos.getY() * 16 + y,
            sectionPos.getZ() * 16 + z);
        if (oldState != null && oldState != newState) {
            dirty.add(pos.asLong());
        }
        if (journalActive() && oldState != null) {
            long key = pos.asLong();
            if (!before.containsKey(key)) {
                before.put(key, oldState);
            }
        }
    }

    /**
     * Announces the section-direct writes to the client: {@code ChunkHolder.blockChanged} queues a
     * {@code ClientboundSectionBlocksUpdatePacket} for each touched section, exactly what vanilla's
     * {@code Level.setBlock} does through {@code sendBlockUpdated}. Runs on the server thread, right
     * before the capture closes — the world already holds the final states.
     */
    private static void notifyDirty() {
        if (dirty.isEmpty()) {
            return;
        }
        ServerLevel serverLevel = level instanceof ServerLevel server ? server : null;
        LongOpenHashSet positions = new LongOpenHashSet(dirty);
        dirty.clear();
        if (serverLevel == null) {
            return;
        }
        try {
            it.unimi.dsi.fastutil.longs.LongIterator iterator = positions.iterator();
            while (iterator.hasNext()) {
                serverLevel.getChunkSource().blockChanged(BlockPos.of(iterator.nextLong()));
            }
        } catch (Throwable t) {
            dev.axiomwegui.AxiomWorldEditGui.LOGGER.warn("Could not send block updates for generated blocks", t);
        }
    }
}
