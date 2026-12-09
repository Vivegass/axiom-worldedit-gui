package dev.axiomwegui.ui;

import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.editor.ImGuiHelper;
import com.moulberry.axiom.tools.ToolManager;
import dev.axiomwegui.Tr;
import dev.axiomwegui.compat.McNbt;
import dev.axiomwegui.tool.BlockInfo;
import dev.axiomwegui.tool.ClickToolBackend;
import dev.axiomwegui.tool.WeClickTool;
import dev.axiomwegui.we.WeCommand;
import dev.axiomwegui.we.WeResult;
import dev.axiomwegui.we.WeSchema;
import imgui.moulberry92.ImGui;
import imgui.moulberry92.ImVec2;
import imgui.moulberry92.flag.ImGuiCond;
import imgui.moulberry92.flag.ImGuiWindowFlags;
import imgui.moulberry92.ImGuiViewport;
import imgui.moulberry92.type.ImString;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;

/**
 * WorldEdit's non-brush tools ({@code /tool deltree}, {@code tree}, {@code cycler}, {@code floodfill},
 * {@code stacker}, {@code repl}, {@code info}) and the superpickaxe as an icon grid plus settings forms.
 * Static so the Brushes window can place the parts and the Axiom tool ({@code WeClickTool}) can show the
 * form as its Tool Options.
 *
 * <p>Picking a tool activates the Axiom click tool; its settings are the arguments of WorldEdit's own
 * {@code /tool ...} command, sent to WorldEdit as soon as they stop changing. "Give tool item" binds the
 * tool to an inventory item instead (singleplayer), "Copy command" copies the command for chat. The
 * superpickaxe is the same Axiom tool with a mode instead of a schema form; "Bind to pickaxes" turns its
 * current mode into WorldEdit's own held-pickaxe tool.</p>
 */
public final class ClickToolsSection {
    /** One WorldEdit non-brush tool: id, command path, SVG icon name and short text fallback. */
    private record ToolDef(String id, String command, String icon, String shortText) {
    }

    private static final List<ToolDef> TOOLS = List.of(
        new ToolDef("deltree", "/tool deltree", "tool_deltree", "Del"),
        new ToolDef("tree", "/tool tree", "tool_tree", "Tre"),
        new ToolDef("cycler", "/tool cycler", "tool_cycler", "Cyc"),
        new ToolDef("floodfill", "/tool floodfill", "tool_floodfill", "Flo"),
        new ToolDef("stacker", "/tool stacker", "tool_stacker", "Sta"),
        new ToolDef("repl", "/tool repl", "tool_repl", "Rep"),
        new ToolDef("info", "/tool info", "tool_info", "Inf"),
        new ToolDef("superpickaxe", "/sp", "superpickaxe", "SP"));

    private static final String DEFAULT_TOOL = "tree";
    private static final CommandForm.Cache FORMS = new CommandForm.Cache();
    /** Settings apply by themselves a moment after they change, like the brush options. */
    private static final long APPLY_DELAY_MS = 250;
    /** How long the block-info HUD stays on screen after a click. */
    private static final long INFO_HUD_MS = 4500;

    // Client thread only.
    private static String selected = DEFAULT_TOOL;
    private static String appliedKey = null;
    private static String pendingKey = null;
    private static long pendingSince = 0;
    private static CompletableFuture<WeResult> applying = null;
    private static WeResult lastResult = null;

    // Client thread only: the editor superpickaxe's own settings.
    private static String superpickaxeMode = "single";
    private static final int[] SUPERPICKAXE_RANGE = {5};
    private static String superpickaxeApplied = null;
    private static String superpickaxePending = null;
    private static long superpickaxePendingSince = 0;
    private static CompletableFuture<WeResult> superpickaxeApplying = null;
    /** The vanilla bind state, only used for the status line. */
    private static volatile String vanillaSuperpickaxeState = "off";
    private static long vanillaCheckedAt = 0;
    private static final long VANILLA_REFRESH_MS = 2000;

    /** Feedback of the last give/copy/bind button press, transient. */
    private static String actionMessage = null;
    private static boolean actionError = false;
    private static long actionUntil = 0;
    /** The give that is running; null when idle. */
    private static CompletableFuture<WeResult> giving = null;
    private static long flashUntil = 0;
    /** How long the green "copied" badge stays visible in the block-info HUD. */
    private static long infoCopiedUntil = 0;
    /** Capture time of the block info the header was last auto-opened for. */
    private static long headerInfoAt = 0;

    /** The cycler's addon-side radius (0 = native single block); a plain user setting. */
    private static final int[] CYCLER_RADIUS = {0};

    private ClickToolsSection() {
    }

    // ------------------------------------------------------------------ state for WeClickTool

    /** The id of the tool the form is set up for ({@code tree}, {@code cycler}, ...). */
    public static String selectedId() {
        return selected;
    }    /** The cycler radius slider value: 0 = native single block, 1..16 = spherical cycling. */
    public static int cyclerRadius() {
        return CYCLER_RADIUS[0];
    }

    /** Sets the cycler radius slider value (clamped to 0..16). */
    public static void setCyclerRadius(int radius) {
        CYCLER_RADIUS[0] = Math.max(0, Math.min(16, radius));
    }

    // ------------------------------------------------------------------ Global Presets NBT
    // The NBT of the Axiom tool (Tool.writeSettings/loadSettings): Global Presets saves it under
    // "Tool"/"Settings" and loads it with ToolManager.setTool + tool.reset + loadSettings, so restoring
    // here must also rebind the tool in WorldEdit right away.

    /**
     * The click tool state: the selected tool, its form values (or the superpickaxe mode) and the full
     * command line that rebuilds it. Call on the client thread.
     */
    public static void writeState(CompoundTag tag) {
        tag.putString("tool", selected);
        tag.putInt("cyclerRadius", CYCLER_RADIUS[0]);
        if (selected.equals("superpickaxe")) {
            tag.putString("spMode", superpickaxeMode);
            tag.putInt("spRange", SUPERPICKAXE_RANGE[0]);
            return;
        }
        WeCommand command = toolCommand(selected);
        if (command == null) {
            return; // WorldEdit's command tree is not ready yet; the tool id alone still selects it.
        }
        CommandForm form = FORMS.get(command, Presets.forCommand(command.path()));
        String line = form.currentLine();
        if (line != null) {
            tag.putString("line", line);
        }
        CompoundTag fields = new CompoundTag();
        form.writeValues(fields);
        if (!fields.isEmpty()) {
            tag.put("fields", fields);
        }
    }

    /**
     * Restores the tool saved by {@link #writeState} and rebinds it in WorldEdit right away, so the preset
     * is ready to use without another visit to Tool Options. Safe on the empty tag Axiom loads every tool
     * with; returns false when the tag carries no known tool.
     */
    public static boolean loadState(CompoundTag tag) {
        String id = McNbt.stringOr(tag, "tool", "");
        boolean known = false;
        for (ToolDef def : TOOLS) {
            if (def.id().equals(id)) {
                known = true;
                break;
            }
        }
        if (!known) {
            return false;
        }
        selected = id;
        setCyclerRadius(McNbt.intOr(tag, "cyclerRadius", CYCLER_RADIUS[0]));
        if (id.equals("superpickaxe")) {
            String mode = McNbt.stringOr(tag, "spMode", "");
            if (List.of("single", "area", "recursive").contains(mode)) {
                superpickaxeMode = mode;
            }
            SUPERPICKAXE_RANGE[0] = Math.max(1,
                Math.min(McNbt.intOr(tag, "spRange", SUPERPICKAXE_RANGE[0]), ClickToolBackend.MAX_SPHERE_RANGE));
            ClickToolBackend.configureSuperpickaxe(superpickaxeMode, range());
            // The loaded state is applied: autoApplySuperpickaxe must not send the same command again.
            superpickaxeApplied = superpickaxeMode + ":" + range();
            superpickaxePending = superpickaxeApplied;
            return true;
        }
        String line = McNbt.stringOr(tag, "line", "");
        WeCommand command = toolCommand(id);
        if (command != null) {
            CommandForm form = FORMS.get(command, Presets.forCommand(command.path()));
            CompoundTag fields = McNbt.compoundOrEmpty(tag, "fields");
            if (!fields.isEmpty()) {
                form.readValues(fields);
            }
            if (line.isEmpty()) {
                line = form.currentLine();
            }
        }
        if (line.isBlank()) {
            return true; // the tool is selected; it rebuilds from its form the next time it is applied
        }
        ClickToolBackend.configure(line.trim());
        // The loaded state is applied: autoApply must not send the same command again.
        appliedKey = line.trim();
        pendingKey = appliedKey;
        return true;
    }

    /** Called from the Axiom tool when it was used with nothing configured. */
    public static void flashNotConfigured() {
        flashUntil = System.currentTimeMillis() + 3000;
    }

    /** Tool deselection / minor reset: only transient feedback. */
    public static void clearTransient() {
        flashUntil = 0;
        actionMessage = null;
        actionUntil = 0;
        infoCopiedUntil = 0;
    }

    /**
     * World change: pending applies, the running give, feedback, the info HUD and superpickaxe state belong
     * to the old world; the backend's captured tool is reset with it. Call from the world-change reset.
     */
    public static void reset() {
        clearTransient();
        applying = null;
        giving = null;
        appliedKey = null;
        pendingKey = null;
        pendingSince = 0;
        lastResult = null;
        superpickaxeApplying = null;
        superpickaxeApplied = null;
        superpickaxePending = null;
        superpickaxePendingSince = 0;
        vanillaSuperpickaxeState = "off";
        vanillaCheckedAt = 0;
        ClickToolBackend.reset();
    }

    // ------------------------------------------------------------------ block info

    /**
     * Called on the client thread after a Right Mouse click with {@code /tool info}: copy the block state
     * and remember the snapshot until the next click.
     */
    public static void showBlockInfo(BlockInfo info) {
        infoCopiedUntil = System.currentTimeMillis() + 2500;
        Minecraft.getInstance().keyboardHandler.setClipboard(info.blockState());
        ClickToolBackend.rememberInfo(info);
    }

    /** The floating HUD card shown in the editor viewport for a few seconds. */
    public static void renderInfoHud() {
        BlockInfo info = ClickToolBackend.lastInfo();
        if (info == null || System.currentTimeMillis() - info.capturedAt() > INFO_HUD_MS) {
            return;
        }
        ImGuiViewport viewport = ImGui.getMainViewport();
        float y = viewport.getWorkPosY() + 20 * EditorUI.getUiScale();
        ImGui.setNextWindowPos(viewport.getWorkCenterX(), y, ImGuiCond.Always, 0.5f, 0.0f);
        ImGui.setNextWindowBgAlpha(0.88f);
        int flags = ImGuiWindowFlags.NoDecoration | ImGuiWindowFlags.NoInputs | ImGuiWindowFlags.AlwaysAutoResize
            | ImGuiWindowFlags.NoSavedSettings | ImGuiWindowFlags.NoFocusOnAppearing | ImGuiWindowFlags.NoNav;
        if (ImGui.begin("##axiom_we_block_info", flags)) {
            Colors.accent(info.blockState());
            ImGui.textDisabled(Ui.e(Tr.t("tool.info.position", info.position())));
            ImGui.textDisabled(Ui.e(Tr.t("tool.info.biome", info.biome())));
            ImGui.textDisabled(Ui.e(Tr.t("tool.info.light", info.blockLight(), info.skyLight())));
            if (!info.blockEntity().isEmpty()) {
                ImGui.textDisabled(Ui.e(Tr.t("tool.info.block_entity", info.blockEntity())));
            }
            if (System.currentTimeMillis() < infoCopiedUntil) {
                Colors.ok(Tr.t("tool.info.copied"));
            }
        }
        ImGui.end();
    }

    /**
     * The same info in Tool Options, with quick copy buttons. Only rendered while {@code tool info}
     * is the selected tool (see {@link #renderOptions()}), inside a collapsing header that opens by
     * itself when a fresh inspection arrives.
     */
    private static void renderInfoDetails() {
        BlockInfo info = ClickToolBackend.lastInfo();
        if (info == null) {
            return;
        }
        if (info.capturedAt() != headerInfoAt) {
            headerInfoAt = info.capturedAt();
            ImGui.setNextItemOpen(true, ImGuiCond.Always);
        }
        if (!ImGui.collapsingHeader(Ui.e(Tr.t("tool.info.header")))) {
            return;
        }
        ImGui.pushTextWrapPos(0);
        ImGui.textDisabled(Ui.e(info.blockState()));
        ImGui.popTextWrapPos();
        ImGui.textDisabled(Ui.e(Tr.t("tool.info.position", info.position())));
        ImGui.textDisabled(Ui.e(Tr.t("tool.info.biome", info.biome())));
        ImGui.textDisabled(Ui.e(Tr.t("tool.info.light", info.blockLight(), info.skyLight())));
        if (!info.blockEntity().isEmpty()) {
            ImGui.textDisabled(Ui.e(Tr.t("tool.info.block_entity", info.blockEntity())));
        }
        if (smallTextButton("tool.info.copy_state", "copy_block_state")) {
            Minecraft.getInstance().keyboardHandler.setClipboard(info.blockState());
            infoCopiedUntil = System.currentTimeMillis() + 2500;
        }
        ImGui.sameLine();
        if (smallTextButton("tool.info.copy_position", "copy_block_position")) {
            Minecraft.getInstance().keyboardHandler.setClipboard(info.position());
            infoCopiedUntil = System.currentTimeMillis() + 2500;
        }
        if (System.currentTimeMillis() < infoCopiedUntil) {
            // Own line: at the narrow right edge a sameLine() badge wraps character by character.
            Colors.ok(Tr.t("tool.info.copied"));
        }
    }

    private static boolean smallTextButton(String key, String id) {
        return ImGui.smallButton(Ui.e(Tr.t(key)) + "##" + id);
    }

    // ------------------------------------------------------------------ schema

    private static WeCommand toolCommand(String id) {
        for (WeCommand command : WeSchema.commands()) {
            if (command.path().equals("/tool")) {
                for (WeCommand child : command.children()) {
                    if (child.path().equals("/tool " + id)) {
                        return child;
                    }
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ icon grid

    /**
     * The tools as a grid of icon buttons, like the brush families. For the Brushes window; the selected
     * tool's settings appear in Tool Options.
     */
    public static void renderToolGrid() {
        float scale = EditorUI.getUiScale();
        float sizeX = (32 + ImGui.getStyle().getFramePaddingX() * 2) * scale;
        float sizeY = (32 + ImGui.getStyle().getFramePaddingY() * 2) * scale;
        float spacing = ImGui.getStyle().getItemSpacingX();
        float available = ImGui.getContentRegionAvailX();
        int perRow = Math.max(1, (int) ((available + spacing) / (sizeX + spacing)));
        boolean toolActive = ToolManager.isToolActive() && ToolManager.getCurrentTool() == WeClickTool.INSTANCE;
        int activeColor = ImGui.getColorU32(23);
        for (int i = 0; i < TOOLS.size(); i++) {
            ToolDef tool = TOOLS.get(i);
            if (i % perRow != 0) {
                ImGui.sameLine();
            }
            boolean active = toolActive && tool.id().equals(selected);
            if (active) {
                ImGuiHelper.pushStyleColor(21, activeColor);
            }
            ImGui.pushID("we_tool_" + tool.id());
            boolean clicked = iconButton(tool, sizeX, sizeY);
            ImGui.popID();
            if (active) {
                ImGuiHelper.popStyleColor();
            }
            if (clicked) {
                select(tool.id());
            }
            if (ImGui.isItemHovered()) {
                ImGui.beginTooltip();
                ImGui.textUnformatted(tool.command());
                WeCommand described = toolCommand(tool.id());
                if (described != null && !described.description().isEmpty()) {
                    ImGui.textDisabled(Ui.e(described.description()));
                }
                ImGui.endTooltip();
            }
        }
    }

    private static boolean iconButton(ToolDef tool, float sizeX, float sizeY) {
        VectorIcon vector = VectorIcon.get(tool.icon());
        if (vector != null) {
            boolean clicked = ImGui.button("##icon", sizeX, sizeY);
            ImVec2 min = ImGui.getItemRectMin();
            float padX = ImGui.getStyle().getFramePaddingX() * EditorUI.getUiScale();
            float padY = ImGui.getStyle().getFramePaddingY() * EditorUI.getUiScale();
            float side = Math.min(sizeX - padX * 2, sizeY - padY * 2);
            vector.draw(ImGui.getWindowDrawList(), min.x + (sizeX - side) / 2, min.y + (sizeY - side) / 2, side,
                ImGui.getColorU32(0));
            return clicked;
        }
        return ImGui.button(Ui.e(tool.shortText()), sizeX, sizeY);
    }

    /** Picks the tool and switches Axiom to the WorldEdit click tool. */
    private static void select(String id) {
        selected = id;
        try {
            List<com.moulberry.axiom.tools.Tool> tools = ToolManager.getTools();
            int index = tools.indexOf(WeClickTool.INSTANCE);
            if (index >= 0) {
                ToolManager.setCurrentToolIndex(index);
                ToolManager.setToolSelected(true);
            }
        } catch (Throwable ignored) {
            // The form still works; the Axiom tool just cannot be activated from here.
        }
    }

    // ------------------------------------------------------------------ options

    /**
     * The settings form of the selected tool, with one consistent action row (command preview + Copy +
     * Give item) and the status. For the Brushes window below the grid, and as the Axiom tool's Tool Options.
     */
    public static void renderOptions() {
        if (WeSchema.status() != WeSchema.Status.READY) {
            ImGui.textWrapped(Ui.e(WeMenu.statusLine()));
            return;
        }
        if (selected.equals("superpickaxe")) {
            renderSuperpickaxeOptions();
            ImGui.separator();
            renderStatus();
            return;
        }
        WeCommand command = toolCommand(selected);
        if (command == null) {
            ImGui.textDisabled(Ui.e(Tr.t("tool.none_found")));
            return;
        }
        CommandForm form = FORMS.get(command, Presets.forCommand(command.path())).withoutRunButton()
            .withoutCopyButton();
        form.render();
        if (selected.equals("cycler")) {
            renderCyclerRadius();
        }
        autoApply(form);
        renderActions(form);
        renderHints();
        ImGui.separator();
        renderStatus();
        // The inspected-block section belongs to tool info alone, not to every click tool.
        if (selected.equals("info")) {
            renderInfoDetails();
        }
    }

    /** The addon-side cycler radius slider (native WorldEdit cycler only ever touches one block). */
    private static void renderCyclerRadius() {
        ImGui.setNextItemWidth(-1);
        ImGui.sliderInt("##cycler_radius", CYCLER_RADIUS, 0, 16, "%d");
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("tool.cycler.radius.tooltip")));
        }
        ImGui.pushTextWrapPos(0);
        ImGui.textDisabled(Ui.e(Tr.t("tool.cycler.radius", CYCLER_RADIUS[0])));
        ImGui.popTextWrapPos();
    }

    /** Mouse hints for dual-action tools and WorldEdit's artificial range limits. */
    private static void renderHints() {
        if (selected.equals("cycler")) {
            ImGui.pushTextWrapPos(0);
            ImGui.textDisabled(Ui.e(Tr.t("tool.secondary.cycler")));
            ImGui.popTextWrapPos();
        } else if (selected.equals("repl")) {
            ImGui.pushTextWrapPos(0);
            ImGui.textDisabled(Ui.e(Tr.t("tool.secondary.repl")));
            ImGui.popTextWrapPos();
        }
        if (selected.equals("floodfill") || selected.equals("stacker")) {
            ImGui.pushTextWrapPos(0);
            ImGui.textDisabled(Ui.e(Tr.t("tool.range_limit." + selected,
                selected.equals("floodfill") ? ClickToolBackend.MAX_SPHERE_RANGE
                    : ClickToolBackend.MAX_STACKER_DEPTH)));
            ImGui.popTextWrapPos();
        }
    }

    private static void renderStatus() {
        if (lastResult != null && lastResult.hasError()) {
            ResultView.render(lastResult, false);
        }
        String summary = ClickToolBackend.summary();
        if (summary == null) {
            if (System.currentTimeMillis() < flashUntil) {
                Colors.error(Tr.t("tool.not_configured"));
            } else {
                ImGui.textDisabled(Ui.e(Tr.t("tool.not_configured")));
            }
        } else {
            Colors.ok(Tr.t("tool.active", summary));
        }
        ImGui.pushTextWrapPos(0);
        ImGui.textDisabled(Ui.e(Tr.t("tool.how_to")));
        ImGui.popTextWrapPos();
    }

    /** Sends the tool settings to WorldEdit once they have stopped changing for a moment. */
    private static void autoApply(CommandForm form) {
        if (applying != null && applying.isDone()) {
            lastResult = applying.getNow(null);
            applying = null;
        }
        String line = form.currentLine();
        if (line == null) {
            return;
        }
        if (line.equals(appliedKey)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!line.equals(pendingKey)) {
            pendingKey = line;
            pendingSince = now;
            return;
        }
        if (now - pendingSince >= APPLY_DELAY_MS && applying == null) {
            appliedKey = line;
            applying = ClickToolBackend.configure(line);
        }
    }

    /** The editor superpickaxe's mode, range and the vanilla bind action. */
    private static void renderSuperpickaxeOptions() {
        refreshVanillaState();
        if (superpickaxeApplying != null && superpickaxeApplying.isDone()) {
            WeResult result = superpickaxeApplying.getNow(null);
            superpickaxeApplying = null;
            if (result != null && result.hasError()) {
                lastResult = result;
            }
        }

        radio("single", "tool.sp.single");
        ImGui.sameLine();
        radio("area", "tool.sp.area");
        ImGui.sameLine();
        radio("recursive", "tool.sp.recursive");
        if (!"single".equals(superpickaxeMode)) {
            ImGui.setNextItemWidth(-1);
            if (ImGui.sliderInt("##sp_editor_range", SUPERPICKAXE_RANGE, 1,
                ClickToolBackend.MAX_SPHERE_RANGE, "%d")) {
                superpickaxeApplied = null;
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(Ui.e(Tr.t("form.slider_tooltip")));
            }
            ImGui.pushTextWrapPos(0);
            ImGui.textDisabled(Ui.e(Tr.t("tool.sp.range_limit", ClickToolBackend.MAX_SPHERE_RANGE)));
            ImGui.popTextWrapPos();
        }
        autoApplySuperpickaxe();

        ImGui.spacing();
        boolean vanillaActive = !"off".equals(vanillaSuperpickaxeState);
        if (vanillaActive) {
            if (ImGui.smallButton(Ui.e(Tr.t("tool.sp.unbind")) + "##sp_vanilla")) {
                ClickToolBackend.superpickaxeOff().thenAccept(result -> lastResult = result);
                vanillaCheckedAt = 0;
            }
        } else {
            if (ImGui.smallButton(Ui.e(Tr.t("tool.sp.bind")) + "##sp_vanilla")) {
                ClickToolBackend.superpickaxeMode(superpickaxeMode, range()).thenAccept(result -> {
                    lastResult = result;
                    vanillaCheckedAt = 0;
                });
            }
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("tool.sp.bind.tooltip")));
        }
        ImGui.pushTextWrapPos(0);
        ImGui.textDisabled(Ui.e(Tr.t("tool.sp.editor_how_to")));
        ImGui.popTextWrapPos();
    }

    private static int range() {
        return "single".equals(superpickaxeMode) ? 1
            : Math.max(1, Math.min(SUPERPICKAXE_RANGE[0], ClickToolBackend.MAX_SPHERE_RANGE));
    }

    private static void radio(String mode, String labelKey) {
        if (ImGui.radioButton(Ui.e(Tr.t(labelKey)) + "##sp_mode_" + mode,
            mode.equals(superpickaxeMode))) {
            superpickaxeMode = mode;
            superpickaxeApplied = null;
        }
    }

    /** Applies the editor superpickaxe mode once it has stopped changing. */
    private static void autoApplySuperpickaxe() {
        String key = superpickaxeMode + ":" + range();
        if (key.equals(superpickaxeApplied)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!key.equals(superpickaxePending)) {
            superpickaxePending = key;
            superpickaxePendingSince = now;
            return;
        }
        if (now - superpickaxePendingSince >= APPLY_DELAY_MS && superpickaxeApplying == null) {
            superpickaxeApplied = key;
            superpickaxeApplying = ClickToolBackend.configureSuperpickaxe(superpickaxeMode, range());
        }
    }

    // ------------------------------------------------------------------ actions

    /** One action row for the current settings: command preview, then Copy and Give item. */
    private static void renderActions(CommandForm form) {
        if (giving != null && giving.isDone()) {
            WeResult result = giving.getNow(null);
            giving = null;
            if (result == null) {
                flashAction(Tr.t("tool.give_failed", "no result"), true);
            } else if (result.hasError()) {
                WeResult.Line error = null;
                for (WeResult.Line l : result.lines()) {
                    if (l.error()) {
                        error = l;
                    }
                }
                flashAction(error == null ? Tr.t("tool.give_failed", result.command()) : error.text(), true);
            } else if (!result.lines().isEmpty()) {
                flashAction(result.lines().get(result.lines().size() - 1).text(), false);
            }
        }

        String line = form.currentLine();
        if (line != null) {
            ImGui.textDisabled(Ui.e(line));
            ImGui.sameLine();
        } else if (actionMessage == null || System.currentTimeMillis() >= actionUntil) {
            ImGui.textDisabled(Ui.e(Tr.t("brush.copy_no_command")));
            ImGui.sameLine();
        }
        if (actionIconButton("action_copy", "copy_tool_command", Tr.t("brush.copy_command"))) {
            if (line == null) {
                flashAction(Tr.t("brush.copy_no_command"), true);
            } else {
                Minecraft.getInstance().keyboardHandler.setClipboard(line);
                flashAction(Tr.t("brush.copy_done", line), false);
            }
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("tool.copy_command.tooltip")));
        }
        ImGui.sameLine();
        if (actionIconButton("action_give_item", "give_tool_item", Tr.t("tool.give_item"))) {
            if (!dev.axiomwegui.we.Singleplayer.active()) {
                flashAction(Tr.t("status.multiplayer"), true);
            } else if (line == null) {
                flashAction(Tr.t("brush.copy_no_command"), true);
            } else if (giving == null) {
                giving = ClickToolBackend.give(line);
            }
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("tool.give_item.tooltip")));
        }

        if (actionMessage != null && System.currentTimeMillis() < actionUntil) {
            if (actionError) {
                Colors.error(actionMessage);
            } else {
                Colors.ok(actionMessage);
            }
        }
    }

    private static void flashAction(String message, boolean error) {
        actionMessage = message;
        actionError = error;
        actionUntil = System.currentTimeMillis() + 4000;
    }

    /** A compact action icon with a translated text fallback when the SVG cannot be loaded. */
    private static boolean actionIconButton(String iconName, String id, String fallback) {
        VectorIcon icon = VectorIcon.get(iconName);
        if (icon == null) {
            return ImGui.smallButton(Ui.e(fallback) + "##" + id);
        }
        boolean clicked = ImGui.smallButton("   ##" + id);
        ImVec2 min = ImGui.getItemRectMin();
        ImVec2 max = ImGui.getItemRectMax();
        float side = ImGui.getFontSize();
        icon.draw(ImGui.getWindowDrawList(), min.x + 2, min.y + (max.y - min.y - side) / 2, side,
            ImGui.getColorU32(0));
        return clicked;
    }

    // ------------------------------------------------------------------ vanilla bind state

    private static void refreshVanillaState() {
        long now = System.currentTimeMillis();
        if (now - vanillaCheckedAt < VANILLA_REFRESH_MS || vanillaCheckedAt == Long.MIN_VALUE) {
            return;
        }
        vanillaCheckedAt = Long.MIN_VALUE;
        try {
            ClickToolBackend.querySuperpickaxe().thenAccept(state -> {
                try {
                    if (state != null && List.of("off", "single", "area", "recursive").contains(state)) {
                        vanillaSuperpickaxeState = state;
                    }
                } finally {
                    vanillaCheckedAt = now;
                }
            });
        } catch (Throwable t) {
            vanillaCheckedAt = now;
        }
    }
}
