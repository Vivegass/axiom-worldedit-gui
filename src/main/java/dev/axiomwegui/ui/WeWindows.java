package dev.axiomwegui.ui;

import dev.axiomwegui.AxiomWorldEditGui;
import dev.axiomwegui.GuiConfig;
import dev.axiomwegui.journal.SpreadTracker;
import dev.axiomwegui.selection.SelectionSync;
import dev.axiomwegui.we.PlacementTarget;
import dev.axiomwegui.we.Singleplayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.MinecraftServer;

/**
 * The addon's own editor windows. Axiom's {@code EditorWindowType} is an enum and cannot be extended,
 * so open/closed state lives in {@link GuiConfig}, and imgui.ini keeps position and size.
 */
public final class WeWindows {
    public static final String OPERATIONS = "operations";
    public static final String CONSOLE = "console";
    public static final String COMMANDS = "commands";
    public static final String BRUSHES = "brushes";

    private static MinecraftServer lastServer = null;
    private static ClientLevel lastLevel = null;

    private WeWindows() {
    }

    public static boolean isOpen(String id) {
        return GuiConfig.isWindowOpen(id);
    }

    public static void setOpen(String id, boolean open) {
        GuiConfig.setWindowOpen(id, open);
    }

    public static void toggle(String id) {
        setOpen(id, !isOpen(id));
    }

    /** Called every editor frame from EditorUI. A failing window must not take the whole editor down. */
    public static void renderAll() {
        Singleplayer.rememberLocalPlayer();
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        // A dimension change keeps the same integrated server but swaps the client level (Axiom 6.2.0
        // resets its own tools and selection then); per-world state from the old dimension must not leak.
        ClientLevel level = Minecraft.getInstance().level;
        if (server != lastServer || level != lastLevel) {
            lastServer = server;
            lastLevel = level;
            resetWorldState();
        }
        safely(OPERATIONS, OperationsWindow::render);
        safely(CONSOLE, ConsoleWindow::render);
        safely(COMMANDS, CommandBrowserWindow::render);
        if (GuiConfig.introduceBrushesWindow()) {
            // New in this version: show the brushes window once; after that it stays as the player leaves it.
            setOpen(BRUSHES, true);
        }
        safely(BRUSHES, BrushesWindow::render);
        safely("block_info", ClickToolsSection::renderInfoHud);
    }

    /**
     * Unified reset on world change: nothing from the previous world may leak into the new one — not the
     * selection sync, not a pending schematic load, not console scroll state, not status messages.
     */
    private static void resetWorldState() {
        SelectionSync.reset();
        SpreadTracker.reset();
        ConsoleWindow.reset();
        FilesPanel.reset();
        OperationsWindow.reset();
        PlacementTarget.reset();
        ClickToolsSection.reset();
        ValueLists.reset();
        BrushOptions.reset();
    }

    private static void safely(String id, Runnable window) {
        try {
            window.run();
        } catch (RuntimeException e) {
            AxiomWorldEditGui.LOGGER.error("Window {} failed, closing it", id, e);
            setOpen(id, false);
        }
    }
}
