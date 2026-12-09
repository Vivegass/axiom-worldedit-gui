package dev.axiomwegui.ui;

import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.editor.ImGuiHelper;
import dev.axiomwegui.Tr;
import dev.axiomwegui.we.ClipboardBridge;
import dev.axiomwegui.we.DirectBackend;
import dev.axiomwegui.we.PlacementTarget;
import dev.axiomwegui.we.WeCommand;
import dev.axiomwegui.we.WePlatform;
import dev.axiomwegui.we.WeResult;
import dev.axiomwegui.we.WeSchema;
import imgui.moulberry92.ImGui;
import imgui.moulberry92.ImVec2;
import imgui.moulberry92.flag.ImGuiCond;
import imgui.moulberry92.type.ImBoolean;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;

/**
 * The main addon window: the WorldEdit operations that Axiom does not have, grouped by task, each as a
 * form. Every other command is in the command reference.
 *
 * <p>The terrain, shapes and entities groups run through the placement-target selector ({@link
 * PlacementTarget}): radius commands there would otherwise act at the Axiom editor's frozen player body
 * instead of where the camera or the selection is.
 */
public final class OperationsWindow {
    private static final ImBoolean OPEN = new ImBoolean(true);
    private static final CommandForm.Cache FORMS = new CommandForm.Cache();

    /** Group key in the lang file, then the command paths in it. */
    private record Group(String key, List<String> paths) {
    }

    private static final List<Group> GROUPS = List.of(
        new Group("terrain", List.of("//naturalize", "//overlay", "//forest", "//flora", "/forestgen", "/pumpkins",
            "/snow", "/thaw", "/green", "/fixwater", "/fixlava", "/drain", "//smooth", "//snowsmooth",
            "/fill", "/fillr", "/removeabove", "/removebelow", "/removenear", "/replacenear")),
        new Group("shapes", List.of("//generate", "//deform", "//line", "//curve", "//center", "//revolve",
            "//hollow", "//walls", "//faces", "/cone", "/pyramid", "/hpyramid")),
        new Group("world", List.of("//regen", "//feature", "//structure", "//generatebiome", "//setbiome",
            "//replacebiome")),
        new Group("selection", List.of("//trim", "//chunk", "//expand", "//contract", "//shift", "//outset",
            "//inset", "//size", "//count", "//distr")),
        new Group("entities", List.of("/butcher", "/remove", "/ex")),
        new Group("session", List.of("//gmask", "//perf", "//limit", "//timeout", "//reorder", "/fast"))
    );

    /** Groups whose radius commands use the placement target chosen in the selector above. */
    private static final Set<String> PLACEMENT_GROUPS = Set.of("terrain", "shapes", "entities");

    /** The three target modes in display order: icon id (assets/.../icons), then the lang keys. */
    private record TargetMode(PlacementTarget.Mode mode, String icon, String label, String tooltip) {
    }

    private static final TargetMode[] TARGET_MODES = {
        new TargetMode(PlacementTarget.Mode.CAMERA, "target_camera",
            "placement.mode.camera", "placement.mode.camera.tooltip"),
        new TargetMode(PlacementTarget.Mode.SELECTION, "target_selection",
            "placement.mode.selection", "placement.mode.selection.tooltip"),
        new TargetMode(PlacementTarget.Mode.PLAYER, "target_player",
            "placement.mode.player", "placement.mode.player.tooltip")
    };

    private OperationsWindow() {
    }

    /** World change: drop status messages left over from the previous world. */
    static void reset() {
        clipboardMessage = null;
        shapeMessage = null;
        PlacementTarget.reset();
    }

    static void render() {
        if (!WeWindows.isOpen(WeWindows.OPERATIONS)) {
            return;
        }
        OPEN.set(true);
        ImGui.setNextWindowSize(460, 680, ImGuiCond.FirstUseEver);
        ImGui.setNextWindowSizeConstraints(380, 200, 100000, 100000);
        if (ImGui.begin(Tr.t("window.operations") + "###axiom_we_operations", OPEN)) {
            renderContents();
        }
        ImGui.end();
        if (!OPEN.get()) {
            WeWindows.setOpen(WeWindows.OPERATIONS, false);
        }
    }

    private static void renderContents() {
        if (WeSchema.status() != WeSchema.Status.READY) {
            ImGui.textWrapped(Ui.e(WeMenu.statusLine()));
            return;
        }
        SelectionInfo.render();
        renderPlacementTarget();
        ImGui.separator();
        Map<String, WeCommand> byPath = index(WeSchema.commands());
        renderClipboard();
        for (Group group : GROUPS) {
            if (!ImGui.collapsingHeader(Tr.t("group." + group.key()) + "##grp_" + group.key())) {
                continue;
            }
            ImGui.indent();
            if (group.key().equals("selection")) {
                renderShapeButtons();
            }
            if (group.key().equals("shapes") && ImGui.treeNode("op_expr_help", Ui.e(Tr.t("expr.help_title")))) {
                ImGui.pushTextWrapPos(0);
                ImGui.textDisabled(Ui.e(Tr.t("expr.help")));
                ImGui.popTextWrapPos();
                ImGui.treePop();
            }
            for (String path : group.paths()) {
                WeCommand command = byPath.get(path);
                if (command == null) {
                    continue;
                }
                if (ImGui.treeNode("op" + path, Ui.e(path + "  " + shortDescription(command)))) {
                    CommandForm form = FORMS.get(command, Presets.forCommand(path));
                    if (PLACEMENT_GROUPS.contains(group.key())) {
                        form = form.withRunner(OperationsWindow::runTargeted, null);
                    }
                    form.render();
                    ImGui.treePop();
                }
            }
            ImGui.unindent();
        }
        if (ImGui.collapsingHeader(Tr.t("group.schematics") + "##grp_schematics")) {
            ImGui.indent();
            FilesPanel.renderSchematics();
            ImGui.unindent();
        }
        if (ImGui.collapsingHeader(Tr.t("group.scripts") + "##grp_scripts")) {
            ImGui.indent();
            FilesPanel.renderScripts();
            ImGui.unindent();
        }
    }

    private static String clipboardMessage = null;
    private static String shapeMessage = null;

    // ------------------------------------------------------------------ placement target

    /** Runs a form command with the placement target chosen in the selector. Null target = WorldEdit's own behaviour. */
    private static CompletableFuture<WeResult> runTargeted(String line) {
        return DirectBackend.run(line, null,
            WePlatform.placementTargetSupported() ? PlacementTarget.get() : null);
    }

    /**
     * The compact placement-target selector: three icon modes and the block the next terrain, shapes or
     * entities command will act at. Everything here is client-side; the server side only receives the
     * immutable BlockPos through DirectBackend.
     */
    private static void renderPlacementTarget() {
        ImGui.textDisabled(Ui.e(Tr.t("placement.title")));
        if (!WePlatform.placementTargetSupported()) {
            // WorldEdit 7.2.15 (Minecraft 1.20.1) has no session placement to move: the selector is
            // disabled instead of silently acting at the player.
            for (TargetMode targetMode : TARGET_MODES) {
                ImGui.sameLine();
                ImGui.pushID("we_target_disabled_" + targetMode.mode());
                ImGui.textDisabled(Ui.e(iconGlyphOrLabel(targetMode)));
                ImGui.popID();
                if (ImGui.isItemHovered()) {
                    ImGui.setTooltip(Ui.e(Tr.t("placement.unavailable")));
                }
            }
            ImGui.textDisabled(Ui.e(Tr.t("placement.unavailable_body")));
            return;
        }
        float scale = EditorUI.getUiScale();
        float sizeX = (16 + ImGui.getStyle().getFramePaddingX() * 2) * scale;
        float sizeY = (16 + ImGui.getStyle().getFramePaddingY() * 2) * scale;
        int activeColor = ImGui.getColorU32(23);
        for (TargetMode targetMode : TARGET_MODES) {
            ImGui.sameLine();
            boolean active = PlacementTarget.mode() == targetMode.mode();
            ImGui.pushID("we_target_" + targetMode.mode());
            if (active) {
                ImGuiHelper.pushStyleColor(21, activeColor);
            }
            boolean clicked = iconButton(targetMode.icon(), Tr.t(targetMode.label()), sizeX, sizeY);
            if (active) {
                ImGuiHelper.popStyleColor();
            }
            ImGui.popID();
            if (clicked) {
                PlacementTarget.setMode(targetMode.mode());
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(Ui.e(Tr.t(targetMode.tooltip())));
            }
        }
        BlockPos target = PlacementTarget.get();
        if (target == null) {
            ImGui.textDisabled(Ui.e(Tr.t(PlacementTarget.mode() == PlacementTarget.Mode.SELECTION
                ? "placement.no_selection" : "placement.player_body")));
        } else {
            ImGui.textDisabled(Ui.e(Tr.t("placement.position",
                target.getX(), target.getY(), target.getZ())));
        }
    }

    /** A compact square button with an SVG icon; falls back to the mode's short label until the icon exists. */
    private static boolean iconButton(String icon, String fallbackLabel, float sizeX, float sizeY) {
        VectorIcon vector = VectorIcon.get(icon);
        if (vector == null) {
            return ImGui.button(Ui.e(fallbackLabel) + "##" + icon, sizeX, sizeY);
        }
        boolean clicked = ImGui.button("##" + icon, sizeX, sizeY);
        ImVec2 min = ImGui.getItemRectMin();
        float padX = ImGui.getStyle().getFramePaddingX() * EditorUI.getUiScale();
        float padY = ImGui.getStyle().getFramePaddingY() * EditorUI.getUiScale();
        float side = Math.min(sizeX - padX * 2, sizeY - padY * 2);
        vector.draw(ImGui.getWindowDrawList(), min.x + (sizeX - side) / 2, min.y + (sizeY - side) / 2, side,
            ImGui.getColorU32(0));
        return clicked;
    }

    /** A one-character stand-in for the disabled target icons (the SVG cannot draw without the mode). */
    private static String iconGlyphOrLabel(TargetMode targetMode) {
        return switch (targetMode.mode()) {
            case CAMERA -> "[Cam]";
            case SELECTION -> "[Sel]";
            case PLAYER -> "[Player]";
        };
    }

    /** Moving the clipboard between Axiom and WorldEdit. */
    private static void renderClipboard() {
        if (!ImGui.collapsingHeader(Tr.t("group.clipboard") + "##grp_clipboard")) {
            return;
        }
        ImGui.indent();
        if (ImGui.button(Tr.t("clipboard.to_worldedit") + "##clip_to_we")) {
            clipboardMessage = Tr.t("form.running");
            ClipboardBridge.axiomToWorldEdit().thenAccept(m -> clipboardMessage = m);
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("clipboard.to_worldedit.tooltip")));
        }
        ImGui.sameLine();
        if (ImGui.button(Tr.t("clipboard.to_axiom") + "##clip_to_axiom")) {
            clipboardMessage = Tr.t("form.running");
            ClipboardBridge.worldEditToAxiom().thenAccept(m -> clipboardMessage = m);
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("clipboard.to_axiom.tooltip")));
        }
        if (clipboardMessage != null) {
            ImGui.textDisabled(Ui.e(clipboardMessage));
        }
        ImGui.unindent();
    }

    /** WorldEdit turns the current box into another shape with //sel; the shape comes back as the Axiom selection. */
    private static void renderShapeButtons() {
        ImGui.textDisabled(Ui.e(Tr.t("shape.title")));
        String[][] shapes = {{"ellipsoid", "shape.ellipsoid"}, {"cyl", "shape.cylinder"}, {"sphere", "shape.sphere"},
            {"cuboid", "shape.box"}};
        for (int i = 0; i < shapes.length; i++) {
            if (i > 0) {
                ImGui.sameLine();
            }
            if (ImGui.button(Tr.t(shapes[i][1]) + "##shape_" + shapes[i][0])) {
                String type = shapes[i][0];
                DirectBackend.run("//sel " + type).thenAccept(r -> shapeMessage = r.hasError()
                    ? r.lines().get(0).text() : Tr.t("shape.done"));
            }
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("shape.box.tooltip")));
        }
        if (shapeMessage != null) {
            ImGui.textDisabled(Ui.e(shapeMessage));
        }
        ImGui.separator();
    }

    private static String shortDescription(WeCommand command) {
        String d = command.description();
        return d.length() <= 48 ? d : d.substring(0, 45) + "...";
    }

    private static List<WeCommand> lastIndexed = null;
    private static Map<String, WeCommand> lastIndex = Map.of();

    /** Path and alias lookup, including sub-commands. */
    static Map<String, WeCommand> index(List<WeCommand> commands) {
        if (commands == lastIndexed) {
            return lastIndex;
        }
        Map<String, WeCommand> map = new HashMap<>();
        for (WeCommand command : commands) {
            add(map, command);
        }
        lastIndexed = commands;
        lastIndex = map;
        return map;
    }

    private static void add(Map<String, WeCommand> map, WeCommand command) {
        map.putIfAbsent(command.path(), command);
        String parent = command.path().substring(0, command.path().length() - lastSegment(command.path()).length());
        for (String alias : command.aliases()) {
            map.putIfAbsent(parent.isEmpty() ? "/" + alias : parent + alias, command);
        }
        for (WeCommand child : command.children()) {
            add(map, child);
        }
    }

    private static String lastSegment(String path) {
        int space = path.lastIndexOf(' ');
        if (space >= 0) {
            return path.substring(space + 1);
        }
        return path.substring(1);
    }
}
