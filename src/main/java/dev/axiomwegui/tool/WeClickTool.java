package dev.axiomwegui.tool;

import com.moulberry.axiom.RayCaster;
import com.moulberry.axiom.UserAction;
import com.moulberry.axiom.brush_shapes.BrushShape;
import com.moulberry.axiom.brush_shapes.SphereBrushShape;
import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.render.SharedBrushPreviewRenderer;
import com.moulberry.axiom.restrictions.AxiomPermission;
import com.moulberry.axiom.tools.Tool;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.Tr;
import dev.axiomwegui.ui.ClickToolsSection;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;

/**
 * The Axiom tool that uses the WorldEdit non-brush tool picked in the WorldEdit Tools section (see
 * {@link ClickToolsSection}): holding Right Mouse calls the captured WorldEdit tool on the
 * integrated-server thread along the raycast path, like holding a bound item outside the editor.
 * Right mouse is WorldEdit's primary action (plant the tree, cycle forward, replace the block,
 * stack...); Shift + Right Mouse is the secondary action of double-action tools (cycle backwards,
 * pick a block with the replacer), locked in for the whole stroke at its start. The whole drag is
 * one entry in the shared undo history. {@code tool info} is the exception: single click only, no
 * stroke, no history entry. Left mouse is never used here — in the Axiom editor it moves the camera.
 */
public final class WeClickTool implements Tool {
    public static final WeClickTool INSTANCE = new WeClickTool();
    /** Most interpolated dabs put between two hit blocks when the mouse jumps across the drag. */
    private static final int MAX_FILL_DABS = 64;
    /** Minimum distance between two trees of one held drag (4 blocks). */
    private static final int TREE_MIN_DIST_SQ = 16;
    /** The superpickaxe can break thousands of blocks per dab: cap how fast dabs are queued. */
    private static final long SUPERPICKAXE_DAB_INTERVAL_MS = 50;

    /** True while a Right Mouse drag stroke is open. Client thread only. */
    private boolean painting = false;
    /** The secondary mode locked in at stroke start (Shift held then). */
    private boolean strokeSecondary = false;
    /** Last block the stroke applied at; the same block is never dabbed twice in a row. */
    private BlockPos lastDab = null;
    /** When the last dab was sent, for the superpickaxe throttle. */
    private long lastDabAt = 0;
    /**
     * Directions already dabbed per block position in this stroke (bit mask by direction ordinal):
     * at 240 render frames per second the same (pos, face) is reported again and again, and the
     * client must send it once, not every frame.
     */
    private Long2ByteOpenHashMap strokeFaces = null;
    /** Stacker: the face and plane coordinate locked by the stroke's first dab. */
    private Direction anchorFace = null;
    private int anchorPlane = 0;
    /** Tree: ground positions planted in this stroke, for the minimum spacing guard. */
    private final LongArrayList treeAnchors = new LongArrayList();
    /** Previous frame's Right Mouse state, for the Shift + Right Mouse edge Axiom never reports. */
    private boolean mouseDownPrev = false;

    private WeClickTool() {
    }

    /** {@code /tool info} never drags: one click inspects one block. */
    private boolean isInfoTool() {
        return ClickToolBackend.summaryIsInfo() || "info".equals(ClickToolsSection.selectedId());
    }

    @Override
    public UserAction.ActionResult callAction(UserAction action, Object object) {
        try {
            if (action == UserAction.RIGHT_MOUSE) {
                // Shift is read from Axiom's own editor input, never from the raw mouse button: the
                // left mouse button stays with Axiom's camera/selection at all times.
                boolean secondary = ClickToolBackend.supportsSecondary() && Tool.isShiftDown();
                if (isInfoTool()) {
                    return click(secondary);
                }
                if (painting) {
                    // Axiom may report the held button again; the stroke is already running.
                    return UserAction.ActionResult.USED_STOP;
                }
                return startStroke(secondary);
            }
            if (action == UserAction.ESCAPE && painting) {
                stopPainting();
                return UserAction.ActionResult.USED_STOP;
            }
            return UserAction.ActionResult.NOT_HANDLED;
        } catch (Throwable t) {
            MixinPlugin.degrade("clicktools", t);
            return UserAction.ActionResult.NOT_HANDLED;
        }
    }

    /** Opens a drag stroke and applies the tool at the block under the cursor right away. */
    private UserAction.ActionResult startStroke(boolean secondary) {
        if (ClickToolBackend.summary() == null) {
            ClickToolsSection.flashNotConfigured();
            return UserAction.ActionResult.USED_STOP;
        }
        painting = true;
        strokeSecondary = secondary;
        lastDab = null;
        lastDabAt = 0;
        strokeFaces = new Long2ByteOpenHashMap();
        anchorFace = null;
        treeAnchors.clear();
        dabAtCursor(strokeSecondary);
        return UserAction.ActionResult.USED_STOP;
    }

    /** One-shot click (tool info and the plain click path): applies once at the cursor block. */
    private UserAction.ActionResult click(boolean secondary) {
        if (ClickToolBackend.summary() == null) {
            ClickToolsSection.flashNotConfigured();
            return UserAction.ActionResult.USED_STOP;
        }
        RayCaster.RaycastResult hit = Tool.raycastBlock();
        if (hit == null) {
            return UserAction.ActionResult.USED_STOP;
        }
        ClickToolBackend.use(hit.blockPos(), hit.direction(), secondary, cyclerRadius());
        return UserAction.ActionResult.USED_STOP;
    }

    /**
     * Applies the tool at the block under the cursor while painting. Fast mouse movement leaves
     * jumps between hit blocks; the gap is filled with interpolated dabs so the stroke is
     * continuous (the server also deduplicates every visited block, so a dab never repeats).
     */
    private void dabAtCursor(boolean secondary) {
        RayCaster.RaycastResult hit = Tool.raycastBlock();
        if (hit == null) {
            return;
        }
        BlockPos pos = hit.blockPos();
        Direction face = hit.direction();
        if (pos.equals(lastDab)) {
            return;
        }
        if (lastDab != null && isSuperpickaxe()
            && System.currentTimeMillis() - lastDabAt < SUPERPICKAXE_DAB_INTERVAL_MS) {
            // Each superpickaxe dab can break thousands of blocks; hold the queue at a sane rate.
            return;
        }
        if (strokeFaces != null) {
            int bit = 1 << face.ordinal();
            byte mask = strokeFaces.getOrDefault(pos.asLong(), (byte) 0);
            if ((mask & bit) != 0) {
                return;
            }
            strokeFaces.put(pos.asLong(), (byte) (mask | bit));
        }
        if (isStacker()) {
            int coord = pos.get(face.getAxis());
            if (anchorFace == null) {
                anchorFace = face;
                anchorPlane = coord;
            } else if (face != anchorFace || (coord - anchorPlane) * stepAlong(face) > 0) {
                // Another face or ahead of the locked plane: the stroke's own extruded column.
                return;
            }
        }
        if (isTree()) {
            // The FIRST dab of every stroke always fires (no ground or spacing gate): the guards
            // below only keep the held drag from chaining onto the trees it just planted.
            if (lastDab != null) {
                if (isCanopy(pos)) {
                    // Aiming at leaves or a trunk (the stroke's own new tree or an old one).
                    return;
                }
                for (int i = 0; i < treeAnchors.size(); i++) {
                    if (blockDistanceSq(treeAnchors.getLong(i), pos.asLong()) < TREE_MIN_DIST_SQ) {
                        // Canopy of a tree this stroke just planted (or a too-close spot).
                        return;
                    }
                }
            }
            treeAnchors.add(pos.asLong());
        }
        if (lastDab != null && fillsGaps()) {
            fillGap(lastDab, pos, face, secondary);
        }
        lastDab = pos;
        lastDabAt = System.currentTimeMillis();
        ClickToolBackend.dab(pos, face, secondary, cyclerRadius());
    }

    private static boolean isStacker() {
        return "stacker".equals(ClickToolsSection.selectedId());
    }

    private static boolean isTree() {
        return "tree".equals(ClickToolsSection.selectedId());
    }

    private static boolean isSuperpickaxe() {
        return "superpickaxe".equals(ClickToolsSection.selectedId());
    }

    /** True when the block under the cursor is part of a tree (leaves or a log). */
    private static boolean isCanopy(BlockPos pos) {
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (level == null) {
            return false;
        }
        var state = level.getBlockState(pos);
        return state.is(net.minecraft.tags.BlockTags.LEAVES) || state.is(net.minecraft.tags.BlockTags.LOGS);
    }

    /** Interpolated dabs only make sense for cheap per-block tools; heavy ones act per real hit. */
    private boolean fillsGaps() {
        return !isStacker() && !isTree() && !isSuperpickaxe();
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

    /** Interpolated dabs along the line between two hit blocks (same face as the current hit). */
    private void fillGap(BlockPos from, BlockPos to, Direction face, boolean secondary) {
        int steps = Math.min(MAX_FILL_DABS, Math.max(
            Math.abs(to.getX() - from.getX()),
            Math.max(Math.abs(to.getY() - from.getY()), Math.abs(to.getZ() - from.getZ()))));
        if (steps <= 1) {
            return;
        }
        BlockPos previous = from;
        for (int i = 1; i < steps; i++) {
            double t = i / (double) steps;
            BlockPos mid = BlockPos.containing(
                from.getX() + (to.getX() - from.getX()) * t + 0.5,
                from.getY() + (to.getY() - from.getY()) * t + 0.5,
                from.getZ() + (to.getZ() - from.getZ()) * t + 0.5);
            if (!mid.equals(previous) && !mid.equals(to)) {
                ClickToolBackend.dab(mid, face, secondary, cyclerRadius());
                previous = mid;
            }
        }
    }

    /** Closes the stroke: everything collected becomes one undo entry. */
    private void stopPainting() {
        painting = false;
        lastDab = null;
        if (strokeFaces != null) {
            strokeFaces.clear();
            strokeFaces = null;
        }
        anchorFace = null;
        treeAnchors.clear();
        ClickToolBackend.finishStroke();
    }

    private static int cyclerRadius() {
        return "cycler".equals(ClickToolsSection.selectedId()) ? ClickToolsSection.cyclerRadius() : 0;
    }

    @Override
    public void render(AxiomWorldRenderContext rc) {
        try {
            if (ClickToolBackend.summary() == null) {
                return;
            }
            boolean mouseDown = Tool.isMouseDown(1);
            if (painting) {
                if (Tool.cancelUsing() || !mouseDown) {
                    stopPainting();
                } else {
                    dabAtCursor(strokeSecondary);
                }
            } else if (!isInfoTool() && !mouseDownPrev && mouseDown && EditorUI.isMainFrameHovered()) {
                // Axiom's Right Mouse UserAction has no modifier mask (Keybinds.USE_TOOL, mods=false),
                // so Shift + Right Mouse never reaches callAction; Axiom does not bind that combo.
                // Detect the click edge here and open the stroke with the mode locked at its start.
                boolean secondary = ClickToolBackend.supportsSecondary() && Tool.isShiftDown();
                startStroke(secondary);
            }
            mouseDownPrev = mouseDown;
            // Frame-0 safety: callAction(RIGHT_MOUSE) and this edge check can both run on the press
            // frame, but startStroke always sets painting first, so only the first caller opens the
            // stroke and dabs — the press never fires twice between the two entry points. (The old
            // double-click symptom came later: frame 2 raycasted onto blocks the frame-0 dab had
            // just extruded; the server side now skips any position the stroke already changed,
            // see ClickToolBackend.strokeModified.)
            RayCaster.RaycastResult hit = Tool.raycastBlock();
            if (hit != null) {
                int radius = cyclerRadius();
                if (radius > 0 && !painting) {
                    BrushShape shape = SphereBrushShape.create(radius);
                    SharedBrushPreviewRenderer.render(rc, shape, Vec3.atLowerCornerOf(hit.blockPos()), 3);
                } else {
                    Tool.renderRaycastOverlay(rc, hit.blockPos());
                }
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("clicktools", t);
        }
    }

    @Override
    public void displayImguiOptions() {
        try {
            ClickToolsSection.renderOptions();
        } catch (Throwable t) {
            MixinPlugin.degrade("clicktools", t);
        }
    }

    @Override
    public void reset() {
        // Switching tools (or worlds) mid-drag must flush the open stroke cleanly.
        if (painting) {
            stopPainting();
        }
        ClickToolsSection.clearTransient();
        mouseDownPrev = false;
    }

    @Override
    public void toolDeselected() {
        reset();
    }

    @Override
    public String name() {
        return Tr.t("tool.tool_name");
    }

    @Override
    public void writeSettings(CompoundTag tag) {
        ClickToolsSection.writeState(tag);
    }

    @Override
    public void loadSettings(CompoundTag tag) {
        // Axiom also loads every tool with an empty tag once at startup; ClickToolsSection ignores that
        // (no tool saved) and otherwise restores the tool and rebinds it in WorldEdit right away.
        ClickToolsSection.loadState(tag);
    }

    @Override
    public char iconChar() {
        return '\uE922';
    }

    @Override
    public String keybindId() {
        // Non-null so Global Presets' tool identity and Axiom's keybind category both name this tool;
        // the default keybind stays unset (Tool.defaultKeybind() is 0).
        return "axiomwegui.click";
    }

    @Override
    public EnumSet<AxiomPermission> requiredPermissions() {
        return EnumSet.of(AxiomPermission.TOOL);
    }
}
