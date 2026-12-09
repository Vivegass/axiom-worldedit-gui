# Axiom: WorldEdit Tools

A client-side Fabric addon that brings WorldEdit into the [Axiom](https://axiom.moulberry.com/) editor.
Every WorldEdit command gets a form, WorldEdit's brushes get their own tool tab next to Axiom's tools,
Axiom selections of any shape work with WorldEdit, and both mods share one undo history, so Ctrl+Z in
Axiom also undoes WorldEdit edits.

*Unofficial: not affiliated with or endorsed by Moulberry, the Axiom project or EngineHub.*

**Singleplayer only.** The addon calls WorldEdit on the integrated server. On multiplayer servers the
menu says that it is unavailable.

![Painting snow with a WorldEdit brush in the Axiom editor](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/snow-brush.webp)

## Features

Everything is in the **WorldEdit** menu at the end of Axiom's menu bar.

### Operations window
- WorldEdit operations that Axiom does not have, grouped by task:
  - terrain: //naturalize, //overlay, //forest, //flora, /forestgen, /snow, /thaw, /green, /fixwater…
  - shapes and formulas: //generate and //deform with presets and a formula help, //line, //curve,
    //center, //revolve
  - world generation: //regen, //feature, //structure, biomes
  - mobs and entities, session settings (//gmask, //perf, //limit, //timeout)
- Pattern fields are checked by WorldEdit's own parser while you type. A pattern that is a mix of blocks
  is also shown as Axiom's block list (the one from the Noise Painter): a block icon and a percentage per
  row. Drag blocks onto it from the hotbar, Inventory, Active Block or the Palette; *Active block* adds
  Axiom's active block. Patterns that are more than a block list (tags, `#clipboard`…) stay text.
- Arguments with a fixed set of values (tree types, shapes, biomes, items, directions…) are dropdowns
  with search; the values come from WorldEdit and Minecraft. Sizes, densities and iterations are sliders.
- Mask fields have *From Axiom*: it turns the mask from Axiom's Tool Masks window into WorldEdit
  syntax (`below = grass_block` → `>grass_block`, `biome = plains` → `$plains`, `y > 64` → `=y>64`).
- Selection shapes: turn the selection box into an ellipsoid, cylinder or sphere (WorldEdit builds the
  shape, Axiom shows it as the selection), or back into a box.
- Clipboard: copy Axiom's clipboard into WorldEdit's and back. //rotate and //flip are applied.
- WorldEdit schematics: load a schematic into WorldEdit's clipboard or straight into Axiom's, and save
  the clipboard. CraftScripts: run the scripts from WorldEdit's scripts folder.

### All commands
All WorldEdit commands and sub-commands (185 in WorldEdit 7.4.6) with search. Each has a form built
from WorldEdit's own command tree, so the list always matches the installed WorldEdit version.

### Console
WorldEdit's answers to the commands sent from the addon, including the late answers of commands that
finish in the background (//distr, //count, //schem load). There is a line for typing any command, and
buttons for WorldEdit's own undo and redo.

### WorldEdit brushes
The **WorldEdit** tab (WorldEdit → Brushes; dock it next to Axiom's Tools) shows all of WorldEdit's
brushes as tool buttons, grouped into shapes, terrain, nature and other. Brushes that do what an Axiom
tool does wear that tool's icon with a "WE" mark.

- Pick a brush and paint with the right mouse button, the same way as Axiom's brushes: hold to paint,
  Ctrl + middle mouse drag changes the radius, and the brush shape is previewed under the cursor.
- Settings are in Tool Options and apply by themselves. A new brush starts with Axiom's active block.
  Shape and radius carry over when you switch brushes (can be turned off).
- forest, set and item work plain, as *Apply* (every block of a shape) or as *Paint* (scattered).
- An optional WorldEdit mask limits which blocks change. One stroke is one step in the undo history.

![The WorldEdit brushes tab with tooltips](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/brushes-tab.webp)

![Painting with a WorldEdit brush](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/forest-brush.webp)

### Click tools
The `//tool` click tools (`WeClickTool`) become real Axiom tools in the same **WorldEdit** tab:
**stacker**, **cycler** (with radius and per-stroke block deduplication), **tree**, **deltree**,
**floodfill**, **repl**, **info** and **superpickaxe** (`Single`, `Area`, `Recursive`).

- Hold the right mouse button and drag: stacker, floodfill and friends apply continuously along the
  whole stroke, not once per click.
- One stroke is one step in the undo history — Ctrl+Z undoes the entire drag in a single step.
- *info* shows a block info snapshot of what you are pointing at, straight from WorldEdit.

### Global Presets & keybinds
- Save a configured WorldEdit brush or click tool — sizes, patterns, masks, modes — as an **Axiom
  Global Preset** in Axiom's *Presets / Global Presets* widget, complete with a 3D block preview
  tile, and load it back into any world.
- Bind a dedicated hotkey for the WorldEdit brush and the click tools in Axiom's *Tools* keybind
  category, so switching between Axiom's and WorldEdit's tools is one key press.

### Selection
- Axiom's selection is what WorldEdit commands work on: boxes become WorldEdit cuboids, and free-shape
  selections (magic, lasso, freehand, expanded…) keep their exact shape.
- When a WorldEdit command changes the selection (//pos1, //expand, //shift, //sel, //paste -s…) or you
  click with the WorldEdit wand, the new selection appears in Axiom.
- While the editor is open, WorldEditCUI's selection lines are hidden, because Axiom already draws the
  same selection. This can be turned off in the menu.

![Selecting with Axiom's box select and running WorldEdit's //regen on it](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/selection-regen.webp)

### One undo history
WorldEdit edits are written into Axiom's history: Ctrl+Z, Ctrl+Y and Axiom's History window undo and
redo them in order with Axiom's own edits, including chests and other block entities, biome changes and
the blocks Minecraft reshapes next to an edit (grass under new snow, fences that connect). This works
for commands from the addon, commands typed in chat and brush strokes. Edits that change entities stay
in WorldEdit's history; the console marks them, and *WorldEdit undo* undoes them. The menu item
*Undo WorldEdit edits with Ctrl+Z* turns the shared history off.

Edits appear instantly in the client world — including **//feature** with vanilla `ore_*` generators
that write straight into chunk sections, and **//structure**. The **SpreadTracker** also folds the
cascade an edit triggers (falling gravel and sand, flowing water and lava) into the same undo step, so
one Ctrl+Z takes all of it back.

Select a slice of terrain with Axiom's Box Select tool from the hotbar, run `//feature`, then `//set 0`
to strip the stone — the 3D ore clusters it generated float cleanly inside the selection, and one
Ctrl+Z brings the whole thing back:

![Before and after: WorldEdit //feature ore veins generated inside an Axiom selection, instantly visible and undoable with Ctrl+Z](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/feature-ores-before-after.webp)

## Requirements

One jar per Minecraft version, built from the same sources with
[Stonecutter](https://stonecutter.kikugie.dev) — download the one that matches your game:

| Minecraft (jar target) | WorldEdit (Fabric) | Java |
|------------------------|--------------------|------|
| 1.20.1                 | 7.2.15             | 17   |
| 1.21.1 (also 1.21)     | 7.3.8              | 21   |
| 1.21.4                 | 7.3.11             | 21   |
| 1.21.8 (also 1.21.6–1.21.7) | 7.3.16      | 21   |
| 1.21.11 (also 1.21.9–1.21.10) | 7.4.2   | 21   |
| 26.1                   | 7.4.3              | 25   |
| 26.2                   | 7.4.5              | 25   |
| 26.3                   | 7.4.6              | 25   |

Fabric Loader 0.16 or newer and Axiom 6.1.5 – 6.2.0 are required on every version. WorldEditCUI is
optional. On 1.20.1 the placement-target selector is disabled (WorldEdit 7.2.15 has no session
placement) and blocks placed by tree features outside their edit may stay after undo — everything
else works the same.

## Building

Build all eight versions with Gradle (Stonecutter + Loom); the plain-javac script is the fast path
for 26.3 only. Both read the version and metadata from `mod.properties` /
`stonecutter.properties.toml`:

```sh
./gradlew.bat buildAndCollect   # all 8 jars -> build/release/axiom-worldedit-tools-<ver>+mc<mc>.jar
./gradlew.bat :26.3:build       # one node only
./build.sh                      # plain javac, MC 26.3 only, against the jars Prism Launcher has
./build.sh --install            # script's own install mode
```

The Gradle build needs the Axiom/WorldEdit jars of each node in `libs/<mc>/` (file names in
`stonecutter.properties.toml`, checksums in `docs/MULTIVERSION_PLAN.md §1.1`); `build.sh` uses the
Prism instance's jars directly, with defaults for the `PWGood__26.3` instance (overridable via
`JDK`, `PRISM`, `MODS`, `AXIOM`, `WORLDEDIT`, `FABRIC_API`).

## How it works

| Part | Where | What it does |
|------|-------|--------------|
| Menu and windows | `ui/`, `mixin/MainMenuBarMixin`, `mixin/EditorUIMixin` | ImGui windows drawn in Axiom's editor frame |
| Command schema | `we/WeSchema` | reads commands, arguments, defaults and flags from WorldEdit's command tree |
| Running commands | `we/DirectBackend`, `mixin/CoreMcPlayerMixin` | runs commands on the integrated server and collects WorldEdit's messages |
| Selection | `selection/`, `mixin/PlatformCommandManagerMixin`, `mixin/WorldEditMixin` | Axiom → WorldEdit before each command, WorldEdit → Axiom after it |
| Undo history | `journal/`, `mixin/LocalSessionMixin` | turns WorldEdit's change set into an Axiom history entry |
| Brushes | `brush/`, `ui/BrushesWindow`, `mixin/ToolManagerMixin` | captures the brush a //brush command builds and paints with it |
| Brush icons | `ui/VectorIcon`, `assets/.../icons/*.svg` | one-colour SVG icons drawn with ImGui lines |
| Clipboard and files | `we/ClipboardBridge`, `ui/FilesPanel` | moves clipboards between the mods, lists schematics and scripts |

## Known limits

- Singleplayer only, and not while the world is open to LAN.
- Free-shape Axiom selections cannot be expanded or contracted by WorldEdit (//expand, //contract);
  turn them into a box first.
- Edits that change entities are undone with *WorldEdit undo*, not Ctrl+Z. An edit that changes both
  blocks and biomes is two steps in Axiom's history.
- The addon relies on Axiom internals (menu bar, editor frame, history, tool list) and is built for
  Axiom 6.1.5–6.2.x.

## License

GPL-3.0-only, see [LICENSE](LICENSE). The addon calls WorldEdit's API, and WorldEdit is GPL-3.0.
The jar contains no code from Axiom. It only hooks into Axiom at runtime.
