package dev.axiomwegui.ui;

import com.moulberry.axiom.tools.ToolManager;
import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.GuiConfig;
import dev.axiomwegui.MixinPlugin;
import dev.axiomwegui.Tr;
import dev.axiomwegui.brush.WeBrushTool;
import dev.axiomwegui.we.WeSchema;
import imgui.moulberry92.ImGui;

/** The "WorldEdit" menu at the end of Axiom's main menu bar. */
public final class WeMenu {
    /** Menu frames after which a hook that never ran counts as failed. */
    private static final int GRACE_FRAMES = 120;

    private static int frames;

    private WeMenu() {
    }

    public static void render() {
        frames++;
        checkTools();
        if (frames >= GRACE_FRAMES && !MixinPlugin.isMarked("ui.windows")) {
            MixinPlugin.degrade("ui", "the WorldEdit windows hook did not run");
        }
        if (!ImGui.beginMenu(Tr.t("menu") + "##axiom_we_menu")) {
            return;
        }
        try {
            boolean ready = WeSchema.status() == WeSchema.Status.READY;
            item("menu.brushes", WeWindows.BRUSHES, ready);
            item("menu.operations", WeWindows.OPERATIONS, ready);
            item("menu.console", WeWindows.CONSOLE, ready);
            item("menu.commands", WeWindows.COMMANDS, ready);
            ImGui.separator();
            boolean journal = GuiConfig.isJournalEnabled();
            if (ImGui.menuItem(Tr.t("menu.journal") + "##axiom_we_menu_journal", "", journal, ready)) {
                GuiConfig.setJournalEnabled(!journal);
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(Ui.e(Tr.t("console.journal_toggle.tooltip")));
            }
            boolean hideCui = GuiConfig.isHideCuiInEditor();
            if (ImGui.menuItem(Tr.t("menu.hide_cui") + "##axiom_we_menu_cui", "", hideCui, true)) {
                GuiConfig.setHideCuiInEditor(!hideCui);
            }
            boolean carry = GuiConfig.isBrushCarryOver();
            if (ImGui.menuItem(Tr.t("menu.brush_carry") + "##axiom_we_menu_carry", "", carry, true)) {
                GuiConfig.setBrushCarryOver(!carry);
            }
            ImGui.separator();
            ImGui.textDisabled(Ui.e(statusLine()));
            for (String subsystem : MixinPlugin.degraded()) {
                Colors.warn(Tr.t(statusKey(subsystem)));
            }
            ImGui.textDisabled(Ui.e(Tr.t("menu.about", AxiomWorldEditGui.version())));
        } finally {
            ImGui.endMenu();
        }
    }

    /**
     * Positive check that the brush hook ran: once Axiom's own tools are on the list, the WorldEdit
     * brush should be too. Also proves {@code ToolManager} still has the API the mixin uses.
     */
    private static void checkTools() {
        try {
            var tools = ToolManager.getTools();
            if (tools == null || tools.isEmpty()) {
                return;
            }
            if (tools.contains(WeBrushTool.INSTANCE)) {
                MixinPlugin.mark("tools");
            } else if (!MixinPlugin.isMarked("tools")) {
                MixinPlugin.degrade("tools", "the WorldEdit brush is not in Axiom's tool list");
            }
        } catch (Throwable t) {
            MixinPlugin.degrade("tools", t);
        }
    }

    private static String statusKey(String subsystem) {
        return "journal".equals(subsystem) ? "status.journal_broken" : "status.broken." + subsystem;
    }

    private static void item(String key, String window, boolean enabled) {
        if (ImGui.menuItem(Tr.t(key) + "##axiom_we_" + window, "", WeWindows.isOpen(window), enabled)) {
            WeWindows.toggle(window);
        }
    }

    static String statusLine() {
        return switch (WeSchema.status()) {
            case MULTIPLAYER -> Tr.t("status.multiplayer");
            case STARTING -> Tr.t("status.starting");
            case READY -> Tr.t("status.ready", WeSchema.worldEditVersion());
        };
    }
}
