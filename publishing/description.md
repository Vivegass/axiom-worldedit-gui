**Axiom: WorldEdit Tools** brings [WorldEdit](https://modrinth.com/mod/worldedit) into the [Axiom](https://modrinth.com/mod/axiom) editor. Every WorldEdit command gets a form, WorldEdit's brushes get their own tool tab, WorldEdit's click tools become drag-stroke Axiom tools, Axiom selections work with WorldEdit, and both mods share **one undo history** — Ctrl+Z in Axiom undoes WorldEdit edits too.

*Unofficial — not affiliated with or endorsed by Moulberry, the Axiom project or EngineHub.*

**Singleplayer only:** the addon runs WorldEdit on the integrated server.

![Painting snow with a WorldEdit brush in the Axiom editor](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/snow-brush.webp)

## Features

### 🖌️ WorldEdit brushes as Axiom tools
All of WorldEdit's brushes in a **WorldEdit** tab next to Axiom's Tools: shapes, terrain (smooth, raise, lower, erode, dilate, morph, gravity…), nature (forest, feature, snow, biome) and more.

- Paint the Axiom way: hold the right mouse button, **Ctrl + middle mouse drag** changes the radius, the brush shape is previewed under the cursor.
- Settings sit in *Tool Options* and apply instantly — sliders for sizes, searchable lists for tree types, shapes and items.
- A new brush starts with your active block; shape and radius carry over when you switch brushes.
- *Apply* and *Paint* modes for forest, set and item; an optional WorldEdit mask.

![The WorldEdit brushes tab with tooltips](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/brushes-tab.webp)

![Painting with a WorldEdit brush](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/forest-brush.webp)

### ⛏️ WorldEdit click tools with continuous drag
`//tool` becomes real Axiom tools: **stacker**, **cycler** (with radius and per-stroke block deduplication), **tree**, **deltree**, **floodfill**, **repl**, **info** and **superpickaxe** (`Single`, `Area`, `Recursive`).

- **Hold the right mouse button and drag** — stacker, floodfill and friends apply continuously along the whole stroke, not once per click.
- One stroke is **one step in the undo history**: Ctrl+Z undoes the entire drag in a single step.
- *info* opens a block info snapshot of what you are pointing at, straight from WorldEdit.

### 🎛️ Axiom Global Presets & keybinds (0.3.0+)
- Save a configured WorldEdit brush or click tool — sizes, patterns, masks, modes — as an **Axiom Global Preset** in Axiom's *Presets / Global Presets* widget, complete with a **3D block preview tile**, and load it back into any world.
- Bind a **dedicated hotkey** for the WorldEdit brush and click tools in Axiom's *Tools* keybind category, so switching between Axiom and WorldEdit tools is one key press.

### 🧱 Patterns with Axiom's block list
Pattern fields show Axiom's own block list with percentages. **Drag blocks** onto it from the hotbar, Inventory, Active Block or the Palette. Every pattern and mask is checked by WorldEdit's parser while you type, and *From Axiom* turns your Tool Masks mask into WorldEdit syntax.

### ⚙️ Operations, every command, console
- **Operations** window: what Axiom does not have — //naturalize, //overlay, //generate and //deform with formula presets, //regen, //feature, //structure, biomes, mobs, selection shapes (ellipsoid, cylinder, sphere), clipboard exchange, schematics and CraftScripts.
- **All commands**: all 185 WorldEdit commands with search, each with a form built from WorldEdit's own command tree.
- **Console** with WorldEdit's answers and a line for any command.

### 🔗 Selections and undo, shared
- Axiom's selection is what WorldEdit works on — including magic, lasso and freehand selections of any shape. WorldEdit's selection changes (//expand, //shift, the wand…) show up in Axiom.
- WorldEdit edits appear **instantly in the client world** and go into **Axiom's history**: Ctrl+Z, Ctrl+Y and the History window undo them together with Axiom's own edits. That includes **//feature** — even vanilla `ore_*` generators that write straight into chunk sections — and **//structure**, plus the blocks Minecraft reshapes after an edit: falling gravel and sand, flowing water and lava, grass dying under placed blocks and other **cascading spread** tracked by the addon into the same undo step.

Select a slice of terrain with Axiom's Box Select tool from the hotbar, run `//feature` — and `//set 0` strips the stone to show what it generated: 3D ore clusters floating cleanly inside the selection, instantly visible and fully undoable with one Ctrl+Z:

![Before and after: WorldEdit //feature ore veins generated inside an Axiom selection, instantly visible and undoable with Ctrl+Z](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/feature-ores-before-after.webp)

Axiom's selection *is* WorldEdit's selection: select with any Axiom tool, then run any WorldEdit command on it. Here a lasso selection of 10,798 blocks gets exactly 10,798 blocks changed by WorldEdit:

![A lasso selection in Axiom used by a WorldEdit command](https://raw.githubusercontent.com/Vivegass/axiom-worldedit-gui/main/publishing/media/gallery-selection-lasso.webp)

## Requirements

One jar per Minecraft version, built from the same sources with
[Stonecutter](https://stonecutter.kikugie.dev) — download the one that matches your game:

| Minecraft (jar target) | WorldEdit (Fabric) | Java |
|------------------------|--------------------|------|
| 1.20.1                 | 7.2.15             | 17   |
| 1.21.1 (also 1.21)     | 7.3.8              | 21   |
| 1.21.4                 | 7.3.11             | 21   |
| 1.21.8 (also 1.21.6–1.21.7) | 7.3.16        | 21   |
| 1.21.11 (also 1.21.9–1.21.10) | 7.4.2       | 21   |
| 26.1                   | 7.4.3              | 25   |
| 26.2                   | 7.4.5              | 25   |
| 26.3                   | 7.4.6              | 25   |

- Fabric Loader **0.16+**, Fabric API, **Axiom 6.1.5 – 6.2.0** and the matching WorldEdit (Fabric) are required on every version.
- Client-side; works in singleplayer worlds. **WorldEditCUI** is optional.
- The addon hooks into Axiom's internals, so each release targets one Axiom version line.
- On **1.20.1** the placement-target selector is disabled (WorldEdit 7.2.15 has no session placement) and blocks placed by tree features outside their edit may stay after undo — everything else works the same.

## Source & issues

Open source under GPL-3.0: [github.com/Vivegass/axiom-worldedit-gui](https://github.com/Vivegass/axiom-worldedit-gui). Bug reports and ideas are welcome in the [issue tracker](https://github.com/Vivegass/axiom-worldedit-gui/issues).
