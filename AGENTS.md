# AGENTS.md — Axiom: WorldEdit Tools

Client-only Fabric addon embedding WorldEdit into the Axiom editor (Minecraft **1.20.1–26.3 via
Stonecutter**, Java 17/21/25 per node, Axiom 6.1.5–6.2.x, WorldEdit 7.2.15–7.4.6, singleplayer
only; internal mod id `axiom_worldedit_gui`). Full details: **ARCHITECTURE.md** (line-accurate
module map, build internals, mixin table, tech-debt audit) and **docs/MULTIVERSION_PLAN.md**
(the javap-verified 8-target matrix). This file is the hard-rules shortlist.

## Build & verification

- `.\gradlew.bat buildAndCollect` — the primary build: builds all 8 nodes (1.20.1, 1.21.1,
  1.21.4, 1.21.8, 1.21.11, 26.1, 26.2, 26.3; Gradle 9.9.3 wrapper + Stonecutter 0.10.1 +
  loom-back-compat 0.4.3 + Loom 1.19.7) and copies every jar into `build/release/`. A single
  node: `.\gradlew.bat :<mc>:build` (e.g. `:26.3:build`); the ACTIVE version for the IDE /
  preprocessor is set in `stonecutter.gradle.kts` (`stonecutter active "26.3"`).
- `build.sh` is the alternate plain-javac build for 26.3 only; the multi-version path is
  `buildAndCollect`. Both produce the same jar name formula.
- Output: `build/release/axiom-worldedit-tools-<mod_version>+mc<mc>.jar` (node jars also land in
  `versions/<mc>/build/libs/`). `publish/build.gradle.kts` uploads those jars; keep the
  name/version formula identical everywhere (`mod.properties` + `stonecutter.properties.toml`).
- Version & mod metadata: `mod.properties` (`mod_version`, author, links, platform ids — read by
  `build.sh` and `publish/`) and `stonecutter.properties.toml` (`mod.version` mirrors
  `mod_version`, plus per-node deps: Fabric API, WorldEdit range, jar file names). Never hardcode
  a version anywhere else.
- NEVER run `installToPrism` or copy the jar into a live game instance unless the user explicitly asks.
- After building, verify GPL-3.0 compliance — zero shaded Axiom/WorldEdit classes, per jar:
  `tar -tf build/release/axiom-worldedit-tools-<ver>+mc<mc>.jar | Select-String "com/(moulberry|sk89q|enginehub)"`
  must print nothing. Only `dev/axiomwegui/**`, `assets/axiom_worldedit_gui/**`, fabric.mod.json,
  mixin configs and `LICENSE_axiom_worldedit_gui` may be inside.
- Axiom/WorldEdit compile against per-node local jars in `libs/<mc>/` (16 closed jars; checksums
  in docs/MULTIVERSION_PLAN.md §1.1); `libs/`, `versions/`, `build/` are gitignored and must
  never be committed or bundled.
- Version-sensitive code goes through the compat helpers (`dev.axiomwegui.compat.McNbt/McLevels/
  McBlocks/McRegistry/McInventory/McItemName`, `dev.axiomwegui.we.WePlatform/WeWorlds/WeNbt/
  WeIds/WePlacement`) or Stonecutter `//?` branches (boundaries in docs/MULTIVERSION_PLAN.md §4).
  Keep UI/journal/brush files free of inline `//?` clutter where a helper covers it.

## Hard invariants

1. **Client-only**: everything in the single source set `src/main`; `environment: "client"` in
   `fabric.mod.json`; mixins declared only in the `client` section. Zero `CustomPayload`,
   `PayloadTypeRegistry`, `ClientPlayNetworking`, no registered blocks/items/keys. All "server" work
   runs via `MinecraftServer.execute(...)`.
2. **Threading**:
   - WorldEdit/world access happens only on the integrated-server thread
     (`DirectBackend.run/onServer`, `BrushBackend.onServer`, `ClipboardBridge.onServer`); all
     `CompletableFuture`s complete on the client thread via `Minecraft.getInstance().execute`.
   - Client→server handoff: `volatile` (`SelectionSync.pending`, `AsyncOutput.target`) and
     `ThreadLocal` (`CommandContext` CURRENT/LAST/FROM_ADDON, `BrushBackend.CAPTURING`,
     `WorldEditMixin.AXIOMWEGUI$BEFORE`); fields touched by only one thread stay unsynchronized.
   - **Zero disk I/O on the ImGui render thread**: directory listing goes through
     `FilesPanel.SCANNER`, config writes through `GuiConfig.SAVER` (daemon executors publishing
     whole `volatile` snapshots; config file written to `.tmp` then atomically moved).
3. **World change**: any per-world/static state (caches, pending results, status messages, scroll
   markers, `ValueLists` fetches) must be cleared in a `reset()` and registered in
   `WeWindows.resetWorldState()`, which fires when the integrated-server instance changes or the
   client level changes (dimension change/respawn within the same server).
4. **UI & schema**:
   - Command forms are generated from `WeSchema` (the live Piston command tree) via `CommandForm` —
     NEVER hardcode command forms/argument lists; presets live in `ui/Presets`.
   - New windows: register the id constant, render call and `safely(...)` wrapper in `ui/WeWindows`
     (see `BRUSHES`/`BrushesWindow` for the pattern), open-state in `GuiConfig`, and reset logic in
     `resetWorldState()`.
   - Every user-visible string: `Tr.t("key", ...)` with the key present in BOTH
     `assets/axiom_worldedit_gui/lang/en_us.json` and `ru_ru.json` (key sets must stay identical).
   - Any string fed to ImGui text/button APIs must pass through `Ui.e(...)` (escapes `%` → `%%`);
     printf-style args stay raw inside `Tr.t` calls.
5. **Mixin safety** (the game must never crash because of this addon):
   - Every `@Inject`/`@Accessor`/`@Invoker`/`@Shadow` targets a foreign (Axiom/WorldEdit/vanilla)
     class with `remap = false` and `require = 0`; both mixin configs are `required: false` with
     `defaultRequire: 0`.
   - Handler bodies start with `MixinPlugin.mark("<subsystem>")` and wrap everything in
     `try { ... } catch (Throwable t) { MixinPlugin.degrade("<subsystem>", t); }`; missing
     subsystems surface as warnings in the `WeMenu` status area (`status.broken.*` lang keys).
   - New `@Accessor`/`@Invoker`/`@Shadow` target members MUST be registered in
     `MixinPlugin.ACCESSOR_MEMBERS` (`field:`/`method:` entries) and their mixin mapped in
     `MixinPlugin.SUBSYSTEMS`, or a renamed private member will crash the game at target-class
     load time (see `LevelDelegateProxyMixin`'s `method:setBlock`).
   - Degradation must turn the feature off (guards like `AxiomHistory.isAvailable()`), not fail.
6. **Depends**: Axiom `>=6.1.5 <6.3`, WorldEdit `>=7.4.6 <7.5`, loader `>=0.16`,
   minecraft `>26.2 <26.4`; WorldEditCUI only in `suggests`. Never add Fabric API to `depends`
   (the addon does not call its API; it is compile-classpath only).
7. **Publishing**: `publish/` is a separate Gradle project that uploads the built jar from `build/`
   to CurseForge/Modrinth; its changelog comes from the matching `## <version>` section of
   `CHANGELOG.md`. Never touch tokens in code (environment only).
8. **Git**: never commit `build/`, `.gradle/`, `libs/`, `run/` or any `.jar` other than
   `gradle/wrapper/gradle-wrapper.jar`; never push without being asked. `.gitattributes` enforces
   LF (`* text=auto eol=lf`) — do not introduce CRLF churn.

## Quick file map

- `AxiomWorldEditGui` — entrypoint (only `GuiConfig.load()` + log). `MixinPlugin` — mixin config
  plugin + hook health tracker (`mark`/`degrade`/`degraded`).
- `we/` — DirectBackend (command execution, validate, suggest, value lists), WeSchema (Piston tree
  → models), CommandContext/AsyncOutput/Console (output capture), Singleplayer (gates),
  ClipboardBridge.
- `selection/` — SelectionSync (Axiom ↔ WE, volatile snapshots, MAX_RASTERIZE 16M),
  AxiomShapeRegion/AxiomRegionSelector (exact-shape regions).
- `journal/` — Journal + AxiomHistory (WE changeSet → Axiom history entry, blocks AND biomes,
  Ctrl+Z shared undo; `pushCapturedOnly` for //feature///structure); WorldCapture (blocks bypassing
  WorldEdit, incl. direct chunk-section writes via BulkSectionAccess + `blockChanged` flush);
  SpreadTracker (fluid/gravity/cascade spread after an edit joins the same history entry).
- `brush/` — BrushBackend (//brush capture + stroke = one EditSession = one history entry),
  WeBrushTool (Axiom tool, 20 ms / 2 px dab throttle; `keybindId()="axiomwegui.brush"`,
  `iconChar()=0xE913`, `defaultKeybind()==0`).
- `tool/` — ClickToolBackend + WeClickTool (//tool click tools as one Axiom tool, continuous RMB
  drag stroke = one undo entry, `strokeModified` LongOpenHashSet dedup; `keybindId()="axiomwegui.click"`,
  `iconChar()=0xE922`); BlockInfo (/tool info snapshot).
- `ui/` — WeMenu (menu + degradation status), WeWindows (registry + safe render + world reset),
  OperationsWindow/CommandBrowserWindow/ConsoleWindow/BrushesWindow (icon grid, VectorIcon SVGs)/
  BrushOptions/ClickToolsSection (both with `writeState/loadState` for Axiom Global Presets:
  full form restore + immediate server reconfigure, empty-CompoundTag guard, `autoApply` suppression;
  BrushOptions also writes `"Block"` via `PatternField.firstBlockOfPattern` for the 3D tile icon)/
  FilesPanel/PatternField/MaskImport/CommandForm/Presets/ValueLists.
- `publish/` + `publishing/` — store upload project and store assets; `CHANGELOG.md`,
  `mod.properties`, `build.sh` — metadata and the alternate build path.
