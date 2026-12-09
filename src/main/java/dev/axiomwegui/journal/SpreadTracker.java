package dev.axiomwegui.journal;

import com.moulberry.axiom.world_modification.BlockBuffer;
import com.moulberry.axiom.world_modification.BlockOrBiomeBuffer;
import com.moulberry.axiom.world_modification.HistoryEntry;
import dev.axiomwegui.compat.McLevels;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Makes the scheduled server ticks after a WorldEdit edit (fluid flow, falling blocks, crops
 * growing...) fully undoable with Ctrl+Z, the same problem axiom-utilities solves for its own
 * strokes ({@code dev.axiomutilities.TickSpreadTracker}, read-only reference; this is an
 * independent implementation for the entries this addon pushes).
 *
 * <p>WorldEdit records only the blocks it places itself. When the placed water_source then flows,
 * or sand falls, on the following server ticks, those later changes never enter the edit's change
 * set, so they stay in the world after undoing — and flow back into the reverted area. This tracker
 * therefore keeps a session per pushed entry: the {@code ClientLevelMixin} reports every
 * server-verified block change that lands on the client, changes inside (or adjacent to) the
 * tracked zone are written into the entry's backwards/forwards buffers, and the zone grows along
 * the spread. Undo then reverts the whole waterfall; redo restores the final picture.
 *
 * <p>Compatibility with axiom-utilities: both mods hook {@code setServerVerifiedBlockState} with
 * their own capture slot (no shared state) and each writes only into its own entry's buffers.
 * axiom-utilities' cascade runs at {@code Dispatcher.push} HEAD; this addon's
 * journal bypasses {@code Dispatcher.push} (see {@code AxiomHistory}), so the two never cascade
 * over the same entry. If both sessions happen to be active and a position lies in both zones, it
 * is recorded into both entries with the same before/after pair; because undo is strictly LIFO
 * that stays consistent (the newer entry undoes first with the same states).
 *
 * <p>Client thread only (packet handling and the entry buffers live there). Idle ticks cost one
 * counter increment and one history-top identity check.
 */
public final class SpreadTracker {
    /** Defensive limit on the tracked spread of one history entry. */
    public static final int MAX_TRACKED_POSITIONS = 100_000;
    /** {@code Dispatcher.tick} calls without a tracked update before the session is dropped. */
    private static final int IDLE_TIMEOUT_TICKS = 100;

    private static final Direction[] DIRECTIONS = Direction.values();

    private SpreadTracker() {
    }

    /** Tracking session for one pushed history entry. */
    private static final class Session {
        final HistoryEntry<BlockOrBiomeBuffer> entry;
        final ClientLevel level;
        /** Every accepted position plus the entry's own positions and their six direct neighbours. */
        final LongOpenHashSet zone = new LongOpenHashSet(1024);
        int idleTicks;
        boolean overLimit;

        Session(HistoryEntry<BlockOrBiomeBuffer> entry, ClientLevel level) {
            this.entry = entry;
            this.level = level;
        }
    }

    private static Session active;

    /** Capture slot shared by the HEAD/TAIL injections of {@code setServerVerifiedBlockState}. */
    private static long capturedPos;
    private static BlockState capturedOldState;

    /**
     * Opens a tracking session for {@code entry} (replacing any previous one). The zone is seeded
     * with every position of the entry's forwards buffer plus its six direct neighbours — exactly
     * the area scheduled ticks can spread into first. Positions outside the world's build height
     * (inclusive bounds, {@code getMinY()} .. {@code getMaxY()}) are skipped: nothing there can
     * receive a server tick. Called on the client thread right where the entry is pushed into
     * Axiom's history.
     */
    public static void begin(HistoryEntry<BlockOrBiomeBuffer> entry) {
        if (entry == null || !AxiomHistory.isAvailable() || !dev.axiomwegui.GuiConfig.isJournalEnabled()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft == null ? null : minecraft.level;
        if (level == null) {
            return;
        }
        if (!(entry.forwards() instanceof BlockBuffer forwards)
            || !(entry.backwards() instanceof BlockBuffer)) {
            return;
        }
        int minY = McLevels.minY(level);
        int maxY = McLevels.maxY(level);
        Session session = new Session(entry, level);
        forwards.forEach((x, y, z, state) -> {
            if (session.zone.size() >= MAX_TRACKED_POSITIONS) {
                return;
            }
            if (y < minY || y > maxY) {
                return;
            }
            long self = BlockPos.asLong(x, y, z);
            session.zone.add(self);
            for (Direction direction : DIRECTIONS) {
                int ny = y + direction.getStepY();
                if (ny >= minY && ny <= maxY) {
                    session.zone.add(BlockPos.offset(self, direction));
                }
            }
        });
        active = session;
    }

    /** True while a session tracks server-side spread for the mixin gate. */
    public static boolean hasActiveSession() {
        return active != null;
    }

    /** HEAD of {@code setServerVerifiedBlockState}: remember the state about to be replaced. */
    public static void captureOldState(BlockPos pos, BlockState oldState) {
        capturedPos = pos.asLong();
        capturedOldState = oldState;
    }

    /** TAIL of {@code setServerVerifiedBlockState}: the captured old state for this position. */
    public static BlockState consumeCaptured(BlockPos pos) {
        BlockState oldState = capturedOldState;
        long captured = capturedPos;
        capturedPos = 0L;
        capturedOldState = null;
        return oldState != null && captured == pos.asLong() ? oldState : null;
    }

    /**
     * A server block update really landed in the world. If it belongs to the tracked spread,
     * record the pre-spread state for undo (where the entry has none yet) and the server state for
     * redo, and grow the zone.
     */
    public static void onServerBlockUpdate(ClientLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (oldState == null || oldState == newState) {
            return;
        }
        Session session = active;
        if (session == null || session.overLimit || level != session.level) {
            return;
        }
        // The entry may have been undone (or superseded by a redo-tail truncation) since it was
        // pushed: writing into a no-longer-top entry would corrupt a later redo.
        if (!isHistoryTop(session.entry)) {
            active = null;
            return;
        }
        BlockOrBiomeBuffer forwardsBuffer = session.entry.forwards();
        BlockOrBiomeBuffer backwardsBuffer = session.entry.backwards();
        if (!(forwardsBuffer instanceof BlockBuffer forwards)
            || !(backwardsBuffer instanceof BlockBuffer backwards)) {
            active = null;
            return;
        }
        long packed = pos.asLong();
        boolean tracked = session.zone.contains(packed);
        if (!tracked) {
            for (Direction direction : DIRECTIONS) {
                if (session.zone.contains(BlockPos.offset(packed, direction))) {
                    tracked = true;
                    break;
                }
            }
        }
        if (!tracked) {
            return;
        }
        session.idleTicks = 0;
        if (session.zone.size() >= MAX_TRACKED_POSITIONS) {
            session.overLimit = true;
            dev.axiomwegui.AxiomWorldEditGui.LOGGER.warn(
                "Spread tracking limit of {} blocks reached, stopping", MAX_TRACKED_POSITIONS);
            return;
        }
        if (backwards.get(pos.getX(), pos.getY(), pos.getZ()) == null) {
            backwards.set(pos.getX(), pos.getY(), pos.getZ(), oldState);
        }
        forwards.set(pos.getX(), pos.getY(), pos.getZ(), newState);
        session.zone.add(packed);
    }

    /** TAIL of {@code Dispatcher.tick}: housekeeping only — drop stale sessions. */
    public static void onClientTick() {
        Session session = active;
        if (session == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level != session.level || ++session.idleTicks > IDLE_TIMEOUT_TICKS
            || !isHistoryTop(session.entry)) {
            active = null;
        }
    }

    /** World change: the tracked entry and level belong to the previous world. */
    public static void reset() {
        active = null;
        capturedPos = 0L;
        capturedOldState = null;
    }

    /** True if {@code entry} is currently the top (last applied) block history entry. */
    private static boolean isHistoryTop(HistoryEntry<BlockOrBiomeBuffer> entry) {
        try {
            var history = dev.axiomwegui.mixin.DispatcherAccessor.axiomwegui$getHistory();
            if (history == null) {
                return true;
            }
            int position = history.getPosition();
            if (position < 0 || position >= history.getSize()) {
                return false;
            }
            return history.getHistoryEntry(position) == entry;
        } catch (Throwable t) {
            // The accessor is verified at startup by MixinPlugin; if it fails mid-session, keeping
            // the session is safer than dropping undo coverage silently on every tick.
            return true;
        }
    }

}
