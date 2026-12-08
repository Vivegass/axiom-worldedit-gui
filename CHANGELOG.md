# Changelog

## 0.3.0+mc26.3

2026-12-08 — first release on Modrinth and CurseForge, for Minecraft 26.3, Axiom 6.1.5–6.2.0
(default build jar Axiom 6.2.0; one binary also runs on 6.1.5) and WorldEdit 7.4.6.

### Added

- **Brushes tab**: all WorldEdit brushes as tool buttons in their own *WorldEdit* tab, grouped, with icons.
  forest, set and item have a *Plain / Apply / Paint* mode instead of separate entries.
- **Click tools as an Axiom tool** (`axiomwegui.click`, icon glyph `0xE922`): WorldEdit's non-brush tools —
  `stacker`, `tree`, `floodfill`, `repl`, `deltree`, `cycler` and `info` — plus the superpickaxe
  (Single / Area / Recursive, with range), in a Tool Options icon grid with generated forms.
  Holding the right mouse button drags continuously like a brush: one drag is one Ctrl+Z entry,
  Shift + right mouse locks in the secondary action (`cycler` backwards, `repl` pick) for the whole
  stroke, and `info` stays a single click with a block-info HUD. `farwand` and `lrbuild` remain
  available through their generated `/tool …` command forms in the command reference.
- **Cycler radius** (0 = native single block, 1–16 = sphere) and per-stroke block deduplication:
  positions a stroke already changed — its own `stacker` extrusion, a new tree, overlapping
  `cycler`/`tree` spheres — are never re-processed within that stroke, so held-drag painting
  does not scramble or pile up towards the camera.
- **Axiom 6.2.0 / axiom-utilities integration — Global Presets**: both tools
  (`axiomwegui.brush`, glyph `0xE913` — deliberately not `0xE912`, which axiom-utilities uses for its
  custom tools — and `axiomwegui.click`, glyph `0xE922`, both with no default keybind) fully save and
  restore through Global Presets / PresetWidget: selected tool, every form value, mask, cycler radius
  and superpickaxe mode/range. Restoring a preset rebuilds the tool in WorldEdit immediately, and a
  brush preset tile shows the pattern's first block as a 3D block icon.
- **Placement target** in the operations window (camera / selection / player): radius commands in the
  terrain, shapes and entities groups now act at the chosen target instead of the editor's frozen
  player body.
- **Block lists for patterns**: Axiom's block list with percentages, drag and drop from the hotbar,
  Inventory, Active Block and Palette.
- **Dropdowns and sliders**: tree types, shapes, biomes, items and other fixed values are searchable
  dropdowns; sizes, densities and iterations are sliders. New form presets for `/fill`, `/fillr`,
  `/cone`, `/pyramid`, `/tool floodfill` and `/tool stacker`.
- **Creative-hotbar selection sync**: Axiom builder tools outside the editor (pos1/pos2, magic select,
  Erase) now sync their selection to WorldEdit once per change, editor open or closed.

### Changed

- **Brushes paint like Axiom's**: hold the right mouse button to paint, Ctrl + middle mouse drag for the
  radius, shape preview under the cursor, settings apply by themselves, no gaps when moving fast.
  New brushes start with the active block; shape and radius carry over between brushes (optional).
- **Collapsible tool settings**: operation groups and command forms are collapsed tree nodes, so the
  windows stay compact; tool settings sections collapse the same way.
- **One jar for Axiom 6.1.5 and 6.2.0**: changed 6.2.0 signatures (`SimpleRadiusAdjustment`,
  selection sizes, `Dispatcher` history path) are resolved at runtime instead of pinning one version.
- **Performance**: hot paths use primitive fastutil collections (`LongOpenHashSet` and friends) with
  zero `Long` boxing — stroke deduplication, world capture and spread tracking included.
- WorldEdit block-change limits are handled per action: a user's smaller limit is respected, the
  stacker's temporary cap is restored exactly afterwards, and the brush radius-limit hint can raise
  the configured maximum off the render thread.

### Fixed

- **Undo and instant visibility for `//feature` and `//structure`**: generation that writes straight
  into chunk sections (the `ore_*` generators) is now recorded in the shared Ctrl+Z history and
  announced to the client immediately (`blockChanged` flush), instead of appearing only after a
  neighbour update and never being undoable. The same capture covers `//feature` brush strokes.
- **Superpickaxe and floodfill undo**: Single (WorldEdit itself never recorded the single-block
  superpickaxe edit), Area and Recursive breaks are now one shared-history entry per stroke.
  Cascading physics and fluid spread after an edit — water flowing, sand falling, crops growing —
  is tracked into the same history entry (`SpreadTracker`), so Ctrl+Z reverts the whole waterfall
  and redo restores the final picture, instead of the spread flowing back into the reverted area.
- **Undo**: biome brushes, fallen trees and other generated features, and blocks that Minecraft reshapes
  next to an edit (snowy grass, fences) are now undone with Ctrl+Z.
- Fixed: the extinguish brush removed every block instead of only fire.
- Fixed: a crash when picking a value from a dropdown.

## 0.2.0

First version on GitHub: WorldEdit menu, operations window, forms for all commands, console, brush tool,
selection sync both ways, shared undo history.
