package dev.axiomwegui.ui;

import com.sk89q.worldedit.WorldEdit;
import dev.axiomwegui.Tr;
import dev.axiomwegui.we.ClipboardBridge;
import dev.axiomwegui.we.DirectBackend;
import imgui.moulberry92.ImGui;
import imgui.moulberry92.type.ImString;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * WorldEdit's schematic folder and CraftScripts folder: load a schematic into the WorldEdit clipboard (and on
 * into Axiom's), save the clipboard, run a script. Lists are re-read every few seconds on a background
 * thread; the render thread only ever reads immutable snapshots.
 */
final class FilesPanel {
    private static final long RESCAN_MS = 3000;

    /** Directory listing never runs on the ImGui render thread. */
    private static final ExecutorService SCANNER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "axiom-we-gui-file-scan");
        thread.setDaemon(true);
        return thread;
    });
    /** Guards against overlapping scans while one is still in flight. */
    private static final AtomicBoolean scanning = new AtomicBoolean(false);

    private static final ImString SAVE_NAME = new ImString(128);
    private static final ImString SCRIPT_ARGS = new ImString(256);
    /** Immutable snapshots, swapped as a whole after each background scan; only read on the render thread. */
    private static volatile List<String> schematics = List.of();
    private static volatile List<String> scripts = List.of();
    /** Folder paths from the last scan, for display; the render thread never resolves them itself. */
    private static volatile Path schematicsDir = null;
    private static volatile Path scriptsDir = null;
    private static volatile long scannedAt = 0;
    private static volatile String message = null;

    private FilesPanel() {
    }

    /** //schem load finishes on a worker thread; its answer arrives later as extra result lines. */
    private static dev.axiomwegui.we.WeResult pendingLoad = null;
    private static long pendingSince = 0;
    /** Lines the command printed before returning (e.g. "please wait"); the answer is any line after them. */
    private static int pendingInitialLines = 0;
    private static final long LOAD_TIMEOUT_MS = 15000;

    /** World change: forget everything from the previous world, including a pending schematic load. */
    static void reset() {
        pendingLoad = null;
        pendingSince = 0;
        pendingInitialLines = 0;
        message = null;
        schematics = List.of();
        scripts = List.of();
        schematicsDir = null;
        scriptsDir = null;
        scannedAt = 0;
    }

    private static void tickPendingLoad() {
        if (pendingLoad == null) {
            return;
        }
        boolean answered = pendingLoad.hasError() || pendingLoad.lines().size() > pendingInitialLines;
        if (!answered && System.currentTimeMillis() - pendingSince < LOAD_TIMEOUT_MS) {
            return;
        }
        dev.axiomwegui.we.WeResult r = pendingLoad;
        pendingLoad = null;
        if (r.hasError() || !answered) {
            message = answered ? summary(r) : Tr.t("files.load_timeout");
            return;
        }
        ClipboardBridge.worldEditToAxiom().thenAccept(m -> message = m);
    }

    static void renderSchematics() {
        rescan();
        tickPendingLoad();
        Path dir = schematicsDir;
        ImGui.textDisabled(Ui.e(Tr.t("files.folder", dir == null ? "?" : dir.toString())));
        if (schematics.isEmpty()) {
            ImGui.textDisabled(Ui.e(Tr.t("files.no_schematics")));
        }
        for (String name : schematics) {
            ImGui.pushID("schem_" + name);
            if (ImGui.smallButton(Tr.t("files.load"))) {
                message = Tr.t("form.running");
                DirectBackend.run("//schem load \"" + name + "\"").thenAccept(r -> message = summary(r));
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(Ui.e(Tr.t("files.load.tooltip")));
            }
            ImGui.sameLine();
            if (ImGui.smallButton(Tr.t("files.load_axiom"))) {
                message = Tr.t("form.running");
                DirectBackend.run("//schem load \"" + name + "\"").thenAccept(r -> {
                    pendingLoad = r;
                    pendingInitialLines = r.lines().size();
                    pendingSince = System.currentTimeMillis();
                });
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip(Ui.e(Tr.t("files.load_axiom.tooltip")));
            }
            ImGui.sameLine();
            ImGui.text(Ui.e(name));
            ImGui.popID();
        }
        ImGui.setNextItemWidth(Math.max(80, ImGui.getContentRegionAvailX() - ImGui.calcTextSizeX(Tr.t("files.save")) - 24));
        ImGui.inputTextWithHint("##schem_save_name", Tr.t("files.save_hint"), SAVE_NAME);
        ImGui.sameLine();
        if (ImGui.button(Tr.t("files.save") + "##schem_save")) {
            String name = SAVE_NAME.get().trim();
            if (!name.isEmpty()) {
                message = Tr.t("form.running");
                DirectBackend.run("//schem save \"" + name + "\"").thenAccept(r -> {
                    message = summary(r);
                    scannedAt = 0;
                });
            }
        }
        if (message != null) {
            ImGui.pushTextWrapPos(0);
            ImGui.textDisabled(Ui.e(message));
            ImGui.popTextWrapPos();
        }
    }

    static void renderScripts() {
        rescan();
        Path dir = scriptsDir;
        ImGui.textDisabled(Ui.e(Tr.t("files.folder", dir == null ? "?" : dir.toString())));
        if (scripts.isEmpty()) {
            ImGui.textDisabled(Ui.e(Tr.t("files.no_scripts")));
            return;
        }
        ImGui.setNextItemWidth(-1);
        ImGui.inputTextWithHint("##script_args", Tr.t("files.script_args"), SCRIPT_ARGS);
        for (String name : scripts) {
            ImGui.pushID("script_" + name);
            if (ImGui.smallButton(Tr.t("form.run"))) {
                String args = SCRIPT_ARGS.get().trim();
                DirectBackend.run("/cs " + name + (args.isEmpty() ? "" : " " + args));
            }
            ImGui.sameLine();
            ImGui.text(Ui.e(name));
            ImGui.popID();
        }
    }

    private static String summary(dev.axiomwegui.we.WeResult r) {
        return r.lines().isEmpty() ? r.command() : r.lines().get(r.lines().size() - 1).text();
    }

    /**
     * Called every frame: kicks off at most one background scan per interval. WorldEdit's configuration
     * references are captured here on the render thread; the background task only touches the captured
     * values, never WorldEdit state, and publishes immutable snapshots when done.
     */
    private static void rescan() {
        long now = System.currentTimeMillis();
        if (now - scannedAt < RESCAN_MS) {
            return;
        }
        if (!scanning.compareAndSet(false, true)) {
            return; // a scan is already running
        }
        scannedAt = now;
        final WorldEdit we;
        final String schematicsDirName;
        final String scriptsDirName;
        try {
            we = WorldEdit.getInstance();
            schematicsDirName = we.getConfiguration().saveDir;
            scriptsDirName = we.getConfiguration().scriptsDir;
        } catch (RuntimeException e) {
            scanning.set(false);
            return;
        }
        SCANNER.execute(() -> {
            try {
                Path schemDir = we.getWorkingDirectoryPath(schematicsDirName);
                Path scriptDir = we.getWorkingDirectoryPath(scriptsDirName);
                List<String> schems = list(schemDir, ".schem", ".schematic", ".nbt");
                List<String> scriptsList = list(scriptDir, ".js");
                schematicsDir = schemDir;
                scriptsDir = scriptDir;
                schematics = schems;
                scripts = scriptsList;
            } catch (RuntimeException e) {
                // keep the previous snapshot
            } finally {
                scanning.set(false);
            }
        });
    }

    private static List<String> list(Path dir, String... extensions) {
        List<String> out = new ArrayList<>();
        if (dir == null || !Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(Files::isRegularFile).forEach(p -> {
                String name = p.getFileName().toString();
                String lower = name.toLowerCase(Locale.ROOT);
                for (String ext : extensions) {
                    if (lower.endsWith(ext)) {
                        out.add(name);
                        return;
                    }
                }
            });
        } catch (IOException ignored) {
            // the folder may be gone; show nothing
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }
}
