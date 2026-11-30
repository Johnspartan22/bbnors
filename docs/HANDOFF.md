# bbnors Handoff Document

> **Last updated:** 2026-11-30 (Script Lab, action tracking, overlays — see docs/SCRIPT_LAB.md)  
> **Repo:** github.com/Johnspartan22/bbnors (branch `main`)  
> **Java:** 21, Gradle 8.x  
> **Status:** Scripts can detect, move to, and click on entities. Core loop works end-to-end.

---

## 1. What bbnors Is

bbnors is an OSRS (Old School RuneScape) automation framework built as a learning experiment. It has three layers:

1. **Core + Engine** — platform-agnostic interaction simulation (mouse movement, keyboard, timing, pathfinding). Zero runtime dependencies.
2. **API** — the script-facing interface: entity queries, inventory/bank/equipment managers, walking, interactions. Scripts program against this layer.
3. **RuneLite Adapter** — connects the API to a live OSRS client via RuneLite (a popular open-source client). Runs as a RuneLite plugin.

Scripts written against the API work in both the simulated environment (for testing) and the live client (via the adapter).

---

## 2. Module Layout

```
bbnors/
├── bbnors-core/          Core utilities: geometry (Rect, Vec2), config, logging,
│                         random number generation, event bus, clock abstraction
├── bbnors-motion/        Mouse movement simulation: Bézier curves, velocity profiles,
│                         human-like cursor paths
├── bbnors-engine/        Interaction engine: MouseController, KeyboardController,
│                         timing profiles, operation management, RobotBackend
├── bbnors-api/           Script-facing API:
│   ├── model/            Entity interfaces (Entity, Actor, Npc, Player, GameObject,
│   │                     GroundItem, Item, Tile, Area, Widget, GameClient, MenuModel)
│   ├── game/             High-level managers (Inventory, Bank, Equipment, Walking,
│   │                     Interactions, CameraActions, Widgets, GameState)
│   ├── script/           Script lifecycle (Script, TreeScript, TaskScript,
│   │                     ScriptRunner, ScriptContext, ScriptManifest, ScriptRegistry)
│   ├── query/            EntityQuery (fluent entity filtering)
│   ├── path/             A* pathfinding (GridPathFinder, ReferencePathFinder)
│   └── sim/              Simulated game backend for testing
├── bbnors-runelite/      RuneLite adapter plugin:
│   ├── BbnorsPlugin.java         Plugin entry point, script lifecycle
│   ├── BbnorsPanel.java          Sidebar UI (script selector, start/stop)
│   ├── BbnorsConfig.java         RuneLite config panel
│   ├── RuneLiteGameClient.java   GameClient implementation (the main adapter)
│   ├── RuneLiteActor.java        Base actor adapter (NPC/Player)
│   ├── RuneLiteNpc.java          NPC wrapper
│   ├── RuneLitePlayer.java       Player wrapper
│   ├── RuneLiteGameObject.java   Scene object wrapper
│   ├── RuneLiteGroundItem.java   Ground item wrapper
│   ├── RuneLiteMenuModel.java    Menu system adapter
│   ├── RuneLiteCameraModel.java  Camera adapter
│   └── AdapterDiagnostic.java    Debug tool (logs all adapter data)
├── bbnors-examples/      Example scripts (ChickenFighter, Woodcutter, GoblinBurier)
├── bbnors-lab/           Experimental/research code
├── scripts/              Setup and build scripts (PowerShell)
├── docs/                 Documentation
├── config/               Default configuration files
└── tools/                Utility tools
```

### Dependency graph
```
bbnors-core  ←  bbnors-motion  ←  bbnors-engine  ←  bbnors-api  ←  bbnors-examples
                                                       ↑
                                                  bbnors-runelite (+ RuneLite SDK)
```

---

## 3. Key Architecture Patterns

### Thread-Safe Snapshot Pattern (Critical)

**The #1 source of bugs in this project.** RuneLite's obfuscated client asserts that many methods must be called on the client thread. Scripts run on a daemon thread. The solution:

- **`RuneLiteGameClient.snapshot()`** runs on the client thread during `onGameTick()`.
- It pre-fetches ALL client-thread-only data: inventory, equipment, bank, local player, NPCs, players, objects, ground items.
- Entity wrapper classes (`RuneLiteNpc`, `RuneLitePlayer`, etc.) **eagerly cache ALL data at construction time** in the constructor — they read the RuneLite API once and store the values in final fields.
- Entity wrappers MUST only be constructed on the client thread (inside `snapshot()`).
- Script-thread code reads from the cached volatile fields, never from live RuneLite API calls.

**What's cached in each wrapper:**

| Wrapper | Cached Fields |
|---------|--------------|
| `RuneLiteActor` (base) | tile, animation, moving, health, screenBounds |
| `RuneLiteNpc` | id, name, actions, valid |
| `RuneLitePlayer` | id, name, actions |
| `RuneLiteGameObject` | id, name, tile, actions, screenBounds |
| `RuneLiteGroundItem` | id, name, tile, screenBounds, quantity, valid |

**What's cached in `RuneLiteGameClient`:**

| Field | Type | Volatile? |
|-------|------|-----------|
| `snapshotLocalPlayer` | Player | Yes |
| `snapshotNpcs` | List\<Npc\> | Yes |
| `snapshotPlayers` | List\<Player\> | Yes |
| `snapshotObjects` | List\<GameObject\> | Yes |
| `snapshotGroundItems` | List\<GroundItem\> | Yes |
| `snapshotInventory` | List\<Item\> | Yes |
| `snapshotEquipment` | List\<Item\> | Yes |
| `snapshotBank` | List\<Item\> | Yes |

### Menu Interaction Flow

The `Interactions.click()` method handles all entity clicking:

1. Move mouse to entity's screen bounds
2. Check the hover entry (what left-click would do)
3. **Fast path:** If hover entry matches the wanted action → left-click
4. **Fallback:** Right-click → wait for menu to open → find matching entry → click the row
5. If action not found in menu → click "Cancel" to close

**Target matching:** Menu targets include combat level suffixes like `"Chicken  (level-1)"` while entity names are plain `"Chicken"`. The `MenuEntry.matches()` method uses `startsWith` (not `equalsIgnoreCase`) to handle this.

**Menu row bounds:** Computed from `client.getMenuX/Y/Width()` with 19px header + 15px per row.

### Script Runner State Machine

```
CREATED ─start→ RUNNING ⇄ PAUSED
                   │ stop / loop()<0 / onStart failure / 5 consecutive errors
                   ▼
                STOPPED | FAILED
```

- Up to 5 consecutive errors before FAILED (configurable via `ScriptSettings.MAX_CONSECUTIVE_ERRORS`)
- Error backoff delay between retries
- `onStop()` always runs (even after errors)
- On exit: cancels all input operations, releases held keys/buttons

### Entity Query Pattern

`EntityQuery<T>` is a lazy, fluent query builder. Filters are combined into a single predicate and evaluated in one pass. No intermediate lists are built. `nearest()` is a linear scan, not a sort.

### GameState Tick-Based Caching

`GameState` wraps `GameClient` and caches entity lists per game tick using `TickCached`. When the tick advances, cached lists are invalidated and re-fetched from the client's snapshot. This prevents repeated list construction within the same tick.

---

## 4. Build System

### Local development (Windows)

```powershell
# Full build + RuneLite launch:
cd C:\Users\simon\bbnors
.\scripts\setup-windows.ps1

# What the setup script does:
# 1. Checks Java 21 is installed
# 2. Runs `gradlew build` in the bbnors repo (builds 5 JARs)
# 3. Copies adapter source to C:\Users\simon\bbnors-rl-plugin
# 4. Runs `gradlew build` in the plugin project
# 5. Launches RuneLite with `gradlew run`
```

### Project structure
- Root `build.gradle` applies `java-library` to all subprojects
- Java 21 toolchain, UTF-8 encoding, `-Xlint:all -Werror`
- Tests use JUnit 4
- Zero runtime dependencies (only test dependencies: junit + hamcrest)
- `bbnors-runelite` has a separate `build.gradle` with RuneLite SDK dependencies

### The plugin project (`bbnors-rl-plugin`)

This is a separate project at `C:\Users\simon\bbnors-rl-plugin` that the setup script creates. It has:
- RuneLite plugin-hub structure
- `build.gradle.kts` that depends on RuneLite SDK + the 5 bbnors JARs
- A test launcher (`BbnorsPluginTest.java`) using `ExternalPluginManager.loadBuiltin(BbnorsPlugin.class)`
- The adapter source files are **copied** from `bbnors/bbnors-runelite/src/` into this project by the setup script

---

## 5. What's Working (as of 2026-11-29)

### Fully functional
- Script discovery via ServiceLoader
- Script lifecycle (start/stop/pause) with error handling
- Sidebar panel with script selector and start/stop buttons
- Entity detection: NPCs, Players, GameObjects, GroundItems
- Entity data: names, IDs, actions, tiles, screen bounds, animations, health
- Mouse movement to entities (human-like Bézier curves)
- Click interactions: hover fast-path (left-click) and right-click menu fallback
- Menu entry matching with combat level suffix handling
- Menu row bounds computation for accurate clicking
- Inventory queries and item interactions (use, drop, equip)
- Bank operations (open, deposit, withdraw, close)
- Equipment queries and equipping
- Walking via minimap A* pathfinding
- Camera rotation
- Widget interaction
- Collision map with directional wall flags
- Thread-safe snapshot pattern for all entity and container data
- Diagnostic tool that logs all adapter data every 10 ticks
- Jagex Account credential setup for dev launcher

### Example scripts
- **chickens** — Attacks chickens, loots feathers (TreeScript)
- **woodcutter** — Chops trees, banks logs (TaskScript)
- **goblins** — Kills goblins, picks up and buries bones (TreeScript)

---

## 6. What's NOT Working / Known Issues

### Current issues
- ~~Deprecated API warning~~ — fixed 2026-11-30: the adapter now uses `client.getMenu()`, `gameval.InterfaceID` and `gameval.InventoryID` and compiles against current RuneLite with `-Xlint:all -Werror` and no deprecation suppressions. (Note: RuneLite's own `ComponentID.BANK_DEPOSIT_INVENTORY` points at the *deposit worn items* button; the adapter finds the deposit-inventory button by its action text instead.)
- ~~Window movement~~ — fixed 2026-11-29: the `RobotBackend` origin is refreshed every tick.
- Script Lab / overlays / highlight: see `docs/SCRIPT_LAB.md` §6 for the real-client checklist (not yet run in a live client).
- **First loop iteration:** The first loop iteration after `startScript()` may encounter a null player (before the first `onGameTick` fires, ~600ms). The ScriptRunner's retry logic handles this gracefully.

### Missing OSRS API areas (not yet implemented)
- Prayer management
- Magic/spellbook
- Combat style selection
- Skill levels and XP tracking
- Chat interaction
- NPC dialogue handling
- Quest state/varbit reading
- Grand Exchange
- Special attack
- Run energy management
- Friend/clan list
- World hopping
- Login/logout handling

These can be added via the `GameClient.extension()` mechanism without changing the core interface.

---

## 7. Commit History (Recent)

| Hash | Description |
|------|-------------|
| `0de2888` | fix: remove snapshot() from startScript — runs on EDT, not client thread |
| `2ee29dd` | fix: enable click interactions — menu bounds, target matching, initial snapshot |
| `dd595df` | fix: snapshot ALL entity data on client thread to prevent AssertionError |
| `f764da5` | fix: correct long/int types and STOPPED enum in panel code |
| `048c23b` | feat: add clickable script selector sidebar panel |
| `7a60162` | fix: snapshot inventory/equipment/bank on client thread to prevent AssertionError |
| `855e3b0` | fix: catch Throwable in ScriptRunner to prevent silent thread death |
| `4f4453c` | fix: add bbnors-examples to build and classpath |
| `a4c8021` | feat: add goblin burier example script |

---

## 8. Bug Patterns to Watch For

### "must be called on client thread" AssertionError

**Cause:** Code on the script daemon thread called a RuneLite client method that asserts client thread.

**Fix pattern:** Add the data to the snapshot. If it's an entity field, cache it eagerly in the entity wrapper's constructor. If it's a client method, call it in `RuneLiteGameClient.snapshot()` and store in a volatile field.

**Common offenders:**
- `actor.getWorldLocation()`
- `actor.getConvexHull()`
- `actor.getAnimation()`
- `actor.getPoseAnimation()` / `getIdlePoseAnimation()`
- `npc.getTransformedComposition()`
- `client.getItemContainer()`
- `client.getWidget()`
- `client.getMenuEntries()`
- `itemManager.getItemComposition()` (with `-ea`)

### NullPointerException on entity data

**Cause:** Trying to access entity data before the first `snapshot()` runs (before the first game tick).

**Fix:** The ScriptRunner retries up to 5 times. Code should null-check `ctx.player()` and other entity sources. The first game tick fires within ~600ms of login.

### Menu target mismatch

**Cause:** Entity name doesn't match menu target because of combat level suffixes or color tags.

**Fix:** `MenuEntry.matches()` uses `startsWith` for target matching. `RuneLiteMenuModel.stripTags()` removes color tags from menu targets.

---

## 9. How to Continue Building

### Adding a new script
See `docs/SCRIPT_API.md` for the full guide.

### Adding a new API feature (e.g., Prayer)

1. Define the interface in `bbnors-api` (e.g., `org.bbnors.api.game.Prayer`)
2. Use `GameClient.extension()` to expose it optionally
3. Implement in `bbnors-runelite` by reading RuneLite's API (remember thread safety!)
4. If the RuneLite API asserts client thread, add the data to `snapshot()`
5. Implement in the simulated backend for testing

### Adding entity data

1. Add the method to the entity interface (e.g., `Npc`)
2. Cache the value in the RuneLite wrapper's constructor (e.g., `RuneLiteNpc`)
3. The wrapper is constructed during `snapshot()` on the client thread, so RuneLite API calls are safe there

### Key files to understand first
1. `ScriptContext.java` — the API surface scripts see
2. `Interactions.java` — how clicking works
3. `RuneLiteGameClient.java` — the adapter (read `snapshot()` carefully)
4. `ChickenFighter.java` — a complete working script
5. `EntityQuery.java` — how entity filtering works

---

## 10. Contact & Resources

- **Repo:** https://github.com/Johnspartan22/bbnors
- **RuneLite API docs:** https://static.runelite.net/api/runelite-api/
- **OSRS Wiki:** https://oldschool.runescape.wiki/
- **Build script:** `scripts/setup-windows.ps1` (run from repo root)
