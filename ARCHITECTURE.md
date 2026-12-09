# ARCHITECTURE.md — Axiom: WorldEdit Tools (мод Fabric для Minecraft 1.20.1–26.3)

> Документ фиксирует фактическое устройство проекта по состоянию на версию **0.4.0**
> (мультиверсионная сборка Stonecutter на 8 целей 1.20.1/1.21.1/1.21.4/1.21.8/1.21.11/26.1/26.2/
> 26.3 + build.sh как быстрый 26.3-путь, слой совместимости `dev.axiomwegui.compat`/`we.We*`,
> remap-миксины на обфусцированных узлах, безопасные миксины, асинхронный disk I/O UI,
> окно Brushes, undo биомов и соседних правок, click-инструменты WorldEdit с непрерывными
> RMB-штрихами, `SpreadTracker`, прямая chunk-section генерация `//feature`/`//structure` в
> журнале, Global Presets/PresetWidget с 3D-иконками блоков, Axiom 6.1.5–6.2.0).
> Внутренний id мода по-прежнему `axiom_worldedit_gui`.
> Все пути и номера строк взяты из реальных исходников; домыслы помечены `[неочевидно]`.
> Точная матрица версий и границ — **docs/MULTIVERSION_PLAN.md** (javap-проверка по реальным jar).

---

### 0. Краткая сводка для ИИ-агентов (AI Context Cheat Sheet)

- **Суть проекта в 2 предложениях**: клиентский Fabric-аддон, который встраивает WorldEdit в редактор Axiom: добавляет меню «WorldEdit» и ImGui-окна в кадр редактора Axiom, делает формы для всех команд WorldEdit из его собственного дерева команд, превращает кисти WorldEdit в инструмент Axiom, синхронизирует выделение Axiom ↔ WorldEdit и объединяет undo-историю (Ctrl+Z).
- **Только одиночная игра**: вся «серверная» работа выполняется на потоке интегрированного сервера через `MinecraftServer.execute(...)`; сетевых пакетов (`CustomPayload`) в моде нет вообще.
- **Ключевые точки входа**: точка входа одна — `src/main/java/dev/axiomwegui/AxiomWorldEditGui.java` (entrypoint `client`); реальный рендеринг UI запускается миксинами `mixin/MainMenuBarMixin.java` и `mixin/EditorUIMixin.java` в цикл Axiom; конфигурация миксинов управляется плагином `MixinPlugin.java`.
- **Главные классы**: `we/DirectBackend` (запуск команд WE на серверном потоке), `we/WeSchema` (чтение дерева команд WE), `selection/SelectionSync`, `journal/Journal` + `AxiomHistory` + `SpreadTracker`/`WorldCapture`, `brush/BrushBackend` + `WeBrushTool`, `tool/ClickToolBackend` + `WeClickTool`, `ui/WeWindows` + `ui/WeMenu`, `MixinPlugin` (трекер здоровья хуков).
- **Инварианты и запреты**:
  - Весь код лежит в единственном source set `src/main` и обязан оставаться **client-only**: `environment: "client"` в `fabric.mod.json`, миксины объявлены только в секции `client`. Импортировать `net.minecraft.client.*` можно, Dedicated Server этот мод не загружает.
  - Любое обращение к WorldEdit/миру — только на серверном потоке (`DirectBackend.run`, `Singleplayer.isLocal`); данные клиент↔сервер передаются через `ThreadLocal` (`we/CommandContext`) и `volatile` (`SelectionSync.pending`, `AsyncOutput.target`, `GuiConfig.data`, снимки `FilesPanel`).
  - **Никакого disk I/O в ImGui-кадре**: листинг папок — на фоновом потоке `FilesPanel.SCANNER`, запись конфига — на `GuiConfig.SAVER` (поток рендера читает только `volatile`-снимки).
  - Расширение: новые окна — через `ui/WeWindows` (+ сброс состояния при смене мира в `WeWindows.resetWorldState`); формы новых команд — НЕ хардкодить, они строятся из `WeSchema` (дерево команд WorldEdit); новые кисти — подтипы `//brush ...` в `ui/BrushOptions`; весь текст — через `Tr.t(...)` + lang-файлы, строки для ImGui — через `Ui.e(...)` (экранирование `%` → `%%`).
  - Миксины во внешние классы объявляются с `require = 0`, главный конфиг — `required: false` + `defaultRequire: 0`; провал инъекции не роняет игру, а деградирует подсистему через `MixinPlugin.degrade(...)`. Новые `@Accessor`/`@Invoker`-цели обязательно вносятся в `MixinPlugin.ACCESSOR_MEMBERS`.

---

### 1. Стек, сборка и конфигурация

#### 1.1. Сборка: Stonecutter 0.10.1, 8 узлов, Loom 1.19.7 (remap-вариант на 1.20.1–1.21.11), build.sh — быстрый 26.3-путь

Основная сборка — **Stonecutter** (`settings.gradle.kts`: 8 версий 1.20.1–26.3; `stonecutter.gradle.kts`:
активная версия `26.3` + порядок задач; `build.gradle.kts`: общий скрипт узла, вычисляется для каждого
узла). `.\gradlew.bat buildAndCollect` собирает все 8 jar-ов в `build/release/`, один узел —
`.\gradlew.bat :<mc>:build` (jar узла — `versions/<mc>/build/libs/`). Плагин
**`dev.kikugie.loom-back-compat` 0.4.3** применяет `net.fabricmc.fabric-loom` (без ремапа) на 26.x и
`net.fabricmc.fabric-loom-remap` (intermediary → Mojang mappings) на 1.20.1–1.21.11; `foojay`-резолвер
поставляет toolchain JDK 17/21/25 по узлу. Второй путь — прежний bash-скрипт **`build.sh`** (plain
javac только для MC 26.3 по классам Prism Launcher). Метаданные:

| Компонент | Версия / источник | Где объявлено |
|---|---|---|
| Gradle | 9.9.3 (wrapper) | `gradle/wrapper/gradle-wrapper.properties:3` |
| Stonecutter / loom-back-compat | 0.10.1 / 0.4.3 | `settings.gradle.kts:14-18` |
| Loom | 1.19.7 на каждом узле (remap-вариант на 1.20.1–1.21.11) | `stonecutter.properties.toml:loomx.loom_version` |
| Java | 17 (1.20.1), 21 (1.21.x), 25 (26.x) — toolchain + bytecode | `build.gradle.kts:requiredJava` |
| Minecraft | по узлу (`com.mojang:minecraft:<mc>`) | `build.gradle.kts:dependencies` |
| Fabric Loader / API | 0.20.1 / по узлу | `stonecutter.properties.toml:deps.*` |
| Axiom 6.2.0 | `libs/<mc>/Axiom-6.2.0-for-MC<mc>.jar` (16 закрытых jar-ов) | `build.gradle.kts:axiomJar` |
| WorldEdit | `libs/<mc>/worldedit-mod-<we>.jar` — новейшая официальная Fabric-сборка своей линии (7.2.15/7.3.8/7.3.11/7.3.16/7.4.2/7.4.3/7.4.5/7.4.6) | `build.gradle.kts:worldeditJar`, диапазоны в `fabric.mod.json` |
| Вложенный API Axiom | `META-INF/jars/axiomclientapi(.unobf)?.jar` извлекается задачей `extractAxiomNestedJars` каждого узла в `versions/<mc>/build/axiomDeps` и подаётся на compile-classpath (26.x — `compileOnly`, старые узлы — `modCompileOnly`, Loom ремапит) | `build.gradle.kts` |
| Версия/метаданные мода | `mod.properties` (`mod_version=0.4.0`, автор, ссылки, id платформ) + `stonecutter.properties.toml` (`mod.version` зеркалит, per-node `mod.mc_compat`/`deps.worldedit`/`deps.fabric_api`/имена jar-ов) | `mod.properties`, `stonecutter.properties.toml` |

Ключевые механики сборки:

- **Полная версия** `0.4.0+mc<mc>` и имя jar `axiom-worldedit-tools-<полная версия>.jar`
  собираются из `sc.properties["mod.version"]` + `sc.current.version` в `build.gradle.kts`;
  jar узла кладётся в `versions/<mc>/build/libs/`, задача `buildAndCollect` каждого узла копирует
  его в общий `build/release/` (порядок узлов — последовательный, см. `stonecutter tasks { order }`).
- **Закрытые jar-ы не бандлятся** (GPL-3.0): на 26.x — `compileOnly(files(...))`, на
  1.20.1–1.21.11 — `modCompileOnly(files(...))` (Loom ремапит intermediary-имена в сигнатурах
  Axiom/WorldEdit в Mojang mappings для компиляции). В выходной jar они не попадают ни в каком виде.
- **`checkLocalDeps`** перед `compileJava` проверяет существование обоих jar узла.
- **`processResources`** подставляет плейсхолдеры `fabric.mod.json` (`${version}`, `${author}`,
  `${homepage}`, `${sources}`, `${issues}`, `${minecraft_dependency}`, `${axiom_dependency}`,
  `${worldedit_dependency}`, `${java_version}`) и `JAVA_${java_version}` в обоих конфигах миксинов
  (`JAVA_17`/`JAVA_21`/`JAVA_25`).
- **Ремап-узлы и миксины**: vanilla-цели на 1.20.1–1.21.11 собираются с дефолтным `remap = true`,
  и Loom **запекает intermediary-имена прямо в байткод миксина** (проверено javap-ом собранного
  `ClientLevelMixin` 1.20.1: `@Mixin` = `class_638`, `@Inject method` = `method_41928`) — **refmap-файл
  не создаётся и не нужен**; мод-цели (Axiom/WorldEdit) остаются `remap = false`, но их
  дескрипторы с Minecraft-типами (например, `@Shadow setBlock` в `LevelDelegateProxyMixin`)
  ремапятся тем же пайплайном.
- **`publish/`** — отдельный Gradle-проект (`publish/build.gradle.kts`): матрица 8 целей
  (mcVersions/javaVersions), jar из `versions/<mc>/build/libs` с fallback на `build/release`,
  `-PmcVersion=<mc>` — один узел, dry-run по умолчанию, `-Prelease` — реальная загрузка;
  changelog из секции `## 0.4.0` (fallback `## 0.4.0+mc<mc>`) `CHANGELOG.md`.
- **`build.sh`** (`build.sh:1-50`): 26.3-only plain javac; sed подставляет тот же набор
  плейсхолдеров (26.3-значения) в `fabric.mod.json` и оба mixin-конфига.
- Репозитории: `settings.gradle.kts:2-8` (Maven Central, Gradle Plugin Portal, Fabric, KikuGie);
  Loom добавляет Fabric/Mojang/Maven Central сам.
- Лицензия `LICENSE` кладётся в каждый jar под именем `LICENSE_axiom_worldedit_gui`.

#### 1.2. Разбор `fabric.mod.json` (`src/main/resources/fabric.mod.json`)

| Поле | Значение | Комментарий |
|---|---|---|
| `id` / `version` | `axiom_worldedit_gui` / `${version}` | версия — шаблон, заполняется `processResources` как `0.4.0+mc<mc>` |
| `name` | «Axiom: WorldEdit Tools» | витринное имя; внутренний id не менялся |
| `authors` / `contact` | `["${author}"]` / homepage, sources, issues | шаблоны из `stonecutter.properties.toml`/`mod.properties` |
| `icon` | `assets/axiom_worldedit_gui/icon.png` | иконка стора |
| `environment` | `"client"` | мод не загружается на Dedicated Server вообще — главная изоляция от сервера |
| `entrypoints.client` | `["dev.axiomwegui.AxiomWorldEditGui"]` | единственный entrypoint |
| `mixins` | `axiom_worldedit_gui.mixins.json`, `axiom_worldedit_gui.compat.mixins.json` | оба конфига необязательные (`required: false`), плагин `MixinPlugin` |
| `depends` | `fabricloader >=0.16`, `minecraft ${minecraft_dependency}` (свой диапазон у каждого узла), `java >=${java_version}` (17/21/25), `axiom >=6.1.5 <6.3`, `worldedit ${worldedit_dependency}` (7.2.15–7.4.6 по линии) | Fabric API в depends **не указан** — код аддона его API не использует |
| `suggests` | `worldeditcui: "*"` | WorldEditCUI опционален |
| `accessWidener` | **отсутствует** | доступ к приватным полям сделан accessor-миксинами (`MaskManagerAccessor`, `DispatcherAccessor`), не AW |
| Лицензия | GPL-3.0-only | jar не содержит кода Axiom/WorldEdit |

#### 1.3. Конфигурации миксинов

- **`axiom_worldedit_gui.mixins.json`** (`required: false`, `minVersion 0.8`, `compatibilityLevel JAVA_${java_version}` → `JAVA_17` на 1.20.1 / `JAVA_21` на 1.21.x / `JAVA_25` на 26.x, `plugin: dev.axiomwegui.MixinPlugin`, `defaultRequire: 0`): пакет `dev.axiomwegui.mixin`, секция `client` — 21 миксин (`BuilderToolManagerMixin`, `BuilderToolSelectionStateMixin`, `BulkSectionAccessMixin`, `ClientLevelMixin`, `ClientPacketListenerMixin`, `ClientTickMixin`, `CoreMcPlayerMixin`, `DispatcherAccessor`, `DispatcherMixin`, `EditorUIMixin`, `EraseBuilderToolMixin`, `LevelChunkSectionMixin`, `LevelDelegateProxyMixin`, `LevelSetBlockMixin`, `LocalSessionMixin`, `MainMenuBarMixin`, `MaskManagerAccessor`, `PlatformCommandManagerMixin`, `SinglePickaxeMixin`, `ToolManagerMixin`, `WorldEditMixin`). Каждый `@Inject` тоже объявляет `require = 0`; провал любой инъекции или пропажа класса-цели **не роняет игру**: Mixin молча пропускает миксин, а `MixinPlugin` помечает подсистему деградировавшей и выключает связанную фичу. Новые journal-миксины зарегистрированы там же для подсистемы `"journal"` (`LevelDelegateProxyMixin` — отдельно `"journal.proxy"`; на 1.20.1 прокси в WorldEdit 7.2.15 нет по определению, поэтому там его отсутствие НЕ помечается деградацией).
- **`axiom_worldedit_gui.compat.mixins.json`** (`required: false`, `defaultRequire: 0`, `compatibilityLevel JAVA_${java_version}`): пакет `dev.axiomwegui.mixin.compat`, 1 миксин `WorldEditCuiRenderMixin` (`@Pseudo`, `require=0`) — безопасен при отсутствии WorldEditCUI.

#### 1.3.1. Слой совместимости (`dev.axiomwegui.compat` + `dev.axiomwegui.we.We*`)

Вся версионная специфика собрана в 11 изолированных классов; остальной код версии не различает:

| Класс | Граница | Что абсорбирует |
|---|---|---|
| `compat/McNbt` | 1.21.8 | `getStringOr/getBooleanOr/getIntOr/getCompoundOrEmpty` vs `contains(key,type)`+геттеры |
| `compat/McLevels` | 1.21.4 / 1.21.8 | `getMinY/getMaxY` vs `getMinBuildHeight/getMaxBuildHeight-1`; `ServerPlayer.level()`→ServerLevel vs `serverLevel()` |
| `compat/McBlocks` | 1.21.4 | 7-арг vs 5-арг `BlockState.updateShape` |
| `compat/McRegistry` | 1.21.4 | `lookupOrThrow` vs `registryOrThrow`; `BlockStateParser.parseForBlock` (`Registry` vs `asLookup()`) |
| `compat/McInventory` | 1.21.8 | `get/setSelectedItem` vs `selected`+`getItem/setItem`; первый свободный слот |
| `compat/McItemName` | 1.21.1 | `set(DataComponents.CUSTOM_NAME,…)` vs `setHoverName` |
| `we/WePlatform` | 26.1 | `FabricAdapter.get().fromNativePlayer/toNativeItem/toNativeBlockState/fromNativeBlockState` vs static `adaptPlayer/adapt`; флаг `placementTargetSupported()` (false на 7.2.15) |
| `we/WeWorlds` | 26.1 | `CoreMcWorld#getWorld()` vs `fabric.FabricWorld#getWorld()` (на старых возвращает `Level` — instanceof-каст в `ServerLevel`) |
| `we/WeNbt` | 1.21.1, 26.1 | linbus `LazyReference<LinCompoundTag>`+`coremc.internal.NBTConverter` vs jnbt `getNbtData()`+`fabric.internal.NBTConverter`; LinCompoundTag существует только в ветках ≥1.21.1 |
| `we/WeIds` | 1.21.11, 1.20.5 | `Identifier.parse` vs `ResourceLocation.parse` vs `new ResourceLocation` (ключ биома) |
| `we/WePlacement` | 1.21.1 | сессионный override `Placement`/`PlacementType` (на 1.20.1 — no-op; тип не упоминается вне ветки — сигнатуры подменяются `Object`, вызовы через `var`) |

Универсальные переписывания без `//?`: `BlockChange/BiomeChange3D getPosition()/getPrevious()/getCurrent()`,
`BlockVector3 getX()/getY()/getZ()`, `Keyed getId()` вместо `id()` (на 7.3+ он deprecated, но существует),
`session.getTool(type) instanceof BrushTool` вместо `getBrush(type)`, `getProperties()/getValue()` вместо 26.x-специфичного `getValues().toList()`,
`BlockPos`-min/max через собственные `minOf/maxOf`. Точечные `//?` остались только в миксинах
(`remap`-переключатели, `CoreMcPlayer`/`FabricPlayer`, `FabricServerLevelDelegateProxy`-строка-цель,
`forceBrush`, `requireWorld`/`getExtent`), в `ClickToolBackend` (`Property.name/values`), в `we/WeRequest`
(`Request` на 26.x — ScopedValue: `request()` без биндинга бросает «ScopedValue not bound», поэтому на
≥26.1 нужен `runWithRequest`, на 1.20.1–1.21.11 — ручной `request()/reset()`),
`MaskImport` (`ResourceKey.location/identifier`) и `ClipboardBridge` (checked `WorldEditException`
на `setBlock` 7.2.15).

---

### 2. Фактическое дерево проекта

```
axiom-worldedit-gui/
├── ARCHITECTURE.md                    ← этот документ
├── AGENTS.md                          ← правила для ИИ-агентов (инварианты проекта)
├── CHANGELOG.md                       ← changelog по версиям (его читает publish/)
├── LICENSE                            GPL-3.0-only
├── README.md                          описание фич и «How it works»
├── .gitattributes                     * text=auto eol=lf; *.jar/*.png/*.webp binary
├── .gitignore                         игнорирует build/, .gradle/, libs/, run/, IDE-файлы
├── mod.properties                     ЕДИНЫЙ источник: версии, MC-версия, автор, ссылки, id платформ
├── build.gradle                       Fabric Loom 1.19.7, Java 25, локальные jar-ы Axiom/WE
├── build.sh                           альтернативная сборка plain javac (та же версия/имя jar)
├── gradle.properties                  версии Gradle/Loom/Fabric API + пути к локальным jar
├── settings.gradle                    репозитории плагинов, имя проекта
├── gradlew / gradlew.bat              Gradle wrapper 9.9.3
├── gradle/wrapper/                    gradle-wrapper.jar + gradle-wrapper.properties
├── publish/                           отдельный Gradle-проект публикации (CurseForge/Modrinth)
│   ├── build.gradle.kts               плагин mod-publish-plugin; читает ../mod.properties и ../CHANGELOG.md
│   ├── settings.gradle.kts / .gitignore
│   └── gradlew* + gradle/wrapper/     собственный wrapper проекта publish
├── publishing/                        материалы стора: README, description, icon.svg, media/*.webp|png
├── docs/
│   ├── plan.html                      дизайн-документ/план разработки (HTML)
│   ├── plan.template.html             шаблон того же плана
│   ├── icons-spec.md                  спецификация SVG-иконок кистей
│   ├── icons-preview.html            предпросмотр иконок
│   └── axiom-tools-reference.webp     справочный скриншот
├── research/                          справочные материалы по WorldEdit 7.4.6 (не участвуют в сборке)
│   ├── worldedit-7.4.6-commands.txt   выгрузка всех 185 команд WE (основа групп OperationsWindow)
│   ├── worldedit-7.4.6-commands.json  то же в JSON
│   └── parse_we.py                    парсер аннотаций Piston из исходников WE, генерировал выгрузку
├── libs/                              локальные jar-ы Axiom и WorldEdit для сборки (В .gitignore)
├── build/                             артефакты Gradle/Loom (В .gitignore)
│   ├── libs/axiom-worldedit-tools-0.3.0+mc26.3.jar
│   ├── axiom-worldedit-tools-0.3.0+mc26.3.jar   ← копия для publish/build.gradle.kts
│   ├── classes/…                      .class-файлы + обработанные ресурсы
│   └── axiomDeps/META-INF/jars/…      извлечённый axiomclientapi-unobf.jar
└── src/
    └── main/                          ← ЕДИНСТВЕННЫЙ source set (разделения src/client НЕТ;
        │                              изоляция от сервера = "environment": "client" + client-миксины)
        ├── java/dev/axiomwegui/
        │   ├── AxiomWorldEditGui.java        entrypoint (ClientModInitializer)
        │   ├── GuiConfig.java                config/axiom-worldedit-gui.json (запись — на фоновом потоке)
        │   ├── MixinPlugin.java              IMixinConfigPlugin + трекер здоровья хуков
        │   ├── Tr.java                       обёртка над I18n
        │   ├── brush/
        │   │   ├── BrushBackend.java         захват и применение кистей WE на серверном потоке
        │   │   └── WeBrushTool.java          Axiom-инструмент «кисть WorldEdit»
        │   ├── journal/
        │   │   ├── Journal.java              WE changeSet → запись истории Axiom (блоки И биомы); pushCapturedOnly для //feature///structure
        │   │   ├── WorldCapture.java         фиксация «старых» блоков мимо WorldEdit + dirty chunk-section записи (blockChanged flush)
        │   │   ├── SpreadTracker.java        cascade/fluid/gravity spread после правки → та же HistoryEntry (fastutil, без boxing)
        │   │   └── AxiomHistory.java         push в приватную историю Dispatcher
        │   ├── mixin/
        │   │   ├── BuilderToolManagerMixin.java        смена builder-слота → hotbar-sync dirty
        │   │   ├── BuilderToolSelectionStateMixin.java pos1/pos2 и др. → hotbar-sync dirty
        │   │   ├── BulkSectionAccessMixin.java       якорь SectionPos для прямых chunk-section записей (journal)
        │   │   ├── ClientLevelMixin.java             server-verified изменения → SpreadTracker (journal)
        │   │   ├── ClientPacketListenerMixin.java
        │   │   ├── ClientTickMixin.java              per-tick hotbar selection sync вне редактора
        │   │   ├── CoreMcPlayerMixin.java
        │   │   ├── DispatcherAccessor.java
        │   │   ├── DispatcherMixin.java              tail Dispatcher.tick → SpreadTracker housekeeping (journal)
        │   │   ├── EditorUIMixin.java
        │   │   ├── EraseBuilderToolMixin.java        Erase pos1/pos2 → hotbar-sync dirty
        │   │   ├── LevelChunkSectionMixin.java       прямые setBlockState секции → WorldCapture (journal)
        │   │   ├── LevelDelegateProxyMixin.java   setBlockAndUpdate фич → правка WE (undo деревьев)
        │   │   ├── LevelSetBlockMixin.java        setBlock ванильного мира → WorldCapture
        │   │   ├── LocalSessionMixin.java
        │   │   ├── MainMenuBarMixin.java
        │   │   ├── MaskManagerAccessor.java
        │   │   ├── PlatformCommandManagerMixin.java
        │   │   ├── SinglePickaxeMixin.java       HEAD cancellable actPrimary → EditSession + session.remember (journal/clicktools)
        │   │   ├── ToolManagerMixin.java         регистрирует WeBrushTool + WeClickTool (tools/clicktools)
        │   │   ├── WorldEditMixin.java
        │   │   └── compat/WorldEditCuiRenderMixin.java   (@Pseudo, опционально)
        │   ├── tool/
        │   │   ├── WeClickTool.java            Axiom-инструмент click-тулов WE (непрерывный RMB-drag, Shift=secondary, info — один клик)
        │   │   ├── ClickToolBackend.java       захват/применение click-тулов на сервере; strokeModified (LongOpenHashSet) дедупликация, cycler/stacker radius
        │   │   └── BlockInfo.java              снимок /tool info для HUD
        │   ├── selection/
        │   │   ├── SelectionSync.java        Axiom → WE до команды, WE → Axiom после
        │   │   ├── AxiomRegionSelector.java  RegionSelector с формой выделения Axiom
        │   │   └── AxiomShapeRegion.java     Region точной воксельной формы
        │   ├── ui/                           ImGui-слой (19 классов)
        │   │   ├── WeMenu.java               меню «WorldEdit» + индикация деградации подсистем
        │   │   ├── WeWindows.java            реестр окон + безопасный рендер + reset мира
        │   │   ├── OperationsWindow.java     главное окно операций по группам
        │   │   ├── BrushesWindow.java        окно «Brushes»: семьи кистей с SVG-иконками
        │   │   ├── BrushOptions.java         Tool Options кисти (форма подтипа //brush) + writeState/loadState для Global Presets
        │   │   ├── ClickToolsSection.java    Tool Options click-тулов (stacker/cycler/tree/floodfill/repl/deltree/info/superpickaxe) + writeState/loadState
        │   │   ├── CommandForm.java          генератор форм из WeParam (+Cache)
        │   │   ├── CommandBrowserWindow.java все команды с поиском
        │   │   ├── ConsoleWindow.java        консоль WE-вывода + ввод команды
        │   │   ├── PatternField.java         поле pattern/mask с live-валидацией и «Mix…»-редактором
        │   │   ├── MaskImport.java           маска Axiom → синтаксис WorldEdit
        │   │   ├── VectorIcon.java           отрисовка SVG-иконок кистей в ImGui (парсер + растеризатор)
        │   │   ├── ValueLists.java           списки значений аргументов WE (+ кеш, сброс при смене мира)
        │   │   ├── FilesPanel.java           schematics + CraftScripts (листинг — на фоновом потоке)
        │   │   ├── Presets.java              пресеты аргументов (//generate, //deform…)
        │   │   ├── SelectionInfo.java        строка о текущем выделении Axiom
        │   │   ├── ResultView.java           отрисовка WeResult
        │   │   ├── Colors.java               цветной текст ImGui
        │   │   └── Ui.java                   экранирование % для printf-формата ImGui
        │   └── we/                           интеграционный слой WorldEdit (11 классов)
        │       ├── WeSchema.java             чтение дерева команд Piston → WeCommand/WeParam
        │       ├── WeCommand.java / WeParam.java / WeResult.java   модели
        │       ├── DirectBackend.java        запуск команд на серверном потоке + validate/suggest
        │       ├── CommandContext.java       ThreadLocal-состояние выполняющейся команды
        │       ├── Console.java / AsyncOutput.java  журнал результатов + «поздний» вывод
        │       ├── SelectionState.java       фингерпринт выделения WE
        │       ├── Singleplayer.java         проверки «мы в одиночке и это локальный игрок»
        │       ├── PlacementTarget.java      camera/selection/player target для radius-команд OperationsWindow
        │       └── ClipboardBridge.java      обмен клипбордами Axiom ↔ WE
        └── resources/
            ├── fabric.mod.json               (все метаданные — плейсхолдеры из mod.properties)
            ├── axiom_worldedit_gui.mixins.json
            ├── axiom_worldedit_gui.compat.mixins.json
            └── assets/axiom_worldedit_gui/
                ├── icon.png                  иконка мода
                ├── icons/*.svg               15 SVG-иконок семей кистей + 15 новых (tool_*/superpickaxe/target_*/action_* для click-тулов и placement-target)
                └── lang/
                    ├── en_us.json            201 ключ
                    └── ru_ru.json            201 ключ (набор ключей идентичен en_us — проверено)
```

---

### 3. Карта модулей (что, где и за что отвечает)

#### 3.1. Инициализация и порядок загрузки

1. Fabric Loader загружает мод только в клиенте (`environment: "client"`) и только вместе с Axiom 6.1.x и WorldEdit 7.4.x (`depends`).
2. Конфиг миксинов подключает плагин `MixinPlugin`: перед применением каждого миксина `shouldApplyMixin` (`MixinPlugin.java:96-116`) проверяет наличие класса-цели по ресурсу classloader'а (`classPresent`, `:171-182`) и — для accessor-миксинов — наличие целевых приватных членов в байткоде (без загрузки класса) через `membersPresent` (`:124-143`) → `readClassNode` (`MixinService.getService().getBytecodeProvider().getClassNode(...)` рефлексивно, `:150-154`). Провал проверки → `MixinPlugin.degrade(subsystem, причина)` и миксин не применяется.
3. `AxiomWorldEditGui.onInitializeClient()` (`AxiomWorldEditGui.java:14-17`) — единственная работа: `GuiConfig.load()` (чтение `config/axiom-worldedit-gui.json`) и лог-строка. Ничего в реестры игры мод **не регистрирует**: ни блоков, ни предметов, ни `CustomPayload`, ни клавиш.
4. При инициализации инструментов Axiom миксин `ToolManagerMixin` добавляет `WeBrushTool.INSTANCE` и `WeClickTool.INSTANCE` в список инструментов Axiom (без дублей) и ставит метки `MixinPlugin.mark("tools")` / `mark("clicktools")`; `WeMenu.checkTools()` дополнительно положительно проверяет инструменты каждый кадр.
5. Первый кадр редактора Axiom → `MainMenuBarMixin` рисует меню, `EditorUIMixin` → `WeWindows.renderAll()` рисует окна (открытость окон хранится в `GuiConfig`, геометрия — в `imgui.ini` самого Axiom, `WeWindows.java:10-13`).
6. При смене мира `WeWindows.renderAll()` сравнивает инстанс интегрированного сервера и клиентский уровень (dimension change/respawn внутри того же сервера) и вызывает `resetWorldState()`, который сбрасывает **все** состояния прошлого мира: `SelectionSync.reset()`, `SpreadTracker.reset()`, `ConsoleWindow.reset()`, `FilesPanel.reset()`, `OperationsWindow.reset()` (+ `PlacementTarget.reset()`), `ClickToolsSection.reset()`, `ValueLists.reset()` (кеш списков значений прошлого дерева команд) и `BrushOptions.reset()`. Кеш схемы команд `WeSchema` пересобирается при смене инстанса сервера или языка.

#### 3.2. Общая/серверная логика (main)

Формально весь код — client-side; «серверная» половина — это методы, выполняющиеся на потоке интегрированного сервера через `MinecraftServer.execute`:

- **`we/DirectBackend.java`** — ядро исполнения. `run(commandLine, hook)` (`DirectBackend.java:50`): публикует выделение Axiom, на серверном потоке достаёт `ServerPlayer`, через `FabricAdapter.get().fromNativePlayer(...)` получает `Player`-актора и вызывает `PlatformCommandManager.handleCommand(new CommandEvent(...))` (`:100`) — ровно так, как будто команда набрана в чате. Также `validate(PATTERN|MASK, input)` — прогон текста через `PatternFactory`/`MaskFactory` WE (`:125`) для live-валидации полей, списки значений аргументов через конвертеры Piston (`:158-171`) и `suggest(partialLine)` через `CommandSuggestionEvent` (`:184-189`). Все фьючерсы завершаются на клиентском потоке (`mc.execute`, `:75`, `:216`).
- **`we/CommandContext.java`** — состояние команды, выполняющейся прямо сейчас (список строк вывода, счётчик журналируемых блоков, снимок выделения «до»); три `ThreadLocal` (текущий `:12`, последний завершённый `:13`, флаг `FROM_ADDON` `:53`), режим `FROM_ADDON` для перехвата вывода.
- **`journal/Journal.java`** — общий undo. Хук `LocalSession.remember`: `flushSession()`, чтение changeSet forward/backward итераторами (особенность `BlockOptimizedHistory`: forward знает только «новый» блок, backward — только «старый», `Journal.java:63-66`, циклы `:71-100` и `:113-122`) и **разделение правки на блоки и биомы**: `BiomeChange3D` собираются отдельно по ячейкам 4×4×4 (`:68-70`, `:74-83`) и уходят в Axiom отдельной `HistoryEntry<BlockOrBiomeBuffer>` через `biomeEntry(...)` (`:104`, `:264-279` — биомы Axiom хранит по ячейкам, undo биомов и блоков — два шага Ctrl+Z, `:171`). Сборка пары `BlockBuffer` (forward/backward) + блочные энтити через `CompressedBlockEntity.compress` (`:199`), и `HistoryEntry` уходит на клиентский поток в `AxiomHistory.push`. Edits, трогающие энтити (`change` не `BlockChange`), остаются в истории WE (`:85-91`); позиция без «старого» блока — тоже (`:123-130`); пустая правка (`:101-103`) и сбой любой стадии — fallback в историю WE (`:178-181`). Для правок полностью мимо `EditSession` (`//feature` включая chunk-section `ore_*`, `//structure`) `Journal.pushCapturedOnly(ctx, level, capturedBefore)` собирает запись только из `WorldCapture`-снапшота (after-состояние читается из мира в момент пуша); `PlatformCommandManagerMixin` вызывает его для остатка после `remember` команды. После пуша обычной записи `Journal` открывает сессию `SpreadTracker.begin(historyEntry)`.
- **`journal/WorldCapture.java`** — фиксация «старых» состояний блоков, меняющихся **мимо** WorldEdit (кисть-предмет: костная мука, саженцы и т.п.). `begin/end()` включает дешёвый volatile-гейт (`WorldCapture.java:25-39`); `beforeSetBlock` (`:43-48`) вызывается из миксина `LevelSetBlockMixin` при каждом `Level.setBlock` и только во время активного захвата кисти запоминает первое «до»-состояние каждой позиции; `BrushBackend` вливает captured-карту в EditSession штриха (`BrushBackend.java:141`, `:151`). Тот же захват покрывает прямые записи в chunk-section мимо `Level.setBlock`: `BulkSectionAccessMixin` (`require=0`, подсистема `"journal"`) якорит выданную секцию к её `SectionPos` (`WorldCapture.noteSection`, `ThreadLocal<Reference2LongOpenHashMap>`), `LevelChunkSectionMixin` (`require=0`, `"journal"`) в TAIL `setBlockState` зовёт `WorldCapture.afterSectionWrite` — before-состояние в ту же capture-карту (для `Journal.pushCapturedOnly`), позиция в `dirty: LongOpenHashSet`; при `end()` `WorldCapture` флашит dirty-позиции через `ServerChunkCache.blockChanged` (`notifyDirty`), поэтому `OreFeature`/`//feature`/`//structure` сразу видны клиенту и попадают в Ctrl+Z.
- **`journal/SpreadTracker.java`** — запланированные серверные тики после правки (текущая вода/лава, падающий песок, рост) становятся частью уже запушенной `HistoryEntry`: `ClientLevelMixin` на `setServerVerifiedBlockState` HEAD/TAIL (гейт `hasActiveSession()`) захватывает старое состояние, `SpreadTracker.onServerBlockUpdate` пишет before/after в backwards/forwards `BlockBuffer` записи и расширяет зону (позиции записи + 6 соседей, рост по мере spread, inclusive `[getMinY(), getMaxY()]`). Коллекции — примитивный fastutil (`LongOpenHashSet zone`, ноль `Long`-boxing), лимит `MAX_TRACKED_POSITIONS=100_000`, idle-timeout 100 тиков `Dispatcher.tick` (`DispatcherMixin` TAIL), инвалидация при смене level/не-топе истории; гейты `AxiomHistory.isAvailable()` + `GuiConfig.isJournalEnabled()` в `begin()`. С `axiom-utilities` не делит состояние (свой capture-slot, своя запись; LIFO-undo безопасен при пересечении зон).
- **`journal/AxiomHistory.java`** — добавляет `HistoryEntry` в приватный `HistoryBuffer` Axiom без повторного применения к миру (блоки уже в мире): `DispatcherAccessor.axiomwegui$applyPendingHistory/getHistory/getHistoryPath`, `HistoryIO.pushEntry`, `Dispatcher.clearActiveSelectionHistory()`, `MixinPlugin.mark("journal")` (`AxiomHistory.java:28-38`). При любой ошибке флаг `available=false` навсегда отключает журнал до перезапуска + `MixinPlugin.degrade("journal", t)` (`:40-41`).
- **`selection/SelectionSync.java`** — двусторонняя синхронизация выделения. Клиентский поток: `publish()` копирует выделение Axiom в `volatile Snapshot` (набор позиций `PositionSet` для свободных форм или null для бокса) по фингерпринту (`:55-75`); серверный поток: `beforeCommand()` кладёт его в `LocalSession` (`CuboidRegionSelector` или `AxiomRegionSelector`, `:92-106`), `afterChange()` растеризует новое выделение WE обратно в Axiom (`SelectionBuffer.AABB` / `SelectionBuffer.Set`, `:116-130`), лимит растеризации 16 000 000 блоков (`:32`), выше — bounding box (`:140-143`). Дополнительно: creative-hotbar (builder tools вне редактора) ↔ WorldEdit — мутации `BuilderToolSelectionState`/`EraseBuilderTool`/`BuilderToolManager` ставят `hotbarDirty`, `ClientTickMixin` раз в клиентский тик зовёт `tickHotbarSync()` (один push на изменение, idle-тик — только чтение флага; смена server/level вне редактора тоже детектируется и сбрасывает состояние). Размеры Axiom 6.2.0 (`SelectionBuffer.size()`/`PositionSet.count()` int→long, `PositionSet.addAABB`) резолвятся рефлексивно по имени один раз, поэтому один бинарник работает и на 6.1.5, и на 6.2.0.
- **`selection/AxiomShapeRegion.java`** — `AbstractRegion` с точной воксельной формой: итератор (`:79-102`), `contains` (`:74-76`), `shift` (`:115-117`, двигается только offset — копия позиций неизменяема), `expand`/`contract` бросают `RegionOperationException` (свободная форма не расширяется, `:105-112`).
- **`selection/AxiomRegionSelector.java`** — адаптер `RegionSelector`: пока игрок не начал кубовидное выделение (`selectPrimary/Secondary`, `:53-60`), регион — форма Axiom; дальше все вызовы делегируются обычному `CuboidRegionSelector` (`:31-36`).
- **`brush/BrushBackend.java`** — захват кисти: `configure(commandLine, mask)` гонит `//brush ...` через `DirectBackend.run` с хуком, который включает `CAPTURING` (ThreadLocal, `BrushBackend.java:44`) и получает построенный `BrushTool` из хука `forceBrush` (`:80-91`); рисование: `dab(blockPos)` на серверном потоке создаёт один `EditSession` на весь штрих и вызывает `brush.build(...)` (`:125-131`); пока штрих рисуется, `WorldCapture` ловит блоки, меняющиеся мимо WorldEdit, и `addToEdit` вливает их в тот же edit (`:141`, `:151`); `finishStroke()` → `endStroke()` → `LocalSession.remember` → журнал (`:176-190`).
- **`tool/ClickToolBackend.java` + `tool/WeClickTool.java`** — не-кистевые инструменты WorldEdit как редакторный инструмент: `ClickToolBackend.configure(commandLine)` захватывает построенный `Tool` (перехват как у кистей), `configureSuperpickaxe(mode, range)` — режимы Single/Area/Recursive; `WeClickTool` ведёт непрерывный RMB-drag-stroke (Shift в момент старта фиксирует secondary на весь штрих, `tool info` — исключение, одиночный клик без истории), весь drag сливается `Journal.beginMerge/endMerge` в одну запись undo. Дедупликация штриха: `strokeVisited` + `strokeModified` (`LongOpenHashSet`) — dab по уже изменённой штрихом позиции пропускается (self-hit защиты от `stacker`-экструзии и новых деревьев), для `cycler`/`stacker`/`tree` с радиусом — позиции в радиусе, уже тронутые штрихом, не обрабатываются повторно (`cycleRadius` проверяет `strokeModified`); `cycler` с радиусом >0 циклит свойство по сфере сам, остальные идут нативным `actPrimary`/`actSecondary` захваченного тула.
- **`we/Singleplayer.java`** — гейт всей интеграции: `active()` = интегрированный сервер и мир не открыт в LAN (`:31-34`); `isLocal(actor)` = актор — локальный игрок (UUID передаётся клиентским потоком через `volatile localPlayer`, `:11`, `:37-40`).
- **`we/Console.java` / `AsyncOutput.java`** — кольцевой буфер результатов (`GuiConfig.consoleLines`, минимум 20, `Console.java:17-23`) и окно 20 секунд (`WINDOW_MS`, `AsyncOutput.java:11`), в которое «поздний» вывод асинхронных команд (`//distr`, `//count`, `//schem load`) дописывается в результат команды-инициатора вместо чата (`:31-45`).
- **`we/ClipboardBridge.java`** — Axiom→WE: чтение `Clipboard.INSTANCE` на клиентском потоке (блоки + `CompressedBlockEntity.decompress()`), сборка `BlockArrayClipboard` с origin (0,0,0) на серверном (`:53-90`); WE→Axiom: применение `ClipboardHolder.getTransform()` (//rotate, //flip), вырезание служебных NBT-ключей (`id/Id/x/y/z/Pos/keepPacked`, `:124`), центрирование и `Clipboard.INSTANCE.setClipboard(...)` (`:137-174`).
- **Утилиты**: `Tr` (I18n c префиксом `axiom_worldedit_gui.`), `Singleplayer`, `SelectionState` (фингерпринт), `WeSchema`/`WeCommand`/`WeParam`/`WeResult` — чистые модели.

Команд бриджера в Brigadier мод не регистрирует; «Data Components» не используются вовсе.

#### 3.3. Клиент (`src/main/java/dev/axiomwegui/ui` + `brush/WeBrushTool`)

Vanilla-экранов (`Screen`) и HUD-рендера у мода **нет** — весь GUI рисуется ImGui внутри кадра редактора Axiom (библиотека `imgui.moulberry92.*`, шейдится в jar Axiom). Отдельных keybind-регистраций мод не делает, но оба тула имеют ненулевые `keybindId()` для идентичности в Global Presets и категории кейбиндов Axiom: `WeBrushTool` — `"axiomwegui.brush"`, `WeClickTool` — `"axiomwegui.click"`, у обоих `defaultKeybind() == 0` (дефолтный бинд не задан — наследуется от `Tool`, не переопределяется). Иконки в `axiomicons.ttf`: `WeBrushTool.iconChar() == 0xE913` (59667; намеренно не `0xE912` — тот занят кастомными тулами `axiom-utilities`), `WeClickTool.iconChar() == 0xE922` (59682). Действия — через систему инструментов Axiom (`UserAction.RIGHT_MOUSE`/`ESCAPE`, Shift — вторичный режим click-тулов, фиксируется на старте штриха).

- `WeMenu` — меню «WorldEdit» (окна, тумблеры журнала и WorldEditCUI, тумблер «carry over» кисти, строка статуса `WeSchema.status()`). Плюс **индикация деградации**: grace-период 120 кадров для хука окон (`GRACE_FRAMES`, `WeMenu.java:15`, `:25-27`) и положительная проверка кисти в списке инструментов (`checkTools`, `:68-82`); все подсистемы из `MixinPlugin.degraded()` выводятся предупреждающими строками в меню (`:55-56`, ключи через `statusKey`, `:84-86`).
- `WeWindows` — реестр окон (`operations`, `console`, `commands`, `brushes`, `:15-18`), `renderAll()` оборачивает каждый рендер в `try/catch RuntimeException` и закрывает упавшее окно (`safely`, `WeWindows.java:67-73`) — одна ошибка окна не валит редактор; при смене инстанса сервера — единый `resetWorldState()` (`:59-65`); окно «Brushes» один раз показывается игроку через `GuiConfig.introduceBrushesWindow()` (`:48-51`).
- `OperationsWindow` — группы операций (terrain / shapes / world / selection / entities / session) как хардкод-список путей команд (`GROUPS`, `OperationsWindow.java:27-38`) + кнопки форм из `WeSchema` + панель schematics/scripts + кнопки пересборки выделения в форму (`//sel ellipsoid|cyl|sphere|cuboid`, `:143-164`); `reset()` чистит статусные сообщения прошлой смены мира и `PlacementTarget.reset()`. Группы terrain/shapes/entities идут через placement-target selector (camera/selection/player, иконки `target_*`, `we/PlacementTarget` → `DirectBackend.run(..., placementTarget)`) — radius-команды там действуют у камеры/выделения, а не у замороженного тела игрока редактора. Группы/операции разворачиваются `ImGui.treeNode` (collapsible tool settings).
- `CommandForm` — генератор формы: поле на аргумент, чекбокс на switch-флаг, поле на value-флаг; собирает командную строку (кавычки для значений с пробелами, дефолты, групповые аргументы `/brush apply <shape> ...`, `buildLine` `CommandForm.java:430-436`); запуск — через настраиваемый `runner` (`:34`, `withRunner` `:61-62` — так `BrushOptions` отправляет через `BrushBackend.configure`, `BrushOptions.java:383`).
- `PatternField` — поле pattern/mask с дебаунсом 300 мс (`CHECK_DELAY_MS`, `PatternField.java:34`, `:300`) и валидацией через `DirectBackend.validate`; кнопка «Active block» (Tool.getActiveBlock + BlockStateParser.serialize, `:269-275`); «Mix…»-редактор списка блоков с весами (`30%stone,70%andesite`, `:205`); для масок — «From Axiom» → `MaskImport`.
- `MaskImport` — конвертер маски Axiom (15 классов `com.moulberry.axiom.mask.elements.*`) в синтаксис WorldEdit (`>grass_block`, `$plains`, `=y>64`, `#solid`…), непереводимые узлы → `Unsupported` с сообщением игроку.
- `ConsoleWindow` — журнал результатов (`ResultView`), кнопки `//undo`/`//redo`, поле ввода любой команды; `reset()` (`ConsoleWindow.java:24-26`) сбрасывает scroll-версию при смене мира.
- `CommandBrowserWindow` — все 185 команд с поиском по пути/алиасу/описанию и формой каждой листовой команды.
- `BrushesWindow` — окно «Brushes»: кисти WorldEdit по семьям (Shapes / Terrain / Nature / Other / More — `GROUPS`, `BrushesWindow.java:33`) в виде иконочных кнопок с SVG-иконками (`VectorIcon`) и подписями-аббревиатурами (`SHORT`, `:54`); клик выбирает кисть (`select`, `:205`) и открывает её в `BrushOptions`. Показывается один раз после установки (`GuiConfig.introduceBrushesWindow`).
- `VectorIcon` — мини-рендерер SVG: парсит `assets/axiom_worldedit_gui/icons/<семья>.svg` (15 файлов — butcher, cylinder, dilate, erode, extinguish, feature, forest, gravity, heightmap, item, lower, morph, snow, snowsmooth, splatter) в фигуры (`load` `VectorIcon.java:75`, разбор path-данных `:202-260`, `parsePath` `:265`) и рисует их в ImGui-окне (`get`, `:48`). Все иконки загружены в `GLYPHS`-кеш символов (`BrushesWindow.java:185`, `axiomGlyph` `:187`).
- `ValueLists` — списки значений аргументов WE (tree-типы, формы, биомы, направления…) из конвертеров Piston через `DirectBackend.values`, кешируются по `Key` аргумента (`CACHE`/`LOADING`, `ValueLists.java:24-25`); для `BaseItem` — реестр предметов Minecraft (`:40`); `reset()` (`:33-35`) сбрасывает кеш при смене мира вместе со схемой команд.
- `BrushOptions` — выбор подтипа `//brush` (список берётся из `WeSchema`, включая подкоманды `apply`/`paint`), форма настроек, опциональная маска, статус активной кисти. **Global Presets / PresetWidget**: `BrushOptions.writeState(CompoundTag)` сохраняет путь кисти, полную коммандную строку (`line`), все значения формы `CommandForm` (`fields`, через `CommandForm.writeValues/readValues`), маску и — для 3D-иконки блока на тайле пресета — первый блок паттерна под NBT-ключом `"Block"` (`PatternField.firstBlockOfPattern` — первый plain-блок weighted-паттерна вида `30%stone,70%andesite`, полностью квалифицированный `minecraft:...[props]`, null для тегов/`#clipboard`). `BrushOptions.loadState(tag)` восстанавливает выбор, форму и маску и **сразу** пересобирает кисть в WorldEdit (`BrushBackend.configure(line, mask)`), помечая загруженное состояние applied (`appliedKey`/`pendingKey`), чтобы `autoApply` не послал ту же команду второй раз. Пустой `CompoundTag` (Axiom грузит им каждый тул на старте в `ToolManager.initializeTools`) — guard: `path.isEmpty()` → `return false`, ничего не применяется и не крашится; тот же guard — в `ClickToolsSection.loadState` (`!known → false`).
- `ClickToolsSection` — Tool Options секции WorldEdit Tools (`ClickToolsSection.renderOptions`): икон-сетка `deltree`/`tree`/`cycler`/`floodfill`/`stacker`/`repl`/`info` + `superpickaxe` (Single/Area/Recursive + range), форма выбранного тула из `WeSchema`, радиус `cycler` (0 = нативный одиночный блок, 1..16 — сфера), вторичные режимы Shift+RMB, HUD `tool info`. Его NBT-зеркало для Global Presets: `writeState` (`tool`, `cyclerRadius`, `fields` формы / `spMode`+`spRange` у superpickaxe, `line`) и `loadState` — восстановление + немедленный `ClickToolBackend.configure(line)` / `configureSuperpickaxe(...)` с тем же `appliedKey`/`superpickaxeApplied` suppression для `autoApply`/`autoApplySuperpickaxe`.
- `FilesPanel` — каталоги `saveDir`/`scriptsDir` из `WorldEdit.getConfiguration()`, список `.schem/.schematic/.nbt/.js`, `//schem load/save`, `/cs <script>`, а «load → Axiom» ждёт позднего ответа (лимит 15 с, `LOAD_TIMEOUT_MS`, `FilesPanel.java:56`) и затем тянет клипборд в Axiom (`:71-86`). **Листинг каталогов — асинхронный**: раз в 3 секунды (`RESCAN_MS`, `:26`) кадр только захватывает ссылки конфига WE и ставит задачу в однопоточный daemon-экзекутор `SCANNER` (`:29-33`); фоновая задача строит списки и публикует их как целые `volatile`-снимки (`:40-46`, `:192-207`), повторные запуски страхуются `AtomicBoolean scanning` (`:35`, `:177-179`). Поток рендера сам по путям не ходит и файлы не читает.
- `WeBrushTool` — инструмент кисти: `render()` каждый кадр проверяет зажатие ПКМ, `dabAtCursor()` троттлит dab'ы (20 мс `DAB_INTERVAL_MS` + 2 px `MIN_MOUSE_MOVE`) и рейкастит блок под курсором через `Tool.raycastBlock()`; `writeSettings/loadSettings` делегируют в `BrushOptions.writeState/loadState` (см. выше — полный restore для Global Presets, а не только тип кисти). Идентичность тула: `keybindId()="axiomwegui.brush"`, `iconChar()=0xE913` (59667), `defaultKeybind()==0`; `renderAdjustment` для Ctrl+MMB резолвит обе сигнатуры `SimpleRadiusAdjustment.renderAdjustment` (6.1.5 без min-radius и 6.2.0 с ним) рефлексивно, поэтому один jar работает на обеих версиях Axiom.
- `WeClickTool` — инструмент click-тулов: непрерывный RMB-drag как у кисти (интерполяция dab'ов при быстром движении, `MAX_FILL_DABS=64`), Shift+RMB-edge детектируется в `render()` (у `RIGHT_MOUSE` Axiom нет modifier-mask), secondary фиксируется на старте штриха; `tool info` — одиночный клик. `writeSettings/loadSettings` делегируют в `ClickToolsSection.writeState/loadState`; идентичность: `keybindId()="axiomwegui.click"`, `iconChar()=0xE922` (59682), `defaultKeybind()==0`.

#### 3.4. Сеть (`network`)

**Сетевого слоя нет.** Ни одного `CustomPayload`, `PayloadTypeRegistry` или `ClientPlayNetworking` в коде (проверено grep-ом). Вместо пакетов:

- клиентский поток → серверный: `MinecraftServer.execute(...)` (DirectBackend, ClipboardBridge, BrushBackend) и `volatile SelectionSync.pending` (клиент пишет, сервер читает);
- серверный поток → клиентский: `Minecraft.getInstance().execute(...)` (журнал, вывод консоли) и `ThreadLocal`-хендофф `CommandContext.takeLast()` в пределах одного `server.execute`.
- Единственный миксин в ванильный сетевой класс — `ClientPacketListenerMixin`: перехватывает **исходящее** `sendCommand(String)` перед отправкой чат-команды, чтобы опубликовать выделение Axiom (`ClientPacketListenerMixin.java:15-22`) — пакетов он не читает и не пишет.

#### 3.5. Инъекции (`mixin`) — сводная таблица

Все инъекции во внешние классы объявлены с `require = 0`, а конфиг — `required: false` / `defaultRequire: 0`: провал не роняет игру. Каждый хук-обработчик первым делом ставит метку `MixinPlugin.mark("<подсистема>")` («хук жив»), а любое исключение ловится и превращается в `MixinPlugin.degrade(...)`.

| Файл миксина | Целевой класс | Аннотации | Что меняет / открывает |
|---|---|---|---|
| `mixin/MainMenuBarMixin.java` | `com.moulberry.axiom.editor.windows.MainMenuBar` (Axiom) | `@Inject` ×1 (`require=0`): метод `render`, точка `INVOKE` перед `ImGui.endMainMenuBar()` (`:14-18`) | Дорисовывает меню «WorldEdit» (`WeMenu.render()`), метка `ui.menu`, деградация → `ui` (`:19-26`) |
| `mixin/EditorUIMixin.java` | `com.moulberry.axiom.editor.EditorUI` (Axiom) | `@Inject` ×1 (`require=0`): метод `drawOverlayInternal`, точка перед `TickBlocksModal.render()` (`:14-18`) | Каждый кадр редактора вызывает `WeWindows.renderAll()`, метка `ui.windows`, деградация → `ui` (`:19-26`) |
| `mixin/ToolManagerMixin.java` | `com.moulberry.axiom.tools.ToolManager` (Axiom) | `@Inject` ×1 (`require=0`): `initializeTools` @RETURN | Добавляет `WeBrushTool` и `WeClickTool` в список инструментов Axiom (без дублей), метки `tools`/`clicktools`, деградация → `tools`/`clicktools` |
| `mixin/BulkSectionAccessMixin.java` | `net.minecraft.world.level.chunk.BulkSectionAccess` (ванилла, `remap=false`) | `@Inject` ×1 (`require=0`) @TAIL: `getSection(BlockPos)` | Якорит выданную `LevelChunkSection` к `SectionPos` (`WorldCapture.noteSection`) при активном захвате, метка/деградация → `journal` |
| `mixin/LevelChunkSectionMixin.java` | `net.minecraft.world.level.chunk.LevelChunkSection` (ванилла, `remap=false`) | `@Inject` ×1 (`require=0`) @TAIL: `setBlockState(x,y,z,state,locked)` | Прямые записи фич (`OreFeature`) → `WorldCapture.afterSectionWrite` (before-state + dirty для `blockChanged` flush), метка/деградация → `journal` |
| `mixin/SinglePickaxeMixin.java` | `com.sk89q.worldedit.command.tool.SinglePickaxe` (WorldEdit) | `@Inject` ×1 @HEAD (`require=0`, cancellable) + ×1 @TAIL (`require=0`) `actPrimary` | Заменяет тело: та же поломка через `EditSession`, с `flushSession()` и явным `session.remember(edit)` (WE 7.4.6 single-pickaxe `remember` не зовёт вообще — проверено javap и headless-харнессом: история WE после поломки пуста); TAIL-fallback запоминает сессию, созданную оригинальным телом. Метка/деградация → `journal` |
| `mixin/ClientLevelMixin.java` | `net.minecraft.client.multiplayer.ClientLevel` (ванилла, `remap=false`) | `@Inject` ×2 (`require=0`) @HEAD/@TAIL: `setServerVerifiedBlockState` | HEAD/TAIL capture старого состояния → `SpreadTracker` (гейт `hasActiveSession()`), метка/деградация → `journal` |
| `mixin/ClientTickMixin.java` | `net.minecraft.client.Minecraft` (ванилла, `remap=false`) | `@Inject` ×1 (`require=0`) @TAIL: `tick` | `SelectionSync.tickHotbarSync()` каждый клиентский тик вне зависимости от редактора, метка → `commands` |
| `mixin/DispatcherMixin.java` | `com.moulberry.axiom.world_modification.Dispatcher` (Axiom) | `@Inject` ×1 (`require=0`) @TAIL: `tick` | `SpreadTracker.onClientTick()` (idle-timeout/housekeeping), метка/деградация → `journal` |
| `mixin/BuilderToolManagerMixin.java` | `com.moulberry.axiom.buildertools.BuilderToolManager` (Axiom) | `@Inject` ×1 (`require=0`) @TAIL: `setToolSlotSelected(int)` | `SelectionSync.markHotbarDirty()` при смене builder-слота, метка → `commands` |
| `mixin/BuilderToolSelectionStateMixin.java` | `com.moulberry.axiom.buildertools.BuilderToolSelectionState` (Axiom) | `@Inject` ×8 (`require=0`) @TAIL: `setPos1/setPos2/leftClick/rightClick/middleClick/resetSelection/nudge/restoreFrom` | Каждая мутация → `markHotbarDirty()`, метка → `commands` |
| `mixin/EraseBuilderToolMixin.java` | `com.moulberry.axiom.buildertools.EraseBuilderTool` (Axiom) | `@Inject` ×7 (`require=0`) @TAIL: `setPos1/setPos2/leftClick/rightClick/middleClick/reset/applySelectionRestore` | Тот же hotbar-dirty (у Erase свои pos-поля), метка → `commands` |
| `mixin/MaskManagerAccessor.java` | `com.moulberry.axiom.mask.MaskManager` (Axiom) | `@Accessor` (static) на поле `configuredMask` (`:11-14`) | Читает маску Tool Masks Axiom; член верифицируется `MixinPlugin` по байткоду, подсистема `mask` |
| `mixin/DispatcherAccessor.java` | `com.moulberry.axiom.world_modification.Dispatcher` (Axiom) | `@Accessor` `history`; `@Invoker` `applyPendingHistory`; `@Invoker` `getHistoryPath` (`:14-27`) | Доступ к приватной истории блоков Axiom для общего undo; члены верифицируются плагином, подсистема `journal` |
| `mixin/LevelSetBlockMixin.java` | `net.minecraft.world.level.Level` (ванилла, `remap=false`) | `@Inject` ×1 (`require=0`) @HEAD: `setBlock(BlockPos, BlockState, int, int)` (`:19-28`) | Каждый `setBlock` ванильного мира отдаётся в `WorldCapture.beforeSetBlock` — во время рисования кисти-предмета ловит «старые» блоки (костная мука, деревья), растущие мимо WorldEdit; метка/деградация → `journal` |
| `mixin/LevelDelegateProxyMixin.java` | `com.sk89q.worldedit.coremc.internal.CoreMcServerLevelDelegateProxy` (WE, stand-in level для генерации фич) | `@Shadow` приватный `setBlock` (`:25-28`, верифицируется плагином по байткоду); `@Inject` ×1 (`require=0`, cancellable) @HEAD: `invoke` (`:30-42`) | Фичи WE, зовущие `setBlockAndUpdate` (брёвна упавших деревьев и др.), перенаправляются в `setBlock` stand-in level — попадают в правку и отменяются; на сбой — откат к поведению «мимо undo», подсистема `journal` |
| `mixin/LocalSessionMixin.java` | `com.sk89q.worldedit.LocalSession` (WorldEdit) | `@Inject` ×3 (`require=0`): `remember(EditSession)` @HEAD cancellable, `createEditSession(Actor)` @RETURN, `setTool(ItemType, Tool)` @HEAD cancellable; `forceBrush` @HEAD cancellable только на 1.21.1+ | 1) Передаёт правку WE в `Journal.tryRecord` и отменяет собственную запись WE; 2) запоминает новейшую сессию для `SinglePickaxeMixin`; 3) на 1.21.1+ при захвате кисти отдаёт её `BrushBackend` из хука `forceBrush` (единственный путь кисти, как в проверенном 0.3.0); на 1.20.1 привязку кисти никто не отменяет — кисть биндится к dummy-предмету и забирается из сессии в `BrushBackend.Capture.restoreHand`; 4) при захвате `/tool` отдаёт инструмент `ClickToolBackend` вместо привязки к предмету |
| `mixin/PlatformCommandManagerMixin.java` | `com.sk89q.worldedit.extension.platform.PlatformCommandManager` (WE) | `@Inject` ×2 (`require=0`): `handleCommand(CommandEvent)` @HEAD (`:25-46`) и @RETURN (`:48-62`) | Оборачивает каждую команду локального игрока: до — публикация выделения Axiom в сессию и `CommandContext.begin`, после — возврат изменившегося выделения в Axiom и `CommandContext.end`; метка/деградация → `commands` |
| `mixin/WorldEditMixin.java` | `com.sk89q.worldedit.WorldEdit` (WE) | `@Inject` ×4 (`require=0`) @HEAD/@RETURN: `handleBlockLeftClick`, `handleBlockRightClick` (`:50-72`) | Клик палочкой WorldEdit (вне редактора) тоже синхронизирует новое выделение в Axiom (снимок «до» в `ThreadLocal`, `:21`); метка/деградация → `wand` |
| `mixin/CoreMcPlayerMixin.java` | `com.sk89q.worldedit.coremc.internal.CoreMcPlayer` (WE, Actor локального игрока) | `@Inject` ×5 (`require=0`) @HEAD cancellable: `print(Component)` (`:38-49`), `print` (`:51-56`), `printError` (`:58-63`), `printRaw` (`:65-70`), `printDebug` (`:72-77`) | Перехватывает весь текстовый вывод WorldEdit: в консоль аддона (`CommandContext.lines`) или в окно асинхронного вывода, отменяя выдачу в чат; метка/деградация → `output` |
| `mixin/ClientPacketListenerMixin.java` | `net.minecraft.client.multiplayer.ClientPacketListener` (ванилла, `remap=false`) | `@Inject` ×1 (`require=0`) @HEAD: `sendCommand(String)` (`:15-22`) | Перед отправкой любой чат-команды публикует выделение Axiom — чат-команды WE работают по выделению Axiom; метка → `commands` |
| `mixin/compat/WorldEditCuiRenderMixin.java` | `org.enginehub.worldeditcui.event.listeners.CUIListenerWorldRender` (WorldEditCUI, `@Pseudo`, `remap=false`) | `@Inject` ×1 @HEAD cancellable, `require=0` (`:19-24`) | Пока редактор Axiom открыт и включена настройка, отменяет рендер линий выделения WorldEditCUI (Axiom уже рисует то же самое) |

Миксины во внешние классы объявлены с `remap = false` — корректно, т.к. в 26.3 деобфускация встроенная и промежуточных имён нет.

#### 3.6. Ресурсы и Datagen

- `assets/axiom_worldedit_gui/lang/en_us.json` и `ru_ru.json` — по **201 ключу**, наборы ключей идентичны (проверено скриптом; `menu.*`, `window.*`, `group.*`, `form.*`, `console.*`, `brush.*`, `tool.*` (click-тулы, superpickaxe, info, cycler-radius), `placement.*` (placement-target selector), `mask.*`, `pattern.*`, `selection.*`, `files.*`, `shape.*`, `expr.*`, `status.*` — включая ключи `status.broken.*` деградации подсистем, `clipboard.*`, `commands.*`). Датагена нет — файлы написаны руками; `fabric-datagen`-entrypoint отсутствует.
- `data/<modid>` **не существует** — рецептов, прогрессий, тегов у мода нет.
- Конфиг: `config/axiom-worldedit-gui.json` (`GuiConfig`): `openWindows`, `journal` (по умолчанию true), `hideCuiInEditor` (true), `brushCarryOver` (true), `brushesWindowIntroduced` (false), `consoleLines` (200, минимум 20) — `GuiConfig.java:44-49`. **Чтение** — при старте в `load()` (`:54-69`); **запись — всегда асинхронная**: сеттеры (`:104-151`) только заменяют `volatile`-снимок `data` (copy-on-write для `openWindows`, `:146-151`) и ставят задачу в однопоточный daemon-экзекутор `SAVER` (`:27-35`, `:74-90`), который пишет `.tmp` и атомарно переименовывает его в целевой файл (fallback без `ATOMIC_MOVE`, `:82-84`) — сбои не truncate'ят конфиг, кадр ImGui диска не ждёт.
- `docs/` и `research/` — документация плана и справочник команд WorldEdit 7.4.6; `publishing/` — материалы стора (описание, иконки, скриншоты); в сборку не входят.

---

### 4. Разбор интеграций со сторонними модами

#### 4.1. Список интегрируемых модов

| Мод | Статус | Как заявлен |
|---|---|---|
| **Axiom 6.1.5–6.2.0** (6.1.x–6.2.x) | обязательный | `fabric.mod.json depends: axiom >=6.1.5 <6.3`; jar Axiom — локальный compile-classpath (`gradle.properties:35`, `build.gradle:26-28`) |
| **WorldEdit 7.4.6 Fabric** | обязательный | `depends: worldedit >=7.4.6 <7.5`; локальный jar в classpath (`gradle.properties:36`) |
| **WorldEditCUI** | опциональный | `suggests: "*"`; взаимодействие только через `@Pseudo`-миксин |
| **Fabric API** | не заявлен ни в depends, ни в suggests | код аддона не использует его API (только `net.fabricmc.loader.api.*` из Loader); на compile-classpath приходит с официального Maven (`gradle.properties:14`, `build.gradle:22`) — нужен потому, что классы Axiom реализуют интерфейсы его модулей |

#### 4.2. Механика связки — Axiom

- **Встраивание GUI в чужой кадр**: инъекции до `ImGui.endMainMenuBar()` (`MainMenuBarMixin.java:16`) и до `TickBlocksModal.render()` (`EditorUIMixin.java:16`) — окна аддона становятся частью ImGui-стека Axiom, наследуя его фокус/клавиатуру. Сам ImGui — пакейдж-шифлед `imgui.moulberry92.*` из jar Axiom (используется во всех файлах `ui/`).
- **Расширение списка инструментов**: `WeBrushTool` и `WeClickTool` реализуют `com.moulberry.axiom.tools.Tool` — полный контракт Axiom (`callAction`, `render`, `displayImguiOptions`, `reset`, `toolDeselected`, `name`, `writeSettings`/`loadSettings`, `iconChar`, `keybindId`, `requiredPermissions`); регистрация обоих — инъекцией в `ToolManager.initializeTools` (`ToolManagerMixin`, без дублей). Идентичность/пресеты: `WeBrushTool.keybindId()="axiomwegui.brush"`, `iconChar()=0xE913` (59667, не `0xE912` — занят `axiom-utilities`); `WeClickTool.keybindId()="axiomwegui.click"`, `iconChar()=0xE922` (59682); у обоих `defaultKeybind()==0`. `writeSettings/loadSettings` обоих тулов сохраняют полное состояние для Axiom Global Presets/PresetWidget (форма `CommandForm`, строка команды, маска/радиус/режим; для кисти — ещё `"Block"`-NBT для 3D-иконки блока на тайле, см. `BrushOptions.writeState`/`PatternField.firstBlockOfPattern`) и при `loadSettings` сразу пересобирают тул в WorldEdit (`BrushBackend.configure`/`ClickToolBackend.configure`) с guard на пустой `CompoundTag` при стартовой инициализации. Рейкаст мира — `Tool.raycastBlock()`, права — `AxiomPermission.TOOL`. Окно «Brushes» и сетки click-тулов/placement-target рисуют SVG-иконки (`ui/VectorIcon` — собственный мини-парсер SVG, `assets/axiom_worldedit_gui/icons/*.svg`), сам ImGui их рисовать не умеет `[неочевидно — обёртка ImGui Axiom не проверялась на встроенную SVG-поддержку]`.
- **Чтение состояния Axiom**: выделение — `Selection.getSelectionBuffer()` / `Selection.setBufferWithHistory` и `SelectionBuffer.AABB|Set`; активный блок — `Tool.getActiveBlock()`; маска — accessor в `MaskManager.configuredMask`; история — accessor/invoker в `Dispatcher` (`history`, `applyPendingHistory`, `getHistoryPath`) + публичные `Dispatcher.historyIdentifier`, `HistoryIO.pushEntry`, `Dispatcher.clearActiveSelectionHistory()`.
- **Обмен данными**: клипборд — `Clipboard.INSTANCE` / `ClipboardObject.blockRegion()/blockEntities()`, `ChunkedBlockRegion`, `CompressedBlockEntity.compress/decompress`; воксельные коллекции — `PositionSet`, `ChunkedBooleanRegion`.
- **Компиляция**: классы публичного клиентского API Axiom лежат во вложенном jar `axiomclientapi-unobf.jar`, который задача `extractAxiomNestedJars` распаковывает из локального jar Axioma и добавляет в classpath (`build.gradle:47-49`, `:52-57`).

#### 4.3. Механика связки — WorldEdit

- **Исполнение команд без чата и без Brigadier**: прямые `PlatformCommandManager.handleCommand(new CommandEvent(actor, line))` (`DirectBackend.java:100`) — тот же путь, что и у чат-команды, поэтому срабатывают все внутренние события WE (включая смену выделения).
- **Чтение схемы команд**: дерево Piston (`org.enginehub.piston.Command/CommandPart/CommandFlag/...`) через `getCommandManager().getAllCommands()` (`WeSchema.java:70-72`) — формы всегда соответствуют установленной версии WE, аннотации в jar не нужны.
- **Валидация ввода**: `getPatternFactory()/getMaskFactory().parseFromInput(...)` с `ParserContext` (actor/world/extent/session/restricted) (`DirectBackend.java:130-149`).
- **Адаптация типов**: `FabricAdapter.get().fromNativePlayer/fromNativeBlockState/toNativeBlockState`, `NBTConverter.fromNative/toNative` (из `coremc.internal`) — мост vanilla NBT/BlockState ↔ WE.
- **Захват кисти**: вместо биндинга кисти к предмету — перехват `LocalSession.forceBrush` (7.3+) или, на 7.2.15 (1.20.1), временный dummy tool-предмет в руке + захват настроенной кисти из сессии (`session.getTool(dummyType)` → `session.setTool(dummyType, null)`, восстановление предмета в `finally`) — `BrushTool` хранится в `BrushBackend`; рисование — прямой `brush.build(editSession, pos, material, size)`. На 1.21.1+ рука никогда не трогается (`WePlatform.brushBindsToItem()` = false).
- **Undo-мост**: `LocalSession.remember` перехвачен; changeSet разбирается итераторами `forwardIterator`/`backwardIterator` с учётом специфики `BlockOptimizedHistory` (комментарий `Journal.java:63-66`); **биомы** выделяются из `BiomeChange3D` в отдельную запись истории Axiom (`Journal.java:68-83`, `:264-279`).
- **Undo мимо WorldEdit**: рост костной муки/деревьев при рисовании кисти-предмета ловится на `Level.setBlock` (`LevelSetBlockMixin` → `WorldCapture`) и вливается в edit штриха; фичи, зовущие `setBlockAndUpdate` через stand-in level, перенаправляются в его `setBlock` (`LevelDelegateProxyMixin`); прямые chunk-section записи `OreFeature` (`//feature ore_*`, `//structure`) ловятся парой `BulkSectionAccessMixin`+`LevelChunkSectionMixin` → `WorldCapture` (before + dirty-flush `ServerChunkCache.blockChanged`) и пушатся `Journal.pushCapturedOnly`. Запланированный spread после правки (жидкости/гравитация) дописывает `SpreadTracker` в ту же `HistoryEntry`; `SinglePickaxeMixin` чинит single-superpickaxe, чей `actPrimary` в WE 7.4.6 не зовёт `remember` (явный `session.remember` после поломки).
- **Клипборд**: `BlockArrayClipboard` + `ClipboardHolder` + `BlockTransformExtent.transform` (бейкинг //rotate////flip), `LazyReference<LinCompoundTag>` для NBT.

#### 4.4. Безопасность загрузки (защита от `NoClassDefFoundError` и сломанных интеграций)

1. **WorldEditCUI отсутствует** → миксин объявлен в отдельном конфиге с `required:false` + `@Pseudo` + `require=0` (`WorldEditCuiRenderMixin.java:16-19`): класс-цель резолвится лениво, при отсутствии мода инъекция просто не применяется.
2. **Axiom/WorldEdit отсутствуют** → защита не нужна: оба в `depends`, Loader не даст загрузить мод, а compile-time ссылки на `com.moulberry.*`/`com.sk89q.*` резолвятся их локальными jar-ами (`libs/`).
3. **Изменились внутренности Axiom/WorldEdit** (переименование класса или приватного члена) → трёхуровневая деградация:
   - `MixinPlugin.shouldApplyMixin` не находит класс-цель по ресурсу classloader'а → миксин не применяется, подсистема помечается деградировавшей (`MixinPlugin.java:102-107`, `:171-182`);
   - accessor/invoker-члены пропали или переименованы → плагин читает `ClassNode` цели из bytecode-провайдера Mixin (не загружая класс) рефлексивно, т.к. ASM-типов нет на compile-classpath, и сверяет `MixinPlugin.ACCESSOR_MEMBERS` (`MixinPlugin.java:45-50`, `:109-115`, `:124-154`; `@Shadow setBlock` в `LevelDelegateProxyMixin` тоже в этом списке); без этого Mixin бросил бы `InvalidAccessorException` при загрузке класса и уронил игру;
   - runtime-сбои хуков ловятся `catch (Throwable)` в каждом обработчике и в `Journal.tryRecord`/`AxiomHistory.push` (`Journal.java:178-181`, `AxiomHistory.java:40-41`) с `MixinPlugin.degrade(...)`;
   - итог виден игроку: меню показывает список деградировавших подсистем (`WeMenu.java:55-56`), окно с непрошедшим grace-периодом хуком выключается (`WeMenu.java:25-27`).
4. **Упало окно** → `WeWindows.safely` ловит `RuntimeException` и закрывает окно, редактор продолжает работу (`WeWindows.java:67-73`).
5. **Сервер недоступен / не одиночка** → `Singleplayer.active()`, `DirectBackend` возвращает локализованную ошибку (`:59-62`), UI показывает `status.multiplayer`; валидация/подсказки просто возвращают fallback (`onServer(..., fallback)`, `DirectBackend.java:165-188`).
6. **Сборка без локальных jar-ов** → `checkLocalDeps` падает до компиляции с инструкцией, куда положить jar или как переопределить пути (`build.gradle:44-58`).

---

### 5. Архитектурные схемы и потоки данных

#### 5.1. Компонентная диаграмма

```mermaid
flowchart TD
    subgraph loader["Fabric Loader (environment: client)"]
        entry["AxiomWorldEditGui — ClientModInitializer"]
    end

    subgraph core["Ядро аддона dev.axiomwegui"]
        config["GuiConfig — async save"]
        plugin["MixinPlugin — health tracker / degrade"]
        menu["ui.WeMenu"]
        wins["ui.WeWindows + Operations/Console/Commands/BrushOptions/PatternField"]
        forms["ui.CommandForm + Presets + MaskImport"]
        schema["we.WeSchema — дерево команд Piston"]
        backend["we.DirectBackend + CommandContext"]
        consolest["we.Console + AsyncOutput"]
        bridge["we.ClipboardBridge"]
        sel["selection.SelectionSync + AxiomRegionSelector + AxiomShapeRegion"]
        journal["journal.Journal + AxiomHistory + SpreadTracker/WorldCapture"]
        brush["brush.BrushBackend + WeBrushTool"]
        click["tool.ClickToolBackend + WeClickTool"]
    end

    subgraph axiommod["Axiom 6.1.5–6.2.0 — обязательный"]
        axui["EditorUI / MainMenuBar / ToolManager"]
        axstate["Clipboard / Selection / MaskManager / Tool.getActiveBlock"]
        axhist["Dispatcher / HistoryBuffer / HistoryIO"]
        aximgui["imgui.moulberry92 — ImGui-байндинг"]
        axtool["Tool / UserAction / RayCaster / AxiomPermission"]
    end

    subgraph wemod["WorldEdit 7.4.6 — обязательный"]
        wepcm["PlatformCommandManager.handleCommand"]
        wesess["LocalSession / EditSession / BrushTool"]
        weclick["WorldEdit.handleBlockLeftClick / RightClick"]
        weactor["CoreMcPlayer — Actor локального игрока"]
        wefac["PatternFactory / MaskFactory / FabricAdapter / NBTConverter"]
    end

    subgraph vanilla["Minecraft 26.3 — деобфусцирован"]
        vcl["ClientPacketListener.sendCommand"]
        vsrv["MinecraftServer — интегрированный сервер"]
        vi18n["I18n — lang-файлы"]
    end

    subgraph optional["WorldEditCUI — опциональный"]
        cui["CUIListenerWorldRender.onRender"]
    end

    entry --> config
    axui -- "@Inject require=0: render / drawOverlayInternal" --> menu
    axui -- "@Inject require=0: drawOverlayInternal" --> wins
    plugin -- "mark / degrade" --> menu
    aximgui --- wins
    menu --> schema
    wins --> forms
    forms --> schema
    forms -- "DirectBackend.run / validate / suggest" --> backend
    backend -- "server.execute" --> vsrv
    vsrv --> wepcm
    wepcm -- "@Inject HEAD/RETURN require=0" --> sel
    wepcm -- "Context.begin/end" --> backend
    weactor -- "@Inject print* cancellable" --> consolest
    backend --> consolest
    wins --> consolest
    vcl -- "@Inject sendCommand HEAD" --> sel
    weclick -- "@Inject HEAD/RETURN" --> sel
    backend -- "forceBrush capture" --> brush
    wesess -- "@Inject remember / forceBrush" --> journal
    brush --> axtool
    click --> axtool
    click --> wesess
    journal -- "mc.execute push" --> axhist
    sel -- "read/publish" --> axstate
    bridge -- "read/write clipboard" --> axstate
    bridge -- "server.execute" --> wesess
    wins -- "translate masks" --> axstate
    vi18n --- menu
    cui -- "@Pseudo require=0: hide in editor" --> config
```

#### 5.2. Сценарий 1 — запуск команды из формы (полный цикл с синхронизацией выделения и undo)

```mermaid
sequenceDiagram
    autonumber
    participant P as "Игрок / ImGui-форма (CommandForm)"
    participant C as "Клиентский поток (DirectBackend.run)"
    participant S as "Серверный поток (интегрированный сервер)"
    participant W as "WorldEdit PlatformCommandManager"
    participant J as "Journal через LocalSession.remember"
    participant K as "Клиентский поток (Console + ResultView)"

    P->>C: "Run: '//set stone' (собранная строка)"
    C->>C: "SelectionSync.publish() — снимок выделения Axiom в volatile Snapshot"
    C->>S: "server.execute { runOnServer(...) }"
    S->>W: "mixin HEAD handleCommand: beforeCommand — выделение Axiom уходит в LocalSession"
    S->>S: "CommandContext.begin(command, captureOutput=true)"
    W->>J: "команда правит мир; remember(EditSession)"
    J-->>S: "mixin: Journal.tryRecord → HistoryEntry в историю Axiom, cancel записи WE"
    S->>S: "mixin CoreMcPlayer.print*: строки вывода ловятся в CommandContext.lines"
    W->>S: "mixin RETURN handleCommand: afterCommand — новое выделение WE → Axiom"
    S->>S: "takeLast() → WeResult(command, lines, journal, blocks); AsyncOutput.expect()"
    S->>K: "mc.execute { Console.add(result); future.complete(result) }"
    K-->>P: "ResultView: строки WE + метка «In Axiom history, N blocks»"
```

#### 5.3. Сценарий 2 — кисть WorldEdit как инструмент Axiom (один штрих = одна запись истории)

```mermaid
sequenceDiagram
    autonumber
    participant O as "BrushOptions (Tool Options)"
    participant T as "WeBrushTool (клиент, каждый кадр)"
    participant B as "BrushBackend"
    participant S as "Серверный поток"
    participant L as "LocalSessionMixin.forceBrush / Journal"

    O->>B: "configure('//brush sphere 5', mask)"
    B->>S: "DirectBackend.run с ServerHook: before → CAPTURING=true"
    S->>L: "команда строит кисть → forceBrush → BrushBackend.captured(BrushTool)"
    S->>B: "after → tool.setMask(parsedMask); summary обновлён"
    T->>T: "ПКМ: painting=true, dabAtCursor (троттлинг 60 мс / 3 px)"
    T->>B: "dab(BlockPos под курсором)"
    B->>S: "server.execute: stroke = createEditSession; brush.build(...); flushSession"
    Note over S: "Все dab'ы штриха идут в один EditSession"
    T->>T: "отпускание кнопки / ESC / cancelUsing"
    T->>B: "finishStroke()"
    B->>S: "endStroke: CommandContext.begin('brush …') → owner.remember(done)"
    S->>L: "mixin remember → Journal.tryRecord → одна запись в истории Axiom"
```

#### 5.4. Сценарий 3 — обмен клипбордами Axiom → WorldEdit

```mermaid
sequenceDiagram
    autonumber
    participant P as "Игрок (кнопка «В WorldEdit»)"
    participant CB as "ClipboardBridge (клиентский поток)"
    participant S as "Серверный поток"
    participant WE as "WorldEdit LocalSession"

    P->>CB: "axiomToWorldEdit()"
    CB->>CB: "Clipboard.INSTANCE: blockRegion() forEach + blockEntities().decompress()"
    CB->>S: "server.execute(task) — на сервер уходят только плоские копии Block"
    S->>WE: "BlockArrayClipboard(CuboidRegion) + setOrigin(0,0,0) + setBlock(NBT)"
    S->>WE: "session.setClipboard(new ClipboardHolder(clipboard))"
    S-->>CB: "mc.execute → future.complete(«Скопировано N блоков»)"
    CB-->>P: "сообщение в OperationsWindow"
```

---

### 6. Аудит рисков и техдолга под 26.3

#### 6.1. Проверка на API, удалённые в 26.x (Fabric API)

Grep-проверка по всему `src/`: **`FuelRegistry`, `CompostingChanceRegistry`, `FabricPotionBrewingBuilder`, `StrippableBlockRegistry`, `PayloadTypeRegistry`, `CustomPayload`, старые кодеки блоков — не найдено ни одного совпадения.** Мод никогда их не использовал (нет регистрации в реестрах и нет сети). Отдельно: `fabric.mod.json:20-25` не заявляет `fabric-api` в depends — формально это допустимо, но работоспособность привязана к тому, что Fabric API стоит в инстансе ради Axiom `[неочевидно — не проверяется в рантайме]`.

#### 6.2. Открытые риски и хрупкие места

| # | Риск | Точное место | Детали |
|---|---|---|---|
| 2 | **Хрупкие миксины во внутренности WorldEdit** | `CoreMcPlayerMixin.java:19` (`coremc.internal.CoreMcPlayer`), `LocalSessionMixin.java:23,31` (`remember`, `forceBrush`), `:36` (конструктор `new BrushTool(brush, permission)`), `PlatformCommandManagerMixin.java:25,48` (`handleCommand`), `WorldEditMixin.java:50-72` | `coremc.internal` и `forceBrush` — не публичный API WE; привязка конструктора `new BrushTool(brush, permission)` к конкретной сигнатуре. Крашить игру это больше не может (все `require=0`, классы-цели верифицируются `MixinPlugin`), но фича тихо деградирует. Пин `<7.5` в depends смягчает, но minor-обновления 7.4.x могут переехать |
| 3 | **Зависимость от семантики changeSet WE** | `Journal.java:63-130` | Код опирается на то, что `BlockOptimizedHistory` forward-итератор отдаёт только «новый» блок, а backward — только «старый», и что `pair[0] != null` для всех позиций; смена реализации changeSet в WE молча даст `WORLDEDIT`-fallback или предупреждение (`:123-130`) |
| 4 | **Чтение дерева команд Piston с клиентского потока** | `WeSchema.java:52-75` | `build(locale)` вызывается в кадре ImGui (клиентский поток), а дерево строилось на серверном потоке при инициализации платформы; синхронизации нет — корректность держится на фактической неизменяемости дерева после сборки `[неочевидно]` |
| 5 | **Память при больших свободных выделениях** | `SelectionSync.java:32` (`MAX_RASTERIZE = 16_000_000`), `AxiomShapeRegion.java:79-102` | Итератор `AxiomShapeRegion` каждый проход материализует все позиции в `LongArrayList` (~8 байт/блок) — до ~128 МБ транзиентно на выделение 16 млн блоков; растеризация WE→Axiom тоже строит `PositionSet` на все позиции |
| 6 | **Гонки на разделяемых структурах без синхронизации** | `AsyncOutput.java:13-14,36-44` (volatile `target` указывает на изменяемый `WeResult.lines`, дописываемый на клиентском потоке из серверного), `SelectionSync.java:35` (`volatile pending`), `BrushBackend.java:44-46` (поля только для серверного потока), `Singleplayer.java:11` (volatile UUID) | Осознанный дизайн «одна запись — один читатель» на `volatile`/`ThreadLocal`; корректен при текущих вызовах, но не защищён от будущего двойного вызова `expect()`/пересечения штрихов кисти |
| 9 | **Кусты `catch (Throwable)` как деградация** | `Journal.java:178-181`, `AxiomHistory.java:40-41`, `MixinPlugin.java:74-89` | Хорошо для устойчивости (и теперь видно в меню), но маскирует реальные баги: первая ошибка отключает общий undo до перезапуска игры |
| 10 | **Окно AsyncOutput 20 с** | `AsyncOutput.java:11` (`WINDOW_MS = 20_000`) | Чат-команда корректно закрывает окно (`PlatformCommandManagerMixin.java:33`), но если запущены две команды аддона из разных окон подряд, вторая перезаписывает цель первой: «поздний» вывод первой команды может быть атрибутирован второй |
| 15 | **Нет зависимости от Fabric API в манифесте** | `fabric.mod.json:20-25` | На compile-classpath Fabric API приходит с Maven (`gradle.properties:15`, `build.gradle:37`), но в depends манифеста его по-прежнему нет: на инстансе без Fabric API мод не сможет загрузиться, если Axiom этого не запросит сам `[неочевидно — фактические depends Axiom не видны из этого репозитория]` |
| 16 | **Дублирование логики «служебных NBT-ключей»** | `ClipboardBridge.java:124`, `Journal.java:143` | Одинаковый список `{"id","Id","x","y","z","Pos","keepPacked"}` в двух местах — при изменении схемы блочных энтити Axiom надо править оба |

#### 6.2.1. Закрытый техдолг (было в предыдущем аудите, устранено)

| # | Было | Как закрыто |
|---|---|---|
| 1 | Краш запуска при обновлении Axiom 6.1.x (`required:true`, `defaultRequire:1`) | `axiom_worldedit_gui.mixins.json:2,22` — `required:false`, `defaultRequire:0`; каждый `@Inject` — `require=0` (например, `MainMenuBarMixin.java:14`, `EditorUIMixin.java:14`, `ToolManagerMixin.java:14`); accessor-члены верифицируются плагином до применения (`MixinPlugin.java:109-115`); фичи деградируют через `MixinPlugin.degrade` и видны в меню (`WeMenu.java:55-56`) |
| 7 | Файловый I/O в кадре рендера (`FilesPanel.rescan()` каждые 3000 мс) | Листинг перенесён на однопоточный daemon-экзекутор `SCANNER` (`FilesPanel.java:29-33`, `:172-208`); кадр только заменяет целые `volatile`-снимки (`:40-46`), перекрытие сканов страхует `AtomicBoolean` (`:35`, `:177-179`) |
| 8 | Синхронная запись конфига из потока рендера | Запись через daemon-экзекутор `SAVER` (`GuiConfig.java:27-31`, `:72-88`), атомарный `.tmp` → move (`:77-83`), copy-on-write `openWindows` на `volatile data` (`:37`, `:122-128`) |
| 11 | Дублирование версии (`fabric.mod.json` + сборка) | Единый источник — `mod.properties:1-2` (`mod_version=0.3.0`, `minecraft_version=26.3`); `fabric.mod.json:4` — шаблон `${version}`, подставляется `processResources` (`build.gradle:79-94`) как `0.3.0+mc26.3`; тот же файл читают `build.sh` и `publish/build.gradle.kts` — сборка любым путём даёт одинаковые имя и версию jar |
| 12 | Хардкод путей сборки (JDK, инстанс, имена jar) | Сборка на Gradle wrapper 9.9.3 + Loom; пути к локальным jar — свойства `axiomJar`/`worldeditJar` в `gradle.properties:35-36` (по умолчанию `libs/`), установка — опциональная задача `installToPrism` по свойству `prismModsDir` (`build.gradle:91-105`); JDK выбирает Gradle toolchain/`options.release` (`build.gradle:73-76`) |
| 13 | Артефакты рядом с исходниками, каталог не git-репозиторий | `.gitignore:2-3,6` игнорирует `build/`, `.gradle/`, `libs/`; репозиторий инициализирован, бинарников (кроме `gradle/wrapper/gradle-wrapper.jar`) в git нет |
| 14 | Рассинхрон mixin-конфига с уровнем Java (`JAVA_21` против `--release 25`) | Закрыто: оба конфига — `JAVA_25` (`axiom_worldedit_gui.mixins.json:5`, `axiom_worldedit_gui.compat.mixins.json:5`), соответствует `options.release = 25` (`build.gradle:97`) |
| 17 | Статические ImGui-стейты окон переживают смену мира | Единый `WeWindows.resetWorldState()` при смене инстанса сервера (`WeWindows.java:41-43`, `:59-65`) сбрасывает `SelectionSync.reset()`, `ConsoleWindow.reset()` (`ConsoleWindow.java:24-26`), `FilesPanel.reset()` (`FilesPanel.java:59-69`, включая pendingLoad), `OperationsWindow.reset()` (`OperationsWindow.java:44-47`) и `ValueLists.reset()` (`ValueLists.java:33-35`) |

#### 6.3. Что осознанно сделано «правильно» под 26.3 (для контекста)

- `environment: "client"` + только client-секции миксинов — Dedicated Server гарантированно не пострадает.
- Отказ от сети в пользу прямых вызовов интегрированного сервера — легитимно для singleplayer-only аддона и убирает целый класс рисков синхронизации данных.
- `remap = false` во всех миксинах во внешние классы — корректно для деобфусцированной 26.x.
- Опциональный WorldEditCUI изолирован в `required:false` конфиге с `@Pseudo`/`require=0`.
- Все миксины — `require=0` + плагин `MixinPlugin`: сломанная интеграция деградирует подсистему с понятной причиной в меню вместо краша запуска.
- Никакого disk I/O в ImGui-кадре: листинг schematics — фоновый поток, запись конфига — фоновый поток с атомарной заменой файла.
- Закрытые jar-ы (Axiom, WorldEdit) подключаются только на compile-classpath и не бандлятся в выходной jar — GPL-3.0-совместимость.
