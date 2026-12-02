package dev.axiomwegui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Addon settings in {@code config/axiom-worldedit-gui.json}.
 * Window positions and sizes are not stored here: Axiom's imgui.ini keeps them.
 * Saving runs on a background thread so ImGui frames never block on disk I/O.
 */
public final class GuiConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("axiom-worldedit-gui.json");

    /** Config saving never runs on the render thread. */
    private static final ExecutorService SAVER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "axiom-we-gui-config-save");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * Effectively immutable snapshot: {@link Data#openWindows} is only ever replaced, never mutated in place,
     * so the background writer can serialize a consistent copy.
     */
    private static volatile Data data = new Data();

    private GuiConfig() {
    }

    /** What is written to disk. */
    private static final class Data {
        Set<String> openWindows = new LinkedHashSet<>();
        boolean journal = true;
        boolean hideCuiInEditor = true;
        boolean brushCarryOver = true;
        boolean brushesWindowIntroduced = false;
        int consoleLines = 200;
    }

    public static void load() {
        if (!Files.isRegularFile(FILE)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {
            Data loaded = GSON.fromJson(reader, Data.class);
            if (loaded != null) {
                if (loaded.openWindows == null) {
                    loaded.openWindows = new LinkedHashSet<>();
                }
                data = loaded;
            }
        } catch (Exception e) {
            AxiomWorldEditGui.LOGGER.warn("Could not read {}, using defaults", FILE, e);
        }
    }

    /**
     * Queues a write of the current settings on the background writer. At most one write runs at a time
     * and it always serializes the latest snapshot, so rapid toggles collapse safely. The file is written
     * to a temporary file first and atomically moved into place, so a crash mid-write cannot truncate it.
     */
    private static void save() {
        SAVER.execute(() -> {
            Data snapshot = data;
            try {
                Files.createDirectories(FILE.getParent());
                Path tmp = FILE.resolveSibling(FILE.getFileName().toString() + ".tmp");
                Files.writeString(tmp, GSON.toJson(snapshot), StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception e) {
                AxiomWorldEditGui.LOGGER.warn("Could not write {}", FILE, e);
            }
        });
    }

    /** Whether WorldEdit edits go to Axiom's undo history (Ctrl+Z) instead of WorldEdit's (//undo). */
    public static boolean isJournalEnabled() {
        return data.journal;
    }

    public static void setJournalEnabled(boolean enabled) {
        if (data.journal != enabled) {
            data.journal = enabled;
            save();
        }
    }

    /** Whether WorldEditCUI's selection lines are hidden while the Axiom editor is open. */
    public static boolean isHideCuiInEditor() {
        return data.hideCuiInEditor;
    }

    public static void setHideCuiInEditor(boolean hide) {
        if (data.hideCuiInEditor != hide) {
            data.hideCuiInEditor = hide;
            save();
        }
    }

    /** Whether switching brushes keeps the shape and radius of the previous brush. */
    public static boolean isBrushCarryOver() {
        return data.brushCarryOver;
    }

    public static void setBrushCarryOver(boolean carry) {
        if (data.brushCarryOver != carry) {
            data.brushCarryOver = carry;
            save();
        }
    }

    /** True exactly once: the first time the brushes window exists, so it can be opened for the player. */
    public static boolean introduceBrushesWindow() {
        if (data.brushesWindowIntroduced) {
            return false;
        }
        data.brushesWindowIntroduced = true;
        save();
        return true;
    }

    public static int consoleLines() {
        return Math.max(20, data.consoleLines);
    }

    public static boolean isWindowOpen(String id) {
        return data.openWindows.contains(id);
    }

    public static void setWindowOpen(String id, boolean open) {
        Set<String> next = new LinkedHashSet<>(data.openWindows);
        boolean changed = open ? next.add(id) : next.remove(id);
        if (changed) {
            data.openWindows = next;
            save();
        }
    }
}
