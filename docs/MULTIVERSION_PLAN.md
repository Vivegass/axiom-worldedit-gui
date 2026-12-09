# Multi-Version Migration Plan — Stonecutter for 8 Minecraft targets

Status: **plan / Phase 1 (read-only audit)**. Baseline: commit `b0def5e`, tag `v0.3.0`
(MC 26.3, Java 25, Axiom 6.1.5–6.2.0, WorldEdit 7.4.6).
Reference project: `..\axiom-utilities` (read-only; Stonecutter 0.10.1, Loom back-compat 0.4.3).

This plan was produced by **bytecode inspection** (`javap` from JDK 25.0.2) of the real
Axiom, WorldEdit and Minecraft jars for every target, not by guessing from changelogs.
Section 1.5 lists exactly what was verified and what still needs a Phase 2 runtime check.

---

## 0. Executive summary

- **8 targets** (the exact list in `axiom-utilities/settings.gradle.kts:26`):
  `1.20.1`, `1.21.1`, `1.21.4`, `1.21.8`, `1.21.11`, `26.1`, `26.2`, `26.3`.
- **All 8 have an official WorldEdit Fabric build**, but not the same one: 7.2.15 / 7.3.8 /
  7.3.11 / 7.3.16 / 7.4.2 / 7.4.3 / 7.4.5 / 7.4.6 respectively. Nothing needs to be
  borrowed from an adjacent version, but the API differences must be absorbed.
- **Axiom is one release (6.2.0) on all 8 targets** (6.1.5 remains the runtime minimum).
  A `javap` diff of every Axiom class the addon uses against 26.3 found **no missing public
  members** in any Axiom build; the only differences are synthetic lambdas and
  Minecraft-type mappings.
- **The biggest WorldEdit break is the platform package move at 26.1**:
  `coremc.internal.CoreMcPlayer/CoreMcWorld/CoreMcServerLevelDelegateProxy/NBTConverter`
  exist only in 7.4.3+ (26.x); 1.20.1–1.21.11 have `fabric.FabricPlayer/FabricWorld/FabricPlatform`
  and `fabric.internal.NBTConverter`. `FabricAdapter` also switched from static `adapt(...)`
  to an instance `FabricAdapter.get()` at 26.1.
- **The biggest vanilla breaks sit between 1.21.1/1.21.4 and 1.21.4/1.21.8**:
  `LevelHeightAccessor#getMinY/getMaxY`, `RegistryAccess#lookupOrThrow`, the 7-argument
  `BlockState#updateShape`, the `CompoundTag` Optional getters
  (`getStringOr`/`getCompoundOrEmpty`/…), and `Inventory#getSelectedItem/setSelectedItem`.
  `ResourceLocation` was renamed `Identifier` at 1.21.11.
- **Java 17 is already satisfied**: the entire current source compiles cleanly with
  `javac --release 17` (also 21 and 25) against the 26.3 classpath. No source rewrite is
  needed for the language level; only the mixin `compatibilityLevel` and per-node toolchain
  must change.
- **Mixin strategy**: on obfuscated nodes vanilla targets use default `remap = true`
  (Loom refmap), Axiom/WorldEdit targets stay `remap = false`. No target descriptor of a
  mod-targeting mixin contains a Minecraft type, so **no intermediary descriptor strings are
  needed** anywhere (unlike `axiom-utilities`' `RayCasterMixin`).

---

## 1. Target matrix

### 1.1 Versions and dependencies

`Loader` = Fabric Loader; `Fabric API` = latest build published for that MC line at plan time
(the mod itself does not call Fabric API, but WorldEdit's Fabric jar requires its modules at
runtime and it is kept on the compile classpath for safety). `Axiom` = 6.2.0 for every node;
`WorldEdit` = newest official Fabric build for that MC line.

| Node | Java | Loader | Fabric API | Axiom | Axiom Modrinth file (version id / sha1) | WorldEdit | WE Modrinth file (version id / sha1) | Names |
|---|---|---|---|---|---|---|---|---|
| 1.20.1 | 17 | 0.20.1 | 0.92.13+1.20.1 | 6.2.0 | `F2vM9sMw` / `12768112d1b45600222d2fd55ba2ac1a6facc3d2` | 7.2.15 | `Wrlqaul6` / `9c52765ca56f917ef8cbafc20e9a4f45c346508f` | Intermediary |
| 1.21.1 | 21 | 0.20.1 | 0.116.19+1.21.1 | 6.2.0 | `RswBC8cH` / `84b64d89e999de3c6dd71cb8a73ea80a46224caf` | 7.3.8 | `WTAFvuRx` / `924fe181a29bd66be6783f6d589968ab0ee02250` | Intermediary |
| 1.21.4 | 21 | 0.20.1 | 0.119.4+1.21.4 | 6.2.0 | `AiuWX0pS` / `33cd7b5b9f7393a5a8a652979f8cd0aed7dd718e` | 7.3.11 | `bxlboAan` / `0ed5b3d41e4d768ac84179e0c93c2ee796313e04` | Intermediary |
| 1.21.8 | 21 | 0.20.1 | 0.136.1+1.21.8 | 6.2.0 | `UBkr095o` / `e5d97187256246e653756a81a32ae4922d87edb9` | 7.3.16 | `R846T4GX` / `c288a54e8b840ee854e1301ed28784b3c3ac1d6c` | Intermediary |
| 1.21.11 | 21 | 0.20.1 | 0.141.7+1.21.11 | 6.2.0 | `cSjt1iIM` / `e2a6f5574dd4151a541c95b4582fa03e2e7c5e65` | 7.4.2 | `oY3E2pzA` / `2f5c35ab2d0dffa1be99ed6016132596949e59b3` | Intermediary |
| 26.1 | 25 | 0.20.1 | 0.155.4+26.1.2 | 6.2.0 | `vFPVdKvO` / `d4629f3b88946b4797804f2b009d9de038195b9c` | 7.4.3 | `gjsLvJfW` / `87dc85780868e38885d188a60fc7f9f7d8be5277` | Unobfuscated |
| 26.2 | 25 | 0.20.1 | 0.161.1+26.2 | 6.2.0 | `qoFbsbrX` / `fff5f5a955bfa3436db9060598fb925f4eeea3f6` | 7.4.5 | `6YnCYPwc` / `7d909b53f5fb76756bca1db08113151304cc173a` | Unobfuscated |
| 26.3 | 25 | 0.20.1 | 0.166.2+26.3 (keep; latest 0.169.0+26.3) | 6.2.0 | `6TeiqRRk` / `04fa34b9eb5cada5d772017b926aad14cc558027` | 7.4.6 | `ByRNkO83` / `8f7962199ec8b3fef214b7f81c07fcf2d1eac28f` | Unobfuscated |

Modrinth download URLs:

- Axiom: `https://cdn.modrinth.com/data/N6n5dqoA/versions/<version-id>/Axiom-6.2.0-for-MC<mc>.jar`
- WorldEdit: `https://cdn.modrinth.com/data/1u6JkXh5/versions/<version-id>/worldedit-mod-<we>.jar`

Jar class-file levels (verified with `javap -v`):

| Artifact | 1.20.1 | 1.21.x | 26.x |
|---|---|---|---|
| Axiom 6.2.0 | Java 17 (61) | Java 17 (61) | Java 25 (69) |
| WorldEdit | Java 8 (52) on 7.2.15 | Java 21 (65) on 7.3.x/7.4.2 | Java 25 (69) on 7.4.3+ |

### 1.2 WorldEdit Fabric coverage

Every target has an official Fabric artifact, but the newest one differs per line:

| Node | Newest Fabric WE | Note |
|---|---|---|
| 1.20.1 | 7.2.15 | last 7.2.x Fabric build; different history/`BaseBlock` API |
| 1.21.1 | 7.3.8 | first line with `Placement`, record-style change accessors |
| 1.21.4 | 7.3.11 | first line with `BlockTool#createEditSession/requireWorld` |
| 1.21.8 | 7.3.16 | **no 7.4.x Fabric build for 1.21.8** |
| 1.21.11 | 7.4.2 | 7.4.x line starts here; still `fabric.*` platform classes |
| 26.1 | 7.4.3 | **no 7.4.6 Fabric build for 26.1** |
| 26.2 | 7.4.5 | **no 7.4.6 Fabric build for 26.2** |
| 26.3 | 7.4.6 | current |

No target is without a Fabric build, so no adjacent-jar fallback is required. The plan pins
"newest official build per line" so a node never compiles against a jar it cannot run.

### 1.3 Axiom

Axiom 6.2.0 is published for all 8 MC lines. The cached jars in
`axiom-utilities/libs` are byte-identical to the Modrinth 6.2.0 files (SHA-1 checked for all
8), so the hashes above are trustworthy. 6.1.5 stays the runtime minimum; the code already
resolves the known 6.1.5/6.2.0 differences reflectively (see `ARCHITECTURE.md`).

Axiom 4.x/5.x is out of scope: the reference matrix pins Axiom 6.x on every node (that is
the only Axiom line supporting all 8 MC versions), so the audit compares the 6.2.0 builds
against each other and treats 6.1.5 only as the runtime minimum.

### 1.4 Local jar cache

Keep the 16 jars outside the tracked tree, or under the already ignored `libs/`:

```
libs/
  1.20.1/  Axiom-6.2.0-for-MC1.20.1.jar  worldedit-mod-7.2.15.jar
  1.21.1/  Axiom-6.2.0-for-MC1.21.1.jar  worldedit-mod-7.3.8.jar
  1.21.4/  Axiom-6.2.0-for-MC1.21.4.jar  worldedit-mod-7.3.11.jar
  1.21.8/  Axiom-6.2.0-for-MC1.21.8.jar  worldedit-mod-7.3.16.jar
  1.21.11/ Axiom-6.2.0-for-MC1.21.11.jar worldedit-mod-7.4.2.jar
  26.1/    Axiom-6.2.0-for-MC26.1.jar    worldedit-mod-7.4.3.jar
  26.2/    Axiom-6.2.0-for-MC26.2.jar    worldedit-mod-7.4.5.jar
  26.3/    Axiom-6.2.0-for-MC26.3.jar    worldedit-mod-7.4.6.jar
```

`libs/` is already in `.gitignore`; the audit jars used for this plan live in
`%TEMP%\opencode\we-jars` and must never be committed or bundled.

### 1.5 What was verified bytecode-wise

Verified with real `javap` against the real jars:

- class presence and public member lists of ~45 Axiom classes, ~90 WorldEdit classes,
  Piston APIs and the vanilla classes/methods touched by the mixins and direct calls;
- exact descriptors of every mixin target (`@Inject`, `@Accessor`, `@Invoker`, `@Shadow`)
  and of the INVOKE anchors (`TickBlocksModal.render`, `ImGui.endMainMenuBar`);
- the 5-argument `LevelChunkSection#setBlockState`, 4-argument `Level#setBlock`,
  `BulkSectionAccess#getSection(BlockPos)`, `ClientLevel#setServerVerifiedBlockState`,
  `ClientPacketListener#sendCommand(String)`, `ServerChunkCache#blockChanged(BlockPos)`
  exist on **all 8** Minecraft versions;
- `imgui.moulberry92.*` is the ImGui package in all 8 Axiom jars;
- `axiomicons.ttf` is byte-identical in all 8 Axiom jars and contains U+E913 and U+E922
  (checked with `java.awt.Font#canDisplay`);
- the current 69-file source tree compiles with `--release 17`, `--release 21` and
  `--release 25` (JDK 25 `javac`, full 26.3 classpath).

Not statically provable, deferred to Phase 2 runtime checks: mixin application itself,
Loom's handling of the nested Axiom API jar on remap nodes, and actual in-game behaviour
of every feature on the older versions.

---

## 2. Stonecutter architecture

### 2.1 Target layout

```
axiom-worldedit-gui/
├── settings.gradle.kts          # Stonecutter + Loom back-compat + foojay, 8 versions
├── stonecutter.gradle.kts       # active "26.3", task ordering
├── stonecutter.properties.toml  # per-node deps + metadata (new)
├── build.gradle.kts            # shared node build script (replaces build.gradle)
├── gradle.properties           # Gradle/Loom/Loader + preferIPv4Stack
├── mod.properties              # release metadata kept for publish/ and build.sh
├── gradle/wrapper/             # keep Gradle 9.9.3
├── src/main/java/...           # shared source with //? switches
├── src/main/resources/...      # fabric.mod.json + mixin JSON with ${...}
├── libs/<mc>/...               # 2 closed jars per node (gitignored)
├── versions/<mc>/build/...     # Stonecutter node outputs (gitignored via build/)
├── build/release/             # buildAndCollect output
├── publish/build.gradle.kts    # matrix-aware store upload
└── build.sh                   # legacy 26.3-only plain-javac path (keep working)
```

`versions/<mc>/` directories are generated by Stonecutter and contain only `build/`
outputs today in the sibling project; the `build/` ignore rule already covers them.

### 2.2 `settings.gradle.kts`

```kotlin
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/") { name = "Fabric" }
        maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
    }
}
plugins {
    id("dev.kikugie.stonecutter") version "0.10.1"
    id("dev.kikugie.loom-back-compat") version "0.4.3"
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
stonecutter {
    create(rootProject) {
        versions("1.20.1", "1.21.1", "1.21.4", "1.21.8", "1.21.11", "26.1", "26.2", "26.3")
        vcsVersion = "26.3"
    }
}
rootProject.name = "axiom-worldedit-gui"
```

`loom-back-compat` applies plain `net.fabricmc.fabric-loom` for 26.x and
`net.fabricmc.fabric-loom-remap` for 1.20.1–1.21.11, exactly like the sibling.

### 2.3 Node build script (`build.gradle.kts`)

Core of the port, adapted for the **two** closed dependencies:

```kotlin
plugins { id("dev.kikugie.loom-back-compat") }

version = "${modVersion}+mc${sc.current.version}"
base.archivesName = "axiom-worldedit-tools"

val requiredJava = when {
    sc.current.parsed >= "26.1"   -> JavaVersion.VERSION_25
    sc.current.parsed >= "1.20.5" -> JavaVersion.VERSION_21
    else                         -> JavaVersion.VERSION_17
}

dependencies {
    minecraft("com.mojang:minecraft:${sc.current.version}")
    loomx.applyMojangMappings()                    // no-op on 26.x

    modImplementation("net.fabricmc:fabric-loader:${sc.properties["deps.fabric_loader"]}")
    modImplementation("net.fabricmc.fabric-api:fabric-api:${sc.properties["deps.fabric_api"]}")

    val axiomJar    = rootProject.file("libs/${sc.current.version}/${sc.properties["deps.axiom_file"]}")
    val worldeditJar = rootProject.file("libs/${sc.current.version}/${sc.properties["deps.worldedit_file"]}")

    if (sc.current.parsed > "26") {
        compileOnly(axiomJar)          // unobfuscated: no remap
        compileOnly(worldeditJar)
    } else {
        modCompileOnly(axiomJar)       // intermediary jars: Loom remaps to Mojang mappings
        modCompileOnly(worldeditJar)
    }
}

loom { fabricModJsonPath = rootProject.file("src/main/resources/fabric.mod.json") }

java {
    sourceCompatibility = requiredJava
    targetCompatibility = requiredJava
    toolchain { languageVersion = JavaLanguageVersion.of(requiredJava.majorVersion) }
}
```

The `sc.current.parsed > "26"` test is a normal Kotlin `if`, not a `//?` switch: Stonecutter
evaluates the build script once per node.

**Nested Axiom API** (`axiomclientapi*.jar`): on 26.x keep the current explicit extraction
(the file is `axiomclientapi-unobf.jar`). On remap nodes, first try relying on Loom's nested
jar handling of `modCompileOnly`; if `javac` still reports `cannot access TriIntConsumer` /
`BooleanRegion` / `BlockRegion`, add a task that extracts and remaps the nested jar with the
node mappings before putting it on the classpath. The nested API is required (proved by
compiling the source without it: 3 errors in `AxiomShapeRegion`, `SelectionSync`,
`ClipboardBridge`), and its own API changed between lines
(`CustomTool.render(..., Camera, PoseStack, Matrix4f)` on old vs
`CustomTool.render(IAxiomWorldRenderContext)` on 26.x), so it must match the node.

**Resources** (`processResources`): expand `fabric.mod.json` and both mixin configs with
per-node values (`minecraft_dependency`, `worldedit_dependency`, `axiom_dependency`,
`java_version`, `version`, author/links), mirroring `axiom-utilities/build.gradle.kts:58-78`.

**Collection task**: register `buildAndCollect` (Copy of `loomx.modJar` into
`build/release`) for every node, so `./gradlew buildAndCollect` produces all 8 jars.

### 2.4 `gradle.properties`

```properties
org.gradle.jvmargs=-Xmx4G
org.gradle.parallel=true
# Broken IPv6 loopback on this machine breaks the Gradle client <-> daemon connection.
systemProp.java.net.preferIPv4Stack=true
loader_version=0.20.1
loom_version=1.19.7
maven_group=dev.axiomwegui
```

`org.gradle.configuration-cache=true` can stay initially, but must be dropped if Stonecutter
or Loom back-compat misbehaves (the sibling does not enable it).

### 2.5 Metadata split

- `stonecutter.properties.toml` (new): `mod.id`, `mod.artifact`, `mod.name`,
  `mod.version` (mirrored), `mod.author`, links, description, `deps.fabric_loader`,
  `deps.axiom` range, `loomx.loom_version`, and per-node tables:
  `mod.mc_compat`, `deps.fabric_api`, `deps.worldedit`, `deps.axiom_file`,
  `deps.worldedit_file`.
- `mod.properties` stays the release metadata source for `publish/` and `build.sh`
  (`mod_version`, author, links, platform ids, default `minecraft_version=26.3`).
  `mod_version` is intentionally mirrored in both files (same convention as
  `axiom-utilities`, documented in both headers).

### 2.6 Publishing (`publish/build.gradle.kts`)

Port the matrix from `axiom-utilities/publish/build.gradle.kts`:

- one `Target(id, mcVersions, java)` per node (same 8 ids; Java 17/21/25);
- jar lookup `../versions/<mc>/build/libs/axiom-worldedit-tools-<ver>+mc<mc>.jar`
  (fallback `../build/libs` for the legacy single build);
- `-PmcVersion=<mc>` publishes one node, no flag publishes every built node, missing jars
  are warnings in dry-run and errors with `-Prelease`;
- changelog from `CHANGELOG.md` (`## <ver>` or `## <ver>+mc<mc>`);
- CurseForge project `1825033`, Modrinth `RB9n7pin`, requires
  `axiomtool`/`axiom`, `worldedit`, `fabric-api`;
- `minecraftVersions` per target: 1.20.1; 1.21/1.21.1; 1.21.4; 1.21.8; 1.21.11; 26.1;
  26.2; 26.3 (conservative, matching Axiom's own dependency ranges);
- `javaVersions` from the node's Java.

### 2.7 `build.sh`

Keep it as the 26.3-only plain-javac fallback (it already extracts
`axiomclientapi-unobf.jar`). It must not become the multi-version entry point; document
`./gradlew buildAndCollect` as the 8-version path. If desired, add a `--all` branch that
simply delegates to `./gradlew buildAndCollect`.

---

## 3. Bytecode audit

### 3.1 Java 17 source compatibility

Empirically: the entire current source compiles with `javac --release 17` (and 21/25)
against the 26.3 classpath. A grep for Java 21+ syntax/APIs (`getFirst/getLast`,
`SequencedCollection`, `Math.clamp`, pattern `switch`, `when`, `_`, virtual threads) found
nothing; the only hits were `LinkedList#addLast/removeFirst` (`Console.java`, Java 1.2
`Deque` methods) and records/`instanceof` patterns (Java 16, legal on 17).

Therefore **no file/line rewrites are needed for language level**. The only Java-17 work is
build-side:

- `axiom_worldedit_gui.mixins.json`: `compatibilityLevel` must become
  `JAVA_17` on 1.20.1, `JAVA_21` on 1.21.x, `JAVA_25` on 26.x (expand
  `JAVA_${java_version}` like the sibling).
- `fabric.mod.json`: add `"java": ">=${java_version}"`.
- The compat helper branches added in Phase 2 must also stay Java 17 compatible (no
  `Optional#isEmpty`-era issues; all proposed code is plain Java 8/17).

### 3.1.1 Mixin target inventory (all 21 + compat)

| Mixin | Target | Kind | Result across 8 versions |
|---|---|---|---|
| `LocalSessionMixin` | `LocalSession` (WE) | `remember`, `createEditSession`, `forceBrush`, `setTool` | all exist; `forceBrush` only 1.21.1+ |
| `PlatformCommandManagerMixin` | `PlatformCommandManager` (WE) | `handleCommand` HEAD/RETURN | all |
| `WorldEditMixin` | `WorldEdit` (WE) | `handleBlockLeft/RightClick(Player,Location,Direction)Z` | all |
| `CoreMcPlayerMixin` | `CoreMcPlayer` / `FabricPlayer` | `print(Component)`, `print/printError/printRaw/printDebug(String)` | class name switches at 26.1 |
| `LevelDelegateProxyMixin` | `CoreMcServerLevelDelegateProxy` | `invoke`, `@Shadow setBlock` | 26.x only |
| `SinglePickaxeMixin` | `SinglePickaxe` (WE) | `actPrimary(...6 args)` | all |
| `DispatcherMixin` / `DispatcherAccessor` | `Dispatcher` (Axiom) | `tick`, field `history`, `applyPendingHistory` | all |
| `EditorUIMixin` | `EditorUI` (Axiom) | `drawOverlayInternal` + INVOKE `TickBlocksModal.render` | all (INVOKE present in all 8 jars) |
| `MainMenuBarMixin` | `MainMenuBar` (Axiom) | `render` + INVOKE `ImGui.endMainMenuBar` | all |
| `BuilderToolManagerMixin` | `BuilderToolManager` (Axiom) | `setToolSlotSelected(int)` | all |
| `BuilderToolSelectionStateMixin` | `BuilderToolSelectionState` (Axiom) | 8 methods | all |
| `EraseBuilderToolMixin` | `EraseBuilderTool` (Axiom) | 7 methods | all |
| `MaskManagerAccessor` | `MaskManager` (Axiom) | field `configuredMask` | all |
| `ToolManagerMixin` | `ToolManager` (Axiom) | `initializeTools`, `getTools`, `addTool` | all |
| `BulkSectionAccessMixin` | `BulkSectionAccess` (MC) | `getSection(BlockPos)` | all |
| `LevelChunkSectionMixin` | `LevelChunkSection` (MC) | `setBlockState(IIILBlockState;Z)` | all |
| `LevelSetBlockMixin` | `Level` (MC) | `setBlock(BlockPos,BlockState,II)Z` | all |
| `ClientLevelMixin` | `ClientLevel` (MC) | `setServerVerifiedBlockState` | all |
| `ClientPacketListenerMixin` | `ClientPacketListener` (MC) | `sendCommand` | all |
| `ClientTickMixin` | `Minecraft` (MC) | `tick` | all |
| `WorldEditCuiRenderMixin` | WorldEditCUI | `onRender` | optional (`@Pseudo`, `require=0`) |

### 3.2 WorldEdit API and internals

Three real boundaries, each verified member-by-member:

#### A. 1.20.1 (WE 7.2.15): the oldest API

Missing vs every later version (real breaks):

- `LocalSession#forceBrush(ItemType, Brush, String)` and `LocalSession#getBrush(ItemType)`.
- `LocalSession#getPlacement/setPlacement`, class `session.Placement` and
  `session.PlacementType` → placement-target override must be disabled on 1.20.1.
- `BrushTool(Brush, String)` constructor (only `BrushTool(String)` exists; use
  `new BrushTool(permission)` + `setBrush(brush, permission)`).
- `BlockTool#createEditSession(Player, LocalSession, Location)` and
  `BlockTool#requireWorld(Location)` (use `LocalSession#createEditSession(Actor)` and
  `Location#getWorld()` instead).
- `FabricAdapter` is a static utility (`adapt(...)`, `adaptPlayer(ServerPlayer)`);
  there is no `INSTANCE`/`get()`.
- `Request` has no `runWithRequest`; `request()` returns the auto-created ThreadLocal request and
  `reset()` invalidates + removes it (the manual pattern is 1.20.1-only; see below).
- `BlockVector3#x()/y()/z()` (only `getX()/getY()/getZ()`).
- `BaseBlock#getNbtReference()`, `BlockState#getAsString()`, `BiomeType#id()`,
  `LazyReference#computed(T)`; NBT is `com.sk89q.jnbt.*` (`BaseBlock#getNbtData()`).
- `BlockChange/BiomeChange3D#position()/previous()/current()` are fields; the
  `getPosition()/getPrevious()/getCurrent()` getters exist on all versions.
- Bundled `linbus` is absent (0 entries) → `LinCompoundTag` cannot be referenced on 1.20.1.

#### B. 1.21.1 (WE 7.3.8): the 7.3 API

Adds everything in section A except `BlockTool#createEditSession/requireWorld`
(those appear at 7.3.11 / 1.21.4). `FabricAdapter` is still static, `FabricPlayer/FabricWorld`
still the platform classes.

#### C. 26.1 (WE 7.4.3): the `coremc` API

- `FabricPlayer/FabricWorld/FabricPlatform` → `CoreMcPlayer/CoreMcWorld/CoreMcPlatform`.
- `fabric.internal.NBTConverter` → `coremc.internal.NBTConverter` (same jnbus-based API).
- `FabricAdapter` becomes an instance (`FabricAdapter.get()`), extending `CoreMcAdapter`
  (`fromNativePlayer`, `toNativeItem`, `fromNativeBlockState`, `toNativeBlockState`, …).
  The static `adapt(...)` methods are gone.
- `CoreMcServerLevelDelegateProxy` exists (the `LevelDelegateProxyMixin` target).
- `Request.runWithRequest` exists — and on these lines it is the ONLY working way to bind a
  request: `Request.request()` reads a `ScopedValue` and throws `NoSuchElementException`
  ("ScopedValue not bound") when nothing is bound, `reset()` throws the same way. The manual
  pattern (below) must stay gated to <26.1 (`we/WeRequest`).

Stable across all 8 (verified): `LocalSession#remember/createEditSession/setTool/
getRegionSelector/setRegionSelector/getClipboard/setClipboard/getBlockChangeLimit/
setBlockChangeLimit/getSuperPickaxe/setSuperPickaxe/hasSuperPickAxe/enableSuperPickAxe/
getPlacementPosition`, `EditSession#flushSession/getChangeSet/getWorld/getFullBlock/
setBlock/disableBuffering/getSurvivalExtent/close/size`, `ChangeSet#forwardIterator/
backwardIterator`, `ChangeSet` block, `Change` getters, `ClipboardHolder#getClipboard/
getTransform`, `BlockArrayClipboard#(Region)/setOrigin/setBlock/getFullBlock/getRegion`,
`BlockTransformExtent#transform(BaseBlock, Transform)`, `CuboidRegionSelector` all four
constructors, `BaseBlock#with(Property, Object)`, `SurvivalModeExtent#setToolUse`,
Piston (`Command`, `CommandArgument`, `CommandFlag`, `SubCommandPart`, `Key`,
`ArgumentConverter#getSuggestions`, `CommandManager#getAllCommands/containsCommand`).

### 3.3 Axiom internals and ImGui

- **ImGui package**: `imgui.moulberry92.*` in all 8 Axiom 6.2.0 jars (plus a bare
  `imgui/` entry); no `imgui.*` unshaded variant anywhere.
- **Axiom API**: the classes used by the addon were diffed, no missing public members
  between 26.3 and any older build. Only synthetic `lambda$...` methods differ, plus
  MC-type mapping in descriptors.
- **Tool API**: the abstract method set is identical on all 8:
  `reset`, `render(AxiomWorldRenderContext)`, `name`, `writeSettings(CompoundTag)`,
  `loadSettings(CompoundTag)`, `iconChar`, `keybindId`, `requiredPermissions`
  (`renderAdjustment` and friends are defaults).
- **Nested classes used**: `BuilderToolSelectionState$Restore`, `SelectionBuffer$AABB`,
  `SelectionBuffer$Set`, `ChunkedBooleanRegion(PositionSet)`,
  `SelectionBuffer$Set#selectionRegion.copyPositionSet()`, `PositionSet#count()J`,
  `PositionSet#addAABB(BlockPos,BlockPos)`, `SelectionBuffer#size()J`,
  `SelectionBuffer#addAABB(BlockPos,BlockPos,boolean)` all exist in all 8.
- **History internals**: `HistoryBuffer`'s 13 public/protected members are identical in
  1.20.1 and 26.3; `HistoryEntry`, `HistoryIO`, `BlockBuffer`, `BiomeBuffer`,
  `CompressedBlockEntity` and `Dispatcher` showed no missing member in any build.
- **Icon font**: `assets/axiom/axiomicons.ttf` is byte-identical (SHA-256
  `D0A2CC63DF92954C…`) in all 8 jars; `Font#canDisplay` confirms U+E912, U+E913, U+E922.
- **Nested API jar**: `META-INF/jars/axiomclientapi.jar` on 1.20.1–1.21.11 vs
  `axiomclientapi-unobf.jar` on 26.x. The API content itself changed (render context
  interface), so it must come from the node's Axiom jar. It is required for compilation.
- **Already-reflective 6.1.5/6.2.0 differences** (keep as is): `SelectionBuffer#size`,
  `PositionSet#count`, `PositionSet#addAABB`, `CompressedBlockEntity#decompress`,
  `SimpleRadiusAdjustment#renderAdjustment`, `Dispatcher` history path.

### 3.4 Vanilla hooks and remapping

Exact per-version findings (named jars from the Loom cache):

| API used by us | 1.20.1 | 1.21.1 | 1.21.4 | 1.21.8 | 1.21.11 | 26.x |
|---|---|---|---|---|---|---|
| `LevelChunkSection#setBlockState(IIILBlockState;Z)` | yes | yes | yes | yes | yes | yes |
| `Level#setBlock(BlockPos,BlockState,II)` | yes | yes | yes | yes | yes | yes |
| `BulkSectionAccess#getSection(BlockPos)` | yes | yes | yes | yes | yes | yes |
| `ClientLevel#setServerVerifiedBlockState` | yes | yes | yes | yes | yes | yes |
| `ClientPacketListener#sendCommand(String)` | yes | yes | yes | yes | yes | yes |
| `ServerChunkCache#blockChanged(BlockPos)` | yes | yes | yes | yes | yes | yes |
| `LevelHeightAccessor#getMinY/getMaxY` | no | no | yes | yes | yes | yes |
| `LevelHeightAccessor#getMinBuildHeight/getMaxBuildHeight` | yes | yes | no | no | no | no |
| `BlockState#updateShape` | 5 args | 5 args | 7 args | 7 args | 7 args | 7 args |
| `RegistryAccess#lookupOrThrow` | no (`registryOrThrow`) | no (`registryOrThrow`) | yes | yes | yes | yes |
| `Registry implements HolderLookup` (`asLookup` switch) | no (`asLookup()`) | no (`asLookup()`) | yes | yes | yes | yes |
| `CompoundTag#getStringOr/getCompoundOrEmpty/getIntOr/getBooleanOr` | no | no | no | yes | yes | yes |
| `Inventory#getSelectedItem/setSelectedItem` | no (`selected` field) | no | no | yes | yes | yes |
| `ItemStack#setHoverName` | yes | no | no | no | no | no |
| `DataComponents` / `ItemStack#set(DataComponentType, Object)` | no | yes | yes | yes | yes | yes |
| `ResourceLocation` → `Identifier` | RL | RL | RL | RL | Identifier | Identifier |
| `BlockStateParser#parseForBlock` | same shape, first arg needs `asLookup()` | same | Registry is a HolderLookup | | | |

Consequences:

- `LevelChunkSectionMixin`, `LevelSetBlockMixin`, `BulkSectionAccessMixin`,
  `ClientLevelMixin`, `ClientPacketListenerMixin`, `ClientTickMixin` all have valid targets
  on all 8 versions.
- `SpreadTracker` must use a height helper (`getMinY/getMaxY` on 1.21.4+,
  `getMinBuildHeight/getMaxBuildHeight-1` below).
- `Journal`'s neighbour-shape code needs the 5- vs 7-argument `updateShape` helper.
- `NbtCompat` is needed for the 1.21.5 Optional getters.
- `ClickToolBackend` registry lookup needs `registryOrThrow` below 1.21.4.
- `PatternField` needs `BuiltInRegistries.BLOCK.asLookup()` below 1.21.4.
- `BrushBackend`/`ClickToolBackend` need the inventory/selected-item and item-name helpers.

### 3.5 Mixin remap strategy

Rules per node class:

| Mixin target | ≤1.21.11 (remap runtime) | 26.x (unobfuscated) |
|---|---|---|
| Vanilla (`ClientLevel`, `Level`, `LevelChunkSection`, `BulkSectionAccess`, `ClientPacketListener`, `Minecraft`) | `@Mixin(SomeClass.class)` (default `remap = true`) and `@Inject(...)` without `remap = false`; Loom writes the refmap | `@Mixin(value = ..., remap = false)` and `remap = false` as today |
| Axiom / WorldEdit (`Dispatcher`, `EditorUI`, `LocalSession`, `WorldEdit`, …) | `remap = false` (target names are not obfuscated) | `remap = false` |
| WorldEditCUI (`@Pseudo`) | `remap = false` | `remap = false` |

**MC types inside mod-target descriptors**: all mod-target selectors in this project use
either only WorldEdit/Axiom types (`WorldEditMixin`, `CoreMcPlayerMixin`) or a bare method
name (`LocalSessionMixin`, `PlatformCommandManagerMixin`, `SinglePickaxeMixin`, all Axiom
targets, both INVOKE anchors). Therefore no intermediary descriptor strings such as
axiom-utilities' `raycast(Lnet/minecraft/class_1937;...)` are needed. If a future hook needs
one, it must be written as a `//? if >=26.1` / `//? else` pair with the intermediary
descriptor on the old branch.

`@Shadow` with MC types is limited to `LevelDelegateProxyMixin` (26.x only), so it never
needs an intermediary form.

`MixinPlugin` follow-up: on remap nodes the plugin's `classPresent(targetClassName)` may
receive a Mojang name while the runtime jar holds intermediary names. Phase 2 must log the
names for the six vanilla mixins; if they are not mapped, remove those mixins from
`SUBSYSTEMS` (they are enhancements, not accessors) so the journal is not marked degraded.
The accessor guard (`ACCESSOR_MEMBERS`) keeps working because it only checks Axiom/WE
classes, whose names are stable.

---

## 4. Stonecutter switch map

Exact boundaries, derived from the bytecode above. "B" = boundary.

| B | Condition | Used for |
|---|---|---|
| B1 | `>=1.21.1` | WE 7.3 API (`forceBrush`, `Placement`, record change accessors, `BiomeType#id`, `BaseBlock#getNbtReference`, `LazyReference#computed`, `BrushTool(Brush,String)`, `LocalSession#getBrush`); `ItemStack#set(DataComponents…)` |
| B2 | `>=1.21.4` | `BlockTool#createEditSession/requireWorld`; MC `getMinY/getMaxY`, 7-arg `updateShape`, `RegistryAccess#lookupOrThrow`, `Registry` as `HolderLookup` |
| B3 | `>=1.21.8` | `CompoundTag` `…Or`/`getCompoundOrEmpty`; `Inventory#getSelectedItem/setSelectedItem` |
| B4 | `>=1.21.11` | `Identifier` instead of `ResourceLocation` |
| B5 | `>=26.1` | WE `coremc.internal.*` platform classes, `FabricAdapter.get()/INSTANCE`, `CoreMcServerLevelDelegateProxy`; mixin `remap=false` / no refmap; NBTConverter package |

Files and the branches they need:

| File | B | What switches |
|---|---|---|
| `we/WePlatform.java` (new) | B5 | `FabricAdapter.get()` vs static `FabricAdapter`; `CoreMcPlayer` vs `FabricPlayer` |
| `we/WeWorlds.java` (new) | B5 | `CoreMcWorld#getWorld()` vs `FabricWorld#getWorld()` (+ `ServerLevel` cast) |
| `we/WeNbt.java` (new) | B1, B5 | `getNbtReference()` vs `getNbtData()`; `LazyReference.computed` vs `from`; NBTConverter package |
| `we/WeIds.java` (new) | B1, B4 | `BiomeType#id()` vs `getId()`; `Identifier.parse` vs `ResourceLocation.parse` vs `new ResourceLocation` |
| `compat/McNbt.java` (new) | B3 | `getStringOr/getIntOr/getBooleanOr/getCompoundOrEmpty` vs old getters |
| `compat/McLevels.java` (new) | B2 | `getMinY/getMaxY` vs `getMinBuildHeight/getMaxBuildHeight - 1` |
| `compat/McBlocks.java` (new) | B2 | `updateShape(LevelReader,ScheduledTickAccess,BlockPos,Direction,BlockPos,BlockState,RandomSource)` vs `updateShape(Direction,BlockState,LevelAccessor,BlockPos,BlockPos)` |
| `compat/McRegistry.java` (new) | B2 | `lookupOrThrow` vs `registryOrThrow`; parser registry arg (`asLookup()` vs direct) |
| `compat/McInventory.java` (new) | B3 | `get/setSelectedItem` vs `selected` field + `getItem/setItem` |
| `compat/McItemName.java` (new) | B1 | `set(DataComponents.CUSTOM_NAME, …)` vs `setHoverName(…)` |
| `journal/Journal.java` | B1, B2, B4, B5 | change getters (universal), `BlockVector3#getX/Y/Z` (universal), `WePlatform/WeWorlds/WeNbt/WeIds/McBlocks` |
| `we/ClipboardBridge.java` | B1, B5 | `WePlatform`, `WeNbt`, `BlockVector3#getX/Y/Z` |
| `we/DirectBackend.java` | B1, B5 | placement block only on B1+; `WePlatform` |
| `we/SelectionSync.java` | B5 | `WePlatform` |
| `brush/BrushBackend.java` | B1, B3, B5 | `WePlatform`, `McItemName`, `McInventory`, `WeWorlds` |
| `tool/ClickToolBackend.java` | B2, B3, B5 | `WePlatform`, `WeWorlds`, `McRegistry`, `McInventory`, `McItemName`, `BlockVector3#getX/Y/Z`; `Request` manual pattern (no switch) |
| `mixin/CoreMcPlayerMixin.java` | B5 | `@Mixin` target class |
| `mixin/LevelDelegateProxyMixin.java` | B5 | target exists only on 26.x (`@Pseudo` or versioned config entry) |
| `mixin/LocalSessionMixin.java` | B1 | `forceBrush` hook only B1+; 1.20.1 brush capture via `setTool`; `BrushTool` constructor |
| `mixin/SinglePickaxeMixin.java` | B2 | `createEditSession/requireWorld` helper |
| 6 vanilla mixins | B5 | `@Mixin` and `@Inject` `remap` toggle |
| `MixinPlugin.java` | B5 | `LevelDelegateProxyMixin` subsystem/accessor entry |
| `resources/axiom_worldedit_gui.mixins.json` | Java | `compatibilityLevel` |
| `resources/fabric.mod.json` | all | `minecraft`, `worldedit`, `axiom`, `java` placeholders |

Universal rewrites (no `//?` needed, they work on every target):

- `BlockChange/BiomeChange3D`: `position()/previous()/current()` → `getPosition()/
  getPrevious()/getCurrent()`.
- `BlockVector3.x()/y()/z()` → `getX()/getY()/getZ()`.
- `LazyReference.computed(v)` → `LazyReference.from(() -> v)`.
- `Request.runWithRequest(body)` → **version-gated in `we/WeRequest`**: on >=26.1 keep
  `Request.runWithRequest` (the ScopedValue request only exists inside that scope), on <26.1 use
  `Request r = Request.request(); try { … } finally { Request.reset(); }`. The "universal manual
  rewrite" originally planned here was verified wrong in-game on 26.3 (0.4.0 regression, see the
  fix note in CHANGELOG): `Request.request()` on WE 7.4.3+ throws when unbound.
- `Identifier id = BuiltInRegistries…getKey(…)` → `var`/`String.valueOf(...)` where only
  `toString()` is used (`ClickToolBackend`, `PatternField`).

---

## 5. Compat helper specifications

All helpers live in `dev.axiomwegui.compat` (new package), are `final` with private
constructors, and contain `//?` branches only. Signatures stay free of version-only types
where possible.

```java
// WePlatform: the only place that names FabricAdapter/CoreMcPlayer.
static Player player(ServerPlayer p);          // 26.x: FabricAdapter.get().fromNativePlayer
                                              // else : FabricAdapter.adaptPlayer
static Item item(ItemType type);               // 26.x: FabricAdapter.get().toNativeItem
                                              // else : FabricAdapter.adapt
static BlockState blockState(com.sk89q.worldedit.world.block.BlockState s);
static com.sk89q.worldedit.world.block.BlockState weState(BlockState s);
static BaseItemStack itemStack(ItemStack stack); // if needed by the call sites

// WeWorlds
static Level level(com.sk89q.worldedit.world.World w);        // server or client level
static ServerLevel serverLevel(com.sk89q.worldedit.world.World w);

// WeNbt
static BaseBlock withNbt(com.sk89q.worldedit.world.block.BlockState s, CompoundTag nbt);
static CompoundTag nbtOf(BaseBlock block);      // null when none

// WeIds
static String biomeId(BiomeType type);
static ResourceKey<Biome> biomeKey(BiomeType type);

// McNbt
static CompoundTag compoundOrEmpty(CompoundTag tag, String key);
static String stringOr(CompoundTag tag, String key, String fallback);
static boolean booleanOr(CompoundTag tag, String key, boolean fallback);
static int intOr(CompoundTag tag, String key, int fallback);

// McLevels
static int minY(LevelHeightAccessor level);
static int maxY(LevelHeightAccessor level);

// McBlocks
static BlockState updateShape(BlockState state, Level level, BlockPos pos, Direction dir,
                              BlockPos neighbour, BlockState neighbourState, RandomSource random);

// McRegistry
static Object lookup(RegistryAccess access, ResourceKey<? extends Registry<?>> key);
static Object blockParserRegistry();            // BuiltInRegistries.BLOCK or .asLookup()

// McInventory
static ItemStack selected(Inventory inv);
static void setSelected(Inventory inv, ItemStack stack);

// McItemName
static void setCustomName(ItemStack stack, Component name);
```

`WeNbt` is the only helper that references `LinCompoundTag`/`jnbt`; those imports sit in
inactive Stonecutter branches, so the 1.20.1 build never sees `LinCompoundTag`.

---

## 6. Execution checklist

Each stage ends with a gate; do not start the next stage on a red gate.

### Stage 0 — Baseline (no code change)
- [ ] Confirm `git status` clean on tracked files and tag `v0.3.0` builds: `.\gradlew.bat build`.
- [ ] Save the 26.3 jar (`build/axiom-worldedit-tools-0.3.0+mc26.3.jar`) as the regression baseline.
- [ ] Create a working branch (never commit `build/`, `libs/`, `versions/`).

### Stage 1 — Build skeleton
- [ ] Add `settings.gradle.kts`, `stonecutter.gradle.kts`, `stonecutter.properties.toml`,
      `build.gradle.kts` (ported from axiom-utilities), keeping `settings.gradle`/`build.gradle`
      until the port compiles.
- [ ] Add `systemProp.java.net.preferIPv4Stack=true`, `-Xmx4G`.
- [ ] Populate `libs/<mc>/` with the 16 jars from section 1.4.
- [ ] Gate: `.\gradlew.bat tasks` configures; `.\gradlew.bat :versions:26.3:build` produces the
      26.3 jar; jar content check (`tar -tf … | Select-String "com/(moulberry|sk89q|enginehub)"`
      prints nothing) passes.

### Stage 2 — Metadata and resources per node
- [ ] `fabric.mod.json`: `minecraft`, `worldedit`, `axiom`, `java` placeholders; loader range.
- [ ] Mixin configs: `JAVA_${java_version}`.
- [ ] `processResources` expands all placeholders per node.
- [ ] Gate: `fabric.mod.json` inside `versions/26.3/build/…` equals today's values;
      `versions/1.20.1` says `JAVA_17` and `minecraft >=1.20.1 <1.20.2`.

### Stage 3 — Vanilla compat layer
- [ ] Add `compat/McNbt`, `McLevels`, `McBlocks`, `McRegistry`, `McInventory`, `McItemName`.
- [ ] Replace the call sites (`BrushOptions`, `ClickToolsSection`, `CommandForm`,
      `SpreadTracker`, `Journal`, `ClickToolBackend`, `BrushBackend`, `PatternField`,
      `ClipboardBridge`).
- [ ] Gate per node, easiest first: 26.3 → 26.2 → 26.1 → 1.21.11 → 1.21.8 → 1.21.4 → 1.21.1
      → 1.20.1: `.\gradlew.bat :versions:<mc>:compileJava`.

### Stage 4 — WorldEdit platform compat
- [ ] Add `we/WePlatform`, `WeWorlds`, `WeNbt`, `WeIds`.
- [ ] Replace `FabricAdapter.get()`/`CoreMcWorld`/`NBTConverter` call sites and the universal
      getter rewrites (`getPosition`, `getX`, `LazyReference.from`, manual `Request`).
- [ ] Gate: 26.3 behaviour unchanged; every node compiles up to 1.21.1; 1.20.1 compiles last
      (forceBrush/placement/BrushTool branches).

### Stage 5 — Mixin target switches
- [ ] `CoreMcPlayerMixin` target switch; `LevelDelegateProxyMixin` 26.x-only handling.
- [ ] `LocalSessionMixin`: B1 `forceBrush`; 1.20.1 brush capture through `setTool`;
      `BrushTool` constructor branch.
- [ ] `SinglePickaxeMixin`: `createEditSession/requireWorld` helper.
- [ ] Six vanilla mixins: `remap` toggles per section 3.5.
- [ ] `MixinPlugin` entries (`LevelDelegateProxyMixin`, vanilla target-name logging).
- [ ] Gate: `.\gradlew.bat :versions:<mc>:build` for all 8; inspect each jar's mixin config
      and refmap; no accessor/injection errors in a client launch log.

### Stage 6 — Runtime smoke tests per node
- [ ] Launch each node's client with Axiom 6.2.0 + its WorldEdit + Fabric API.
- [ ] Check: WE menu opens, `/we` command runs, brush paints, click tool works, selection
      sync both ways, Ctrl+Z undo, `//feature` journal, clipboard Axiom↔WE, placement target
      (disabled on 1.20.1), Global Presets save/load.
- [ ] Repeat on 26.3 with Axiom **6.1.5** (runtime minimum) to prove the reflective paths.

### Stage 7 — Publishing
- [ ] Port the publish matrix; dry run `./gradlew publishMods` (no upload); then
      `-PmcVersion=<mc>` for one node and finally `-Prelease`.
- [ ] Gate: jar names/versions/changelog sections map correctly per node.

### Stage 8 — Full matrix and regression
- [ ] `.\gradlew.bat buildAndCollect`; 8 jars in `build/release`.
- [ ] Re-run the 26.3 acceptance list (section 7) against the baseline jar.
- [ ] Compare each jar's `fabric.mod.json` dependencies against section 1.1.

### Stage 9 — Documentation and cleanup
- [ ] Update `AGENTS.md`, `ARCHITECTURE.md`, `README.md`, `CHANGELOG.md`.
- [ ] Remove the old Groovy build files once `.kts` is proven.
- [ ] Keep `build.sh` documented as the 26.3 fast path.

---

## 7. Acceptance criteria (26.3 regression + matrix)

- All 8 node builds succeed from a clean checkout with only `libs/<mc>/` populated.
- Each jar contains only `dev/axiomwegui/**`, assets, mixin configs, `fabric.mod.json`,
  and `LICENSE_axiom_worldedit_gui` (zero Axiom/WorldEdit/EngineHub classes).
- 26.3 behaviour is unchanged (same feature list as v0.3.0).
- Every feature degrades (does not crash) where a target is missing:
  `LevelDelegateProxyMixin` before 26.1, placement target on 1.20.1.
- No mixin config is `required: true`; every `@Inject` keeps `require = 0`; accessor targets
  stay guarded by `MixinPlugin.ACCESSOR_MEMBERS`.

---

## 8. Risks and open questions

| Risk | Evidence | Mitigation |
|---|---|---|
| Nested Axiom API remap on old nodes | nested jar is `axiomclientapi.jar`, intermediary-mapped; required by 3 call sites | rely on Loom `modCompileOnly` nested handling; fallback is a tiny-remapper task |
| `MixinPlugin` sees unmapped vanilla target names | plugin uses resource lookup | log names on a remap node; drop vanilla mixins from `SUBSYSTEMS` if unmapped |
| 1.20.1 `//brush` capture path | `forceBrush` absent in 7.2.15 | capture via `setTool`; verify in Stage 6, else disable brush capture on 1.20.1 with a status warning |
| `LevelDelegateProxyMixin` has no pre-26.1 equivalent | class absent in 7.2–7.4.2 | feature gap only for tree/feature writes that bypass the edit; keep journal degraded message |
| Axiom 6.1.5 runtime differences on older MC | compile is 6.2.0, runtime allows 6.1.5 | Stage 6 smoke test with 6.1.5 on every node |
| WE 7.4.3/7.4.5 vs 7.4.6 on 26.1/26.2 | no 7.4.6 Fabric build for them | pin newest available; bytecode shows the `coremc` classes exist in all |
| WorldEdit 7.2.15 is Java 8 bytecode | class major 52 | compiles fine with `--release 17`; just do not expect modern APIs |
| `configuration-cache` with Stonecutter | sibling does not enable it | drop the property if Stage 1 misbehaves |

---

## 9. Changelog / release plan

- Proposed next version: `0.4.0` (feature: multi-version support).
- `CHANGELOG.md` gets `## 0.4.0+mc<mc>` sections (or one `## 0.4.0` plus per-version notes);
  the publish script already supports the fallback.
- Modrinth/CurseForge uploads are per node with the same mod version and different
  `+mc<mc>` suffixes.
