package dev.axiomwegui.journal;

import com.moulberry.axiom.world_modification.BlockOrBiomeBuffer;
import com.moulberry.axiom.world_modification.Dispatcher;
import com.moulberry.axiom.world_modification.HistoryBuffer;
import com.moulberry.axiom.world_modification.HistoryEntry;
import com.moulberry.axiom.world_modification.HistoryIO;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.mixin.DispatcherAccessor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;

/**
 * Adds an entry to Axiom's block history without applying it again: the blocks are already in the world,
 * WorldEdit put them there. This is what {@code Dispatcher.push} does, minus the {@code apply} call.
 * Client thread only.
 */
public final class AxiomHistory {
    private static boolean available = true;

    private AxiomHistory() {
    }

    /** False if the Axiom internals the journal relies on were not found; the journal then turns itself off. */
    public static boolean isAvailable() {
        return available;
    }

    // The history file path changed shape between Axiom versions, so it is read reflectively (both
    // versions are unnamed modules, so setAccessible works): 6.2.0 keeps a cached private static
    // Dispatcher.activeHistoryPath (null when no history identifier is active); 6.1.5 computed it in
    // the private static Dispatcher.getHistoryPath(), gated on the public String historyIdentifier.
    private static final Field ACTIVE_HISTORY_PATH = findField("activeHistoryPath");
    private static final Field HISTORY_IDENTIFIER = findField("historyIdentifier");
    private static final Method GET_HISTORY_PATH = findMethod("getHistoryPath");

    private static Field findField(String name) {
        try {
            Field field = Dispatcher.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static Method findMethod(String name) {
        try {
            Method method = Dispatcher.class.getDeclaredMethod(name);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** The active history file, or null when Axiom has no history identifier (nothing to persist to). */
    private static Path historyPath() {
        try {
            if (ACTIVE_HISTORY_PATH != null) {
                return (Path) ACTIVE_HISTORY_PATH.get(null);
            }
            if (HISTORY_IDENTIFIER != null && HISTORY_IDENTIFIER.get(null) != null && GET_HISTORY_PATH != null) {
                return (Path) GET_HISTORY_PATH.invoke(null);
            }
            return null;
        } catch (ReflectiveOperationException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not read the Axiom history path", e);
            return null;
        }
    }

    public static void push(HistoryEntry<BlockOrBiomeBuffer> entry) {
        try {
            DispatcherAccessor.axiomwegui$applyPendingHistory();
            HistoryBuffer<BlockOrBiomeBuffer> history = DispatcherAccessor.axiomwegui$getHistory();
            int oldSize = history.getSize();
            history.push(entry);
            Path historyPath = historyPath();
            if (historyPath != null) {
                HistoryIO.pushEntry(historyPath, entry, history.getPosition(), oldSize);
            }
            Dispatcher.clearActiveSelectionHistory();
            MixinPlugin.mark("journal");
        } catch (Throwable t) {
            available = false;
            MixinPlugin.degrade("journal", t);
            AxiomWorldEditGui.LOGGER.error("Could not add a WorldEdit edit to the Axiom history; turning the shared history off", t);
        }
    }
}
