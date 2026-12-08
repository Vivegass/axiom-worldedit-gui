package dev.axiomwegui.mixin;

import com.moulberry.axiom.world_modification.BlockOrBiomeBuffer;
import com.moulberry.axiom.world_modification.Dispatcher;
import com.moulberry.axiom.world_modification.HistoryBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Reaches Axiom's private block history, used by the shared undo history. The history file path is not
 * here: Axiom 6.2.0 removed the {@code getHistoryPath()} method this used to invoke (it now keeps a
 * cached {@code activeHistoryPath} field computed from a {@code HistoryIdentifier}), so
 * {@code AxiomHistory} reads the path reflectively, which works on both versions.
 */
@Mixin(value = Dispatcher.class, remap = false)
public interface DispatcherAccessor {
    @Accessor(value = "history", remap = false)
    static HistoryBuffer<BlockOrBiomeBuffer> axiomwegui$getHistory() {
        throw new AssertionError();
    }

    @Invoker(value = "applyPendingHistory", remap = false)
    static void axiomwegui$applyPendingHistory() {
        throw new AssertionError();
    }
}
