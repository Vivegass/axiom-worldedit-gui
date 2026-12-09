package dev.axiomwegui.ui;

import com.moulberry.axiom.brush_shapes.BrushShape;
import com.moulberry.axiom.brush_shapes.CubeBrushShape;
import com.moulberry.axiom.brush_shapes.CylinderBrushShape;
import com.moulberry.axiom.brush_shapes.SphereBrushShape;
import com.sk89q.worldedit.WorldEdit;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.GuiConfig;
import dev.axiomwegui.Tr;
import dev.axiomwegui.brush.BrushBackend;
import dev.axiomwegui.compat.McNbt;
import dev.axiomwegui.we.DirectBackend;
import dev.axiomwegui.we.Singleplayer;
import dev.axiomwegui.we.WeCommand;
import dev.axiomwegui.we.WeResult;
import dev.axiomwegui.we.WeSchema;
import imgui.moulberry92.ImGui;
import imgui.moulberry92.ImVec2;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Tool Options of the WorldEdit brush tool: which brush, its settings, and an optional mask.
 * Settings apply by themselves a moment after they change; there is no apply button.
 */
public final class BrushOptions {
    private static final CommandForm.Cache FORMS = new CommandForm.Cache();
    /** Forms that already got the active block as their default pattern. */
    private static final Set<CommandForm> SEEDED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final PatternField MASK = new PatternField(DirectBackend.ParseKind.MASK, null);
    private static final long APPLY_DELAY_MS = 250;
    /** Radius the "raise limit" button writes into WorldEdit's configuration. */
    private static final int RAISED_LIMIT = 64;
    /** WorldEdit's properties are written off the render thread, like the config saver. */
    private static final java.util.concurrent.ExecutorService LIMIT_SAVER =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "AxiomWE-BrushLimit");
            thread.setDaemon(true);
            return thread;
        });

    private static String selected = "/brush sphere";
    private static long flashUntil = 0;

    private static String appliedKey = null;
    private static String pendingKey = null;
    private static long pendingSince = 0;
    private static CompletableFuture<WeResult> applying = null;
    private static WeResult lastResult = null;
    private static String limitMessage = null;

    /** The form of the brush that is selected right now; null before the first draw. */
    private static CommandForm currentForm = null;
    private static WeCommand currentBrush = null;

    private BrushOptions() {
    }

    public static String selectedBrush() {
        return selected;
    }

    public static void selectBrush(String path) {
        if (path != null && !path.isBlank()) {
            selected = path;
        }
    }

    // ------------------------------------------------------------------ brush families
    // A family is one brush as the player sees it: "forest" covers /brush forest, /brush apply ... forest
    // and /brush paint ... forest.

    private static final String DEFAULT_BRUSH = "/brush sphere";
    /** The variant last used per family, so switching back keeps the mode. */
    private static final Map<String, String> LAST_VARIANT = new java.util.HashMap<>();

    private static WeCommand find(List<WeCommand> brushes, String path) {
        for (WeCommand brush : brushes) {
            if (brush.path().equals(path)) {
                return brush;
            }
        }
        return null;
    }

    /** "" for a plain brush, "apply" or "paint" for the variants that act through a shape. */
    static String modeOf(WeCommand brush) {
        String rest = label(brush);
        if (rest.startsWith("apply ")) {
            return "apply";
        }
        if (rest.startsWith("paint ")) {
            return "paint";
        }
        return "";
    }

    static String familyOf(WeCommand brush) {
        String rest = label(brush);
        return modeOf(brush).isEmpty() ? rest : rest.substring(6);
    }

    /** Every brush family, in WorldEdit's order, empty until WorldEdit's commands are read. */
    public static List<String> families() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (WeCommand brush : brushCommands()) {
            out.add(familyOf(brush));
        }
        return List.copyOf(out);
    }

    /** The variants of a family: plain first, then apply, then paint. */
    static List<WeCommand> variants(String family) {
        List<WeCommand> out = new ArrayList<>();
        for (String mode : new String[] {"", "apply", "paint"}) {
            for (WeCommand brush : brushCommands()) {
                if (familyOf(brush).equals(family) && modeOf(brush).equals(mode)) {
                    out.add(brush);
                }
            }
        }
        return out;
    }

    /** The command whose description stands for the family. */
    public static WeCommand describe(String family) {
        List<WeCommand> variants = variants(family);
        return variants.isEmpty() ? null : variants.get(0);
    }

    public static String currentFamily() {
        WeCommand brush = find(brushCommands(), selected);
        return brush == null ? "sphere" : familyOf(brush);
    }

    /** Selects a family in the mode it was last used in, or its plain variant. */
    public static void selectFamily(String family) {
        List<WeCommand> variants = variants(family);
        if (variants.isEmpty()) {
            return;
        }
        String last = LAST_VARIANT.get(family);
        selected = last != null && find(variants, last) != null ? last : variants.get(0).path();
    }

    /** Called when the player paints before a brush is set up. */
    public static void flashNotConfigured() {
        flashUntil = System.currentTimeMillis() + 3000;
    }

    // ------------------------------------------------------------------ Global Presets NBT
    // The NBT of the Axiom tool (Tool.writeSettings/loadSettings): Global Presets saves it under
    // "Tool"/"Settings" and loads it with ToolManager.setTool + tool.reset + loadSettings, so restoring
    // here must also rebuild the brush in WorldEdit right away.

    /**
     * Everything the current brush needs: its command path, the full command line, every form field, the
     * mask, and the pattern's first block for the Global Presets tile icon. Call on the client thread;
     * works even before Tool Options was ever opened (then only the brush path is written).
     */
    public static void writeState(CompoundTag tag) {
        tag.putString("brush", selected);
        WeCommand brush = find(brushCommands(), selected);
        if (brush == null) {
            return; // WorldEdit's command tree is not ready yet; the type alone still selects the family.
        }
        CommandForm form = FORMS.get(brush, Presets.forCommand(brush.path()));
        String line = form.currentLine();
        if (line != null) {
            tag.putString("line", line);
        }
        CompoundTag fields = new CompoundTag();
        form.writeValues(fields);
        if (!fields.isEmpty()) {
            tag.put("fields", fields);
        }
        String mask = MASK.value();
        if (!mask.isEmpty()) {
            tag.putString("mask", mask);
        }
        String block = PatternField.firstBlockOfPattern(form.firstPatternValue());
        if (block != null) {
            // Global Presets draws the first "Block" string of the tool's settings on the preset tile.
            tag.putString("Block", block);
        }
    }

    /**
     * Restores the brush saved by {@link #writeState}: selects it, fills its form and mask, and rebuilds
     * it in WorldEdit right away, so the preset is ready to paint without another visit to Tool Options.
     * Safe on the empty tag Axiom loads every tool with; returns false when there is no usable brush in it.
     */
    public static boolean loadState(CompoundTag tag) {
        String path = McNbt.stringOr(tag, "brush", "");
        if (path.isEmpty()) {
            return false;
        }
        selectBrush(path);
        WeCommand brush = find(brushCommands(), selected);
        if (brush != null) {
            LAST_VARIANT.put(familyOf(brush), selected);
        }
        String mask = McNbt.stringOr(tag, "mask", "").trim();
        if (!mask.isEmpty()) {
            MASK.set(mask);
        }
        String line = McNbt.stringOr(tag, "line", "");
        if (brush != null) {
            CommandForm form = FORMS.get(brush, Presets.forCommand(brush.path()));
            CompoundTag fields = McNbt.compoundOrEmpty(tag, "fields");
            if (!fields.isEmpty()) {
                form.readValues(fields);
            }
            if (line.isEmpty()) {
                line = form.currentLine();
            }
        }
        if (line.isBlank()) {
            return false;
        }
        BrushBackend.configure(line.trim(), mask);
        // The loaded state is now the applied state: autoApply must not send the same command again.
        String key = line.trim() + "\n" + mask;
        appliedKey = key;
        pendingKey = key;
        return true;
    }

    // ------------------------------------------------------------------ give as item and copy

    /** Feedback of the last give/copy button press, transient like the "not configured" flash. */
    private static String actionMessage = null;
    private static boolean actionError = false;
    private static long actionUntil = 0;
    /** The give that is running; null when idle. */
    private static CompletableFuture<WeResult> giving = null;

    /** World change: a pending give and its feedback belong to the old world. */
    static void reset() {
        giving = null;
        actionMessage = null;
        actionError = false;
        actionUntil = 0;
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

    /**
     * Two ways to take the brush out of the editor: copy its command to the clipboard, or get the brush
     * as a named item bound to a tool in the inventory (singleplayer only).
     */
    private static void renderActions(CommandForm form) {
        if (giving != null && giving.isDone()) {
            WeResult result = giving.getNow(null);
            giving = null;
            if (result == null) {
                flashAction(Tr.t("brush.give_failed", "no result"), true);
            } else if (result.hasError()) {
                WeResult.Line error = null;
                for (WeResult.Line l : result.lines()) {
                    if (l.error()) {
                        error = l;
                    }
                }
                flashAction(error == null ? Tr.t("brush.give_failed", result.command()) : error.text(), true);
            } else if (!result.lines().isEmpty()) {
                flashAction(result.lines().get(result.lines().size() - 1).text(), false);
            }
        }

        String line = form.currentLine();
        String mask = MASK.hasError() ? "" : MASK.value();
        if (line != null) {
            ImGui.textDisabled(Ui.e(line));
            ImGui.sameLine();
        } else if (actionMessage == null || System.currentTimeMillis() >= actionUntil) {
            ImGui.textDisabled(Ui.e(Tr.t("brush.copy_no_command")));
            ImGui.sameLine();
        }
        if (actionIconButton("action_copy", "copy_command", Tr.t("brush.copy_command"))) {
            if (line == null) {
                flashAction(Tr.t("brush.copy_no_command"), true);
            } else {
                String chat = chatLine(line);
                Minecraft.getInstance().keyboardHandler.setClipboard(chat);
                flashAction(Tr.t("brush.copy_done", chat), false);
            }
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("brush.copy_command.tooltip")));
        }
        if (!mask.isBlank()) {
            ImGui.sameLine();
            if (ImGui.smallButton(Ui.e(Tr.t("brush.copy_mask")) + "##copy_mask")) {
                String chat = "/mask " + mask;
                Minecraft.getInstance().keyboardHandler.setClipboard(chat);
                flashAction(Tr.t("brush.copy_done", chat), false);
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(Ui.e(Tr.t("brush.copy_mask.tooltip")));
            }
        }
        ImGui.sameLine();
        if (actionIconButton("action_give_item", "give_item", Tr.t("brush.give_item"))) {
            if (!Singleplayer.active()) {
                flashAction(Tr.t("status.multiplayer"), true);
            } else if (line == null) {
                flashAction(Tr.t("brush.copy_no_command"), true);
            } else if (giving == null) {
                giving = BrushBackend.give(line, MASK.value());
            }
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip(Ui.e(Tr.t("brush.give_item.tooltip")));
        }

        if (actionMessage != null && System.currentTimeMillis() < actionUntil) {
            if (actionError) {
                Colors.error(actionMessage);
            } else {
                Colors.ok(actionMessage);
            }
        }
    }

    /** {@code /brush ...} in the form becomes {@code //brush ...}, the form the command takes in chat. */
    private static String chatLine(String line) {
        return line.startsWith("/") ? "/" + line : line;
    }

    // ------------------------------------------------------------------ radius and shape for the tool

    private static String radiusParam() {
        return currentForm == null ? null : radiusParam(currentForm);
    }

    private static String radiusParam(CommandForm form) {
        for (String name : new String[] {"radius", "brushSize", "size"}) {
            if (form.has(name)) {
                return name;
            }
        }
        return null;
    }

    /** Switching brushes keeps the shape and radius the player already set. */
    private static void carryOver(CommandForm from, CommandForm to) {
        String fromRadius = radiusParam(from);
        String toRadius = radiusParam(to);
        if (fromRadius != null && toRadius != null) {
            String value = from.valueOrDefault(fromRadius).trim();
            if (!value.isEmpty()) {
                to.setValue(toRadius, value);
            }
        }
        if (to.has("shape")) {
            String value = from.has("shape") ? from.valueOrDefault("shape").trim() : impliedShape(from);
            if (value != null && !value.isEmpty()) {
                to.setValue("shape", value);
            }
        }
    }

    /** The sphere and cylinder brushes have no shape setting; their shape is in their name. */
    private static String impliedShape(CommandForm form) {
        return switch (form.command().name()) {
            case "sphere" -> "sphere";
            case "cylinder", "cyl" -> "cyl";
            default -> null;
        };
    }

    /** The brush radius from the form, or -1 if this brush has none (e.g. the clipboard brush). */
    public static double radius() {
        String name = radiusParam();
        if (name == null) {
            return -1;
        }
        try {
            return Double.parseDouble(currentForm.valueOrDefault(name).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Sets the radius field; the change applies to the brush by itself. */
    public static void setRadius(int radius) {
        String name = radiusParam();
        if (name != null) {
            currentForm.setValue(name, Integer.toString(radius));
        }
    }

    /** WorldEdit's max-brush-radius setting (unlimited counts as 256). */
    public static int maxRadius() {
        try {
            int max = WorldEdit.getInstance().getConfiguration().maxBrushRadius;
            return max <= 0 ? 256 : max;
        } catch (RuntimeException e) {
            return 256;
        }
    }

    private static BrushShape cachedShape = null;
    private static String cachedShapeKey = null;

    /** The shape the brush covers at its current radius, for the preview; null if it has no radius. */
    public static BrushShape previewShape() {
        double r = radius();
        if (r < 0 || currentForm == null || currentBrush == null) {
            return null;
        }
        int radius = Math.max(0, (int) Math.round(r));
        String type;
        int height = 1;
        if (currentForm.has("shape")) {
            String shape = currentForm.valueOrDefault("shape").toLowerCase(Locale.ROOT);
            type = shape.startsWith("cub") ? "cube" : shape.startsWith("cyl") ? "cyl" : "sphere";
        } else if (currentBrush.name().equals("cylinder") || currentBrush.name().equals("cyl")) {
            type = "cyl";
            try {
                height = Math.max(1, Integer.parseInt(currentForm.valueOrDefault("height").trim()));
            } catch (NumberFormatException e) {
                height = 1;
            }
        } else {
            type = "sphere";
        }
        String key = type + ":" + radius + ":" + height;
        if (!key.equals(cachedShapeKey)) {
            cachedShapeKey = key;
            cachedShape = switch (type) {
                case "cube" -> CubeBrushShape.create(radius);
                case "cyl" -> CylinderBrushShape.create(radius, height);
                default -> SphereBrushShape.create(radius);
            };
        }
        return cachedShape;
    }

    // ------------------------------------------------------------------ window

    public static void render() {
        if (WeSchema.status() != WeSchema.Status.READY) {
            ImGui.textWrapped(Ui.e(WeMenu.statusLine()));
            return;
        }
        List<WeCommand> brushes = brushCommands();
        if (brushes.isEmpty()) {
            ImGui.textDisabled(Ui.e(Tr.t("brush.none_found")));
            return;
        }
        WeCommand current = find(brushes, selected);
        if (current == null) {
            current = find(brushes, DEFAULT_BRUSH);
        }
        if (current == null) {
            current = brushes.get(0);
        }
        selected = current.path();
        String family = familyOf(current);
        LAST_VARIANT.put(family, selected);

        ImGui.setNextItemWidth(-1);
        if (ImGui.beginCombo("##we_brush_type", family, 0)) {
            for (String name : families()) {
                if (ImGui.selectable(name + "##fam_" + name, name.equals(family))) {
                    selectFamily(name);
                }
                WeCommand described = describe(name);
                if (ImGui.isItemHovered() && described != null && !described.description().isEmpty()) {
                    ImGui.setTooltip(Ui.e(described.description()));
                }
            }
            ImGui.endCombo();
        }
        List<WeCommand> variants = variants(family);
        if (variants.size() > 1) {
            // forest, set and item come plain, as "apply" (every block of the shape) and as "paint" (scattered).
            for (int i = 0; i < variants.size(); i++) {
                WeCommand variant = variants.get(i);
                String mode = modeOf(variant);
                if (i > 0) {
                    ImGui.sameLine();
                }
                if (ImGui.radioButton(Tr.t("brush.mode." + (mode.isEmpty() ? "plain" : mode)) + "##mode_" + i, variant == current)) {
                    selected = variant.path();
                    LAST_VARIANT.put(family, selected);
                }
                if (ImGui.isItemHovered()) {
                    ImGui.setTooltip(Ui.e(Tr.t("brush.mode." + (mode.isEmpty() ? "plain" : mode) + ".tooltip")));
                }
            }
            current = find(brushes, selected);
        }

        CommandForm form = FORMS.get(current, Map.of()).withoutRunButton().withoutCopyButton();
        if (SEEDED.add(form)) {
            // A brush nobody has set up yet paints with Axiom's active block.
            form.fillUntouchedPatterns(PatternField.activeBlock());
        }
        if (currentForm != null && currentForm != form && GuiConfig.isBrushCarryOver()) {
            carryOver(currentForm, form);
        }
        currentForm = form;
        currentBrush = current;
        form.render();
        renderRadiusLimit();

        ImGui.separator();
        ImGui.text(Ui.e(Tr.t("brush.mask")));
        MASK.render("brush_mask", Tr.t("brush.mask_hint"));

        autoApply(form);

        boolean carry = GuiConfig.isBrushCarryOver();
        if (ImGui.checkbox(Tr.t("menu.brush_carry") + "##brush_carry", carry)) {
            GuiConfig.setBrushCarryOver(!carry);
        }

        ImGui.separator();
        if (lastResult != null && lastResult.hasError()) {
            ResultView.render(lastResult, false);
        }
        String summary = BrushBackend.summary();
        if (summary == null) {
            if (System.currentTimeMillis() < flashUntil) {
                Colors.error(Tr.t("brush.not_configured"));
            } else {
                ImGui.textDisabled(Ui.e(Tr.t("brush.not_configured")));
            }
        } else {
            Colors.ok(Tr.t("brush.active", summary));
        }
        ImGui.pushTextWrapPos(0);
        renderActions(form);
        ImGui.textDisabled(Ui.e(Tr.t("brush.how_to")));
        ImGui.popTextWrapPos();
    }

    /** Sends the brush settings to WorldEdit once they have stopped changing for a moment. */
    private static void autoApply(CommandForm form) {
        if (applying != null && applying.isDone()) {
            lastResult = applying.getNow(null);
            applying = null;
        }
        String line = form.currentLine();
        if (line == null || MASK.hasError()) {
            return;
        }
        String mask = MASK.value();
        String key = line + "\n" + mask;
        if (key.equals(appliedKey)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!key.equals(pendingKey)) {
            pendingKey = key;
            pendingSince = now;
            return;
        }
        if (now - pendingSince >= APPLY_DELAY_MS && applying == null) {
            appliedKey = key;
            applying = BrushBackend.configure(line, mask);
        }
    }

    /** WorldEdit refuses brushes larger than its max-brush-radius; offer to raise it. */
    private static void renderRadiusLimit() {
        double r = radius();
        int max = maxRadius();
        if (r <= max && limitMessage == null) {
            return;
        }
        if (r > max) {
            Colors.warn(Tr.t("brush.radius_limit", max));
            if (max < RAISED_LIMIT && ImGui.smallButton(Tr.t("brush.raise_limit", RAISED_LIMIT) + "##raise_limit")) {
                raiseLimitAsync();
            }
        }
        if (limitMessage != null) {
            ImGui.textDisabled(Ui.e(limitMessage));
        }
    }

    /** Writes the raised brush limit off the render thread; the message appears when it is done. */
    private static void raiseLimitAsync() {
        limitMessage = Tr.t("form.running");
        LIMIT_SAVER.execute(() -> {
            LimitWrite write = writeLimit();
            Minecraft.getInstance().execute(() -> {
                if (write.error() != null) {
                    limitMessage = write.error();
                } else {
                    limitMessage = Tr.t("brush.limit_raised", RAISED_LIMIT, write.path());
                    DirectBackend.run("/worldedit reload").thenAccept(r -> appliedKey = null);
                }
            });
        });
    }

    /** The result of one file write: the error message, or null when it worked. */
    private record LimitWrite(String error, String path) {
    }

    /** File part only: changes max-brush-radius in WorldEdit's worldedit.properties. */
    private static LimitWrite writeLimit() {
        Path file = null;
        try {
            file = WorldEdit.getInstance().getWorkingDirectoryPath("worldedit.properties");
            List<String> lines = new ArrayList<>(Files.readAllLines(file, StandardCharsets.ISO_8859_1));
            boolean found = false;
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).trim().startsWith("max-brush-radius=")) {
                    lines.set(i, "max-brush-radius=" + RAISED_LIMIT);
                    found = true;
                }
            }
            if (!found) {
                lines.add("max-brush-radius=" + RAISED_LIMIT);
            }
            Files.write(file, lines, StandardCharsets.ISO_8859_1);
            return new LimitWrite(null, file.toString());
        } catch (Exception e) {
            AxiomWorldEditGui.LOGGER.warn("Could not change max-brush-radius", e);
            return new LimitWrite(Tr.t("brush.limit_failed", e.toString()), file == null ? "" : file.toString());
        }
    }

    private static String label(WeCommand brush) {
        String path = brush.path();
        return path.startsWith("/brush ") ? path.substring("/brush ".length()) : path;
    }

    /** Every runnable //brush sub-command except unbinding. */
    private static List<WeCommand> brushCommands() {
        List<WeCommand> out = new ArrayList<>();
        for (WeCommand command : WeSchema.commands()) {
            if (command.path().equals("/brush")) {
                for (WeCommand child : command.children()) {
                    if (child.children().isEmpty()) {
                        if (!child.path().endsWith(" none")) {
                            out.add(child);
                        }
                    } else {
                        // //brush apply and //brush paint: their sub-commands carry the group's arguments.
                        out.addAll(child.children());
                    }
                }
            }
        }
        return out;
    }
}
