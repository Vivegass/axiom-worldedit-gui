package dev.axiomwegui.we;

import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.math.BlockVector3;
//? if >=1.21.1 {
import com.sk89q.worldedit.session.Placement;
import com.sk89q.worldedit.session.PlacementType;
//?}
import net.minecraft.core.BlockPos;

/**
 * WorldEdit's session placement override, used for exactly one command at a time (the placement
 * target selector). WorldEdit 7.3 (MC 1.21.1) introduced the session {@code Placement} record;
 * WorldEdit 7.2.15 (MC 1.20.1) has no placement override at all, so {@link #apply} always returns
 * null there and {@link WePlatform#placementTargetSupported} keeps the UI from selecting a target.
 *
 * <p>On 1.20.1 the {@code Placement} type does not exist in WorldEdit, so every reference to it
 * stays inside the {@code >=1.21.1} branch: there {@code apply} returns the saved Placement and
 * {@code restore} takes it back, while below the return/parameter is a plain {@code Object} that
 * is always null. The callers use {@code var} and never name the type.</p>
 *
 * <p>The stored value can never be {@code PlacementType.HERE} ({@code setPlacement} rejects it and
 * a fresh session starts with {@code PLAYER}), but the checks keep a restore from ever throwing out
 * of the caller's finally block.</p>
 */
final class WePlacement {
    private WePlacement() {
    }

    /** Moves the session's placement to {@code target} and returns the placement to restore. */
    //? if >=1.21.1 {
    static Placement apply(BlockPos target, LocalSession session) {
        if (target == null) {
            return null;
        }
        Placement previous = session.getPlacement();
        if (previous != null && previous.placementType() != PlacementType.HERE) {
            session.setPlacement(new Placement(PlacementType.WORLD, BlockVector3.at(
                target.getX(), target.getY(), target.getZ())));
        }
        return previous;
    }

    /** Puts a saved placement back; a null (unavailable or not overridden) is a no-op. */
    static void restore(Placement placement, LocalSession session) {
        if (placement != null && placement.placementType() != PlacementType.HERE) {
            session.setPlacement(placement);
        }
    }
    //?} else {
    //static Object apply(BlockPos target, LocalSession session) {
    //    return null;
    //}
    //
    //static void restore(Object placement, LocalSession session) {
    //}
    //?}
}
