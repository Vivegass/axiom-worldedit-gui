package dev.axiomwegui.we;

import com.moulberry.axiom.RayCaster;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.tools.Tool;
import dev.axiomwegui.AxiomWorldEditGui;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;

/**
 * Where radius WorldEdit commands ({@code /drain}, {@code /fill}, {@code /cone}...) act. The Axiom editor
 * keeps the ServerPlayer frozen away from the camera, so such commands would target the frozen body. The
 * target is chosen in OperationsWindow, resolved here on the client thread into an immutable
 * {@link BlockPos}, and handed to {@link DirectBackend}, which applies it on the integrated-server thread
 * as a temporary WorldEdit {@code session.Placement} around exactly one command.
 */
public final class PlacementTarget {
    /** CAMERA: the block under the editor camera's crosshair. SELECTION: the selection's minimum corner (pos1). PLAYER: WorldEdit's own behaviour. */
    public enum Mode { CAMERA, SELECTION, PLAYER }

    private static volatile Mode mode = Mode.CAMERA;
    /** Client thread only. The target of the last {@link #get()}, kept for display; null = no override. */
    private static volatile BlockPos lastTarget = null;

    private PlacementTarget() {
    }

    /** The currently chosen mode. Set on the client thread (UI), read on the client thread. */
    public static Mode mode() {
        return mode;
    }

    /** Chooses the mode. Client thread (the OperationsWindow selector). */
    public static void setMode(Mode newMode) {
        mode = Objects.requireNonNull(newMode);
    }

    /**
     * Resolves the current target on the client thread. {@code null} means "no override": the command runs
     * exactly as if typed in chat and WorldEdit uses the player's own position. Call this on the client
     * thread (ImGui click handlers); the result is passed into {@link DirectBackend#run(String, ServerHook,
     * BlockPos)} and consumed on the server thread.
     */
    public static BlockPos get() {
        BlockPos target = resolve();
        lastTarget = target;
        return target;
    }

    /** The target resolved by the last {@link #get()}, for the UI line; may be null. Client thread only. */
    public static BlockPos lastTarget() {
        return lastTarget;
    }

    /**
     * World change: forget the last resolved target. Wired through {@code OperationsWindow.reset()}, which
     * WeWindows calls from its world-change reset. The mode is a UI preference, so it stays.
     */
    public static void reset() {
        lastTarget = null;
    }

    /** Client thread. Axiom APIs only — no WorldEdit and no world access here. */
    private static BlockPos resolve() {
        Mode current = mode;
        if (current == Mode.PLAYER) {
            return null;
        }
        if (current == Mode.SELECTION) {
            try {
                SelectionBuffer buffer = Selection.getSelectionBuffer();
                return buffer == null || buffer.isEmpty() ? null : buffer.min();
            } catch (RuntimeException e) {
                AxiomWorldEditGui.LOGGER.warn("Could not read the Axiom selection for the placement target", e);
                return null;
            }
        }
        try {
            RayCaster.RaycastResult hit = Tool.raycastBlock();
            if (hit != null) {
                return hit.blockPos();
            }
        } catch (RuntimeException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not raycast the placement target", e);
        }
        // No crosshair hit: fall back to where the camera is, so something sensible is still targeted.
        Entity camera = Minecraft.getInstance().getCameraEntity();
        return camera == null ? null : camera.blockPosition();
    }
}
