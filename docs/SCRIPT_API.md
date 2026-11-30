# bbnors Script API Reference

> **Audience:** LLMs and developers writing bbnors scripts.  
> **Java version:** 21  
> **Last updated:** 2026-11-29 (rev 2: live valid(), idleTicks, banking amounts, web walking, manifest fields)  
> **Framework author:** notkashez  
> **Live editing:** write and run scripts without rebuilding in the Script Lab — see `SCRIPT_LAB.md`.

---

## Quick Start

A bbnors script is a Java class that implements `org.bbnors.api.script.Script` (or extends one of its abstract helpers). Scripts are discovered at runtime via Java's `ServiceLoader` mechanism.

### Where Scripts Live

Scripts go in the `bbnors-examples` module:

```
bbnors/bbnors-examples/
├── src/main/java/org/bbnors/examples/   ← your script classes
├── src/main/resources/META-INF/services/
│   └── org.bbnors.api.script.Script     ← register class names here
└── build.gradle
```

**To add a new script:**

1. Create your class in `bbnors-examples/src/main/java/org/bbnors/examples/`
2. Add the fully qualified class name to `src/main/resources/META-INF/services/org.bbnors.api.script.Script`
3. Rebuild with `.\scripts\setup-windows.ps1`

The ServiceLoader file is a plain text file with one class name per line:
```
org.bbnors.examples.Woodcutter
org.bbnors.examples.ChickenFighter
org.bbnors.examples.GoblinBurier
org.bbnors.examples.WebRecorder
org.bbnors.examples.YourNewScript
```

### Build & Run

```powershell
cd C:\Users\simon\bbnors
.\scripts\setup-windows.ps1    # builds everything and launches RuneLite
```

Then in RuneLite: wrench icon → enable "bbnors" → click the **B** sidebar icon → select your script in the list (search box and category filter at the top) → **Start** (or double-click). **Pause/Resume** and **Stop** control the running script; the status box shows state, runtime, loops, errors and the script's status line. Selecting a different script while one runs turns Start into **Switch**.

---

## Script Types

There are three ways to write a script. All share the same `ScriptContext` API.

### 1. Raw Script (interface)

The simplest form. Implement `loop()` which runs repeatedly.

```java
package org.bbnors.examples;

import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;

@ScriptManifest(id = "my-script", name = "My Script", 
                description = "Does something useful.")
public final class MyScript implements Script {

    @Override
    public void onStart(ScriptContext ctx) {
        ctx.log().info("Script started at " + ctx.player().tile());
    }

    @Override
    public int loop(ScriptContext ctx) {
        // Your logic here.
        // Return delay in ms before next loop call.
        // Return negative to stop the script.
        return 600;
    }

    @Override
    public void onStop(ScriptContext ctx) {
        ctx.log().info("Script stopped.");
    }
}
```

**Lifecycle:** `onStart()` → `loop()` repeated → `onStop()` (always runs, even after errors).

The return value of `loop()` is the delay in milliseconds before the next call. Return a negative value to stop the script.

### 2. TreeScript (decision tree)

Best for reactive scripts. Define a tree of conditions and actions. Each loop, the tree is walked from root to the first matching leaf.

```java
package org.bbnors.examples;

import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.TreeScript;

@ScriptManifest(id = "my-fighter", name = "My Fighter",
                description = "Fights things and loots drops.")
public final class MyFighter extends TreeScript {

    private final Node root = branch("root", c -> true,
        leaf("loot",  c -> hasLoot(c),                        MyFighter::loot),
        leaf("fight", c -> c.player().idle() && hasTarget(c), MyFighter::fight),
        leaf("wait",  c -> { c.sleep(300); return 300; })
    );

    @Override
    protected Node root() {
        return root;
    }

    // ... helper methods
}
```

**Key concepts:**
- `branch(name, condition, children...)` — inner node, descends into children when condition is true
- `leaf(name, condition, action)` — action node, executes when condition is true
- `leaf(name, action)` — always-accepting leaf (use as a fallback)
- The tree walks top-to-bottom: **order matters** (put priority actions first)
- Actions return `int` (delay in ms before next loop)

### 3. TaskScript (priority tasks)

Best for multi-phase scripts (e.g., chop → bank → chop). Each task has a priority and an `accept` condition.

```java
package org.bbnors.examples;

import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.TaskScript;

@ScriptManifest(id = "my-chopper", name = "My Chopper",
                description = "Chops trees and banks logs.")
public final class MyChopper extends TaskScript {

    public MyChopper() {
        add(new BankTask(), new ChopTask());
    }

    private final class BankTask implements Task {
        public String name() { return "bank"; }
        public int priority() { return 10; }  // higher = checked first

        public boolean accept(ScriptContext c) {
            return c.inventory().isFull();
        }

        public int execute(ScriptContext c) {
            c.bank().open();
            c.bank().depositAll("Logs");
            c.bank().close();
            return 100;
        }
    }

    private static final class ChopTask implements Task {
        public String name() { return "chop"; }

        public boolean accept(ScriptContext c) {
            return !c.inventory().isFull() && c.player().idle();
        }

        public int execute(ScriptContext c) {
            c.objects().name("Tree").action("Chop down").nearest()
                .ifPresent(tree -> c.interact(tree, "Chop down"));
            return 100;
        }
    }
}
```

---

## The @ScriptManifest Annotation

Everything here is shown in the sidebar panel.

```java
import org.bbnors.api.script.ScriptManifest.Category;

@ScriptManifest(
    id = "my-script",                 // required, unique, [a-z0-9-]
    name = "My Script",               // display name
    version = "1.0",
    author = "notkashez",             // shown as "by notkashez"
    category = Category.SKILLING,     // COMBAT, SKILLING, MONEY, QUEST, UTILITY, EXAMPLE, OTHER (or any string)
    description = "What it does.",
    requirements = {"An axe", "Woodcutting 15"},   // checklist in the panel
    startLocation = "Draynor willows",
    tags = {"woodcutting", "f2p"},    // matched by the panel's search box
    members = false,                  // shows F2P / members
    enabled = true                    // false = hidden from the panel (still startable by id in config)
)
```

Override `status()` in your script (or call `ctx.status("Banking")`) to show a live status line in the panel.

## ScriptContext — The Main API Object

Every script callback receives a `ScriptContext ctx`. This is your gateway to everything.

### Entity Queries

```java
ctx.player()                        // → Player (the local player)
ctx.npcs()                          // → EntityQuery<Npc>
ctx.objects()                       // → EntityQuery<GameObject>
ctx.players()                       // → EntityQuery<Player>
ctx.groundItems()                   // → EntityQuery<GroundItem>
```

### EntityQuery — Fluent Filtering

All entity queries support chaining. No intermediate lists are built until a terminal method runs.

```java
// Filter methods (chainable)
.name("Chicken")                    // exact name match (case-insensitive)
.name("Chicken", "Cow")            // match any of these names
.nameContains("chi")               // substring match
.id(1234)                          // match by game ID
.id(1234, 5678)                    // match any of these IDs
.action("Attack")                  // has this right-click action
.within(8)                         // within N tiles of local player (Chebyshev distance)
.onScreen()                        // currently visible on screen
.where(n -> !n.dead())             // custom predicate

// Terminal methods
.nearest()                         // → Optional<T> closest to player
.first()                           // → Optional<T> first match
.list()                            // → List<T> all matches
.sorted()                          // → List<T> sorted by distance
.count()                           // → int number of matches
.exists()                          // → boolean any match exists?
```

**Example:**
```java
Optional<Npc> chicken = ctx.npcs()
    .name("Chicken")
    .action("Attack")
    .within(8)
    .nearest();
```

### Interacting with Entities

```java
ctx.interact(entity, "Attack")      // → boolean (success)
ctx.interact(entity, "Chop down")
ctx.interact(entity, "Take")
ctx.interact(entity, "Bank")
```

The interaction engine handles everything: turns the camera if the entity is off screen, moves the mouse to a point *inside* the entity's model (follows it if it moves), checks the hover entry, left-clicks if it matches (fast path), otherwise right-clicks and picks the action from the menu. It retries once if the action wasn't found.

**Entity objects are per-tick snapshots** — `npc.tile()`, `npc.animation()` etc. never change on the object you hold. `valid()` is the exception: it is **live** (false as soon as an NPC dies, a ground item is picked up, a tree becomes a stump, a door is opened). To re-read a held entity: `ctx.client().refresh(npc)`.

### Inventory

```java
ctx.inventory().items()                      // → List<Item>
ctx.inventory().first("Bones")               // → Optional<Item>   (also first(id), first(predicate))
ctx.inventory().all("Logs", "Oak logs")      // → List<Item> every matching stack
ctx.inventory().contains("Bones")            // also contains(id), containsAll(...), containsAny(...)
ctx.inventory().onlyContains("Bronze axe", "Logs")
ctx.inventory().count("Logs")                // total quantity across stacks (also count(id))
ctx.inventory().usedSlots() / emptySlots() / isFull() / isEmpty()

ctx.inventory().interact("Bones", "Bury")                              // click only
ctx.inventory().interactAndWait("Bones", "Bury", Duration.ofSeconds(3)) // click + wait until the inventory changes
ctx.inventory().use("Tinderbox", "Logs")                               // item on item
ctx.inventory().useOn("Bones", altar)                                  // item on a world entity
ctx.inventory().drop("Logs")
ctx.inventory().dropAll("Logs", "Oak logs")      // clicks each slot once, then waits (returns clicks)
ctx.inventory().dropAllExcept("Bronze axe")
```

The inventory is the snapshot from the last game tick: right after a click the item is still listed. Use the `...AndWait` variants or `waitForChange(before, timeout)` before the next action on the same item.

### Banking

```java
ctx.bank().isOpen()
ctx.bank().open()                       // nearest *loaded* booth/chest/banker (walks closer if needed)
ctx.bank().openNearest()                // also walks to the nearest bank on the web if none is loaded
ctx.bank().open(Places.DRAYNOR_BANK)    // walk to a specific bank and open it
ctx.bank().items() / first(name) / contains(name) / count(name)

ctx.bank().deposit("Logs", 5)           // 1, 5, 10, any number (Deposit-X, types it), or Bank.ALL
ctx.bank().depositAll("Logs")
ctx.bank().depositInventory()           // the deposit-inventory button
ctx.bank().depositAllExcept("Bronze axe", "Rune axe")

ctx.bank().withdraw("Lobster", 10)      // 1, 5, 10, any number, Bank.ALL, Bank.ALL_BUT_ONE
ctx.bank().close()                      // close button, falls back to Esc
```

Every call waits until the game confirms it (item count changes / interface opens) and returns whether it worked. Items scrolled out of view are scrolled to. Keep the bank on the **"View all items"** tab — items in other tabs can't be found by slot.

### Equipment

```java
ctx.equipment().items()             // → List<Item>
ctx.equipment().isEquipped("Bronze sword")  // → boolean
ctx.equipment().equip("Bronze sword")       // → boolean — equips from inventory
ctx.equipment().inSlot(Equipment.WEAPON)    // → Optional<Item>

// Slot constants:
Equipment.HEAD, Equipment.CAPE, Equipment.NECK, Equipment.WEAPON,
Equipment.BODY, Equipment.SHIELD, Equipment.LEGS, Equipment.HANDS,
Equipment.FEET, Equipment.RING, Equipment.AMMO
```

### Walking (local + web)

```java
ctx.walking().walkTo(Places.VARROCK_WEST_BANK)              // anywhere on the web → there
ctx.walking().walkTo(tile)                                  // tolerance 1, 4 min timeout
ctx.walking().walkTo(tile, 3, Duration.ofSeconds(30))
ctx.walking().walkTo(Area.around(tile, 4))
ctx.walking().reachable(tile)                               // local A* path exists right now?
ctx.walking().path(tile)                                    // → List<Tile> local A* path
ctx.walking().step(tile)                                    // one minimap click
ctx.walking().openDoorTowards(tile)                         // open the door/gate in the way
ctx.walking().setAutoRun(false)                             // run is toggled on automatically by default

ctx.web().nearestBank()                                     // → Optional<Place>
ctx.web().route(tile)                                       // planned web route (debug)
```

**Local vs web:** the client only loads ~104×104 tiles around you. If the destination is loaded and reachable, `walkTo` uses local A* (minimap clicks, recomputed each step, opens doors when stuck). Otherwise it uses the **web walker**: a graph of road waypoints (`bbnors-api/src/main/resources/org/bbnors/api/web/f2p.web`) covering Lumbridge (incl. the upstairs bank via the staircase), Draynor, Port Sarim, Rimmington, Falador, Barbarian Village, Edgeville, the GE and Varrock. It walks leg by leg to the furthest loaded web node, uses stairs on the way, and finishes with a local walk.

**Places** (`org.bbnors.api.web.Places`): `LUMBRIDGE_BANK, DRAYNOR_BANK, VARROCK_WEST_BANK, VARROCK_EAST_BANK, GRAND_EXCHANGE, EDGEVILLE_BANK, FALADOR_EAST_BANK, FALADOR_WEST_BANK, LUMBRIDGE, DRAYNOR_VILLAGE, VARROCK_SQUARE, BARBARIAN_VILLAGE, EDGEVILLE, FALADOR_PARK, PORT_SARIM, RIMMINGTON, LUMBRIDGE_CHICKENS, LUMBRIDGE_GOBLINS, LUMBRIDGE_TREES, DRAYNOR_WILLOWS, VARROCK_WEST_TREES` (Al Kharid is listed but not on the web: toll gate).

**Adding roads:** start the **Web recorder** script, walk the road yourself, stop it, paste the printed `road ...` line into `f2p.web`, rebuild. Its coordinates are approximate starter data — fix any leg that misbehaves this way.

### Camera

```java
ctx.camera().turnTo(tile)           // rotates camera to face a tile
```

### Widgets

```java
ctx.widgets().get(group, child)             // → Optional<Widget>
ctx.widgets().isVisible(group, child)       // → boolean
ctx.widgets().interact(group, child, "action")  // → boolean
```

### Waiting and Sleeping

**Never use `Thread.sleep()`** — always use the context methods, which respect pause/stop.

**"Is my character done?"** OSRS animations drop back to -1 between combat swings and between chop/mine cycles, so a single `player().idle()` is true all the time mid-action. Use the debounced counter instead:

```java
ctx.idleTicks()                              // consecutive game ticks idle (0 = busy right now)
ctx.waitUntilIdle(3, Duration.ofSeconds(30)) // block until idle for 3 ticks (1.8 s)
ctx.player().animating()                     // animation != -1 (DreamBot's isAnimating)
ctx.player().interacting()                   // targeting something (attacking, talking)
ctx.player().inCombat()                      // interacting or health bar visible

ctx.sleep(1000)                             // sleep 1 second

ctx.waitUntil(() -> ctx.player().idle())    // conditional wait
    .timeout(Duration.ofSeconds(5))         // max wait time
    .poll(Duration.ofMillis(100))           // check interval (default)
    .stableFor(2)                           // condition must be true for N consecutive checks
    .resetWhile(() -> ctx.player().moving()) // reset timeout while this is true
    .await()                                // blocks until condition or timeout
    .test()                                 // → boolean (true = condition met)

ctx.sleepProfile("action_reaction")         // sleep using a named timing profile
```

### Action tracking (what the framework is doing)

Every API action is recorded by `ctx.actions()` (an `ActionTracker`). This drives the Script Lab's API log, the status and action-queue overlays and the target outline. See `docs/SCRIPT_LAB.md`.

```java
ctx.actions().target(npc)                     // outline this entity while the current step runs
ActionTracker.Action s = ctx.actions().enqueue("bank", "Deposit logs");   // planned (QUEUED)
ctx.actions().run(s, () -> ctx.bank().depositAll("Logs"), true);         // EXECUTING -> COMPLETED/FAILED
ctx.actions().history()                       // List<ActionView>: method, params, result, verified, error, ms
ctx.actions().snapshot()                      // active / queued / recent + target + destination
```

`COMPLETED` + `verified()` means the game state confirmed the effect. A plain click is `COMPLETED` but not verified. API methods returning `false` are `FAILED` with a reason (e.g. `bank has no Lobster`).

### Logging

```java
ctx.log().info("Found " + count + " chickens");
ctx.log().debug(() -> "Expensive debug message: " + computeSomething());
ctx.log().warn("No targets found");
ctx.log().error("Something went wrong", exception);
```

### Random Numbers

```java
ctx.rng().nextInt(100)              // 0..99
5 + ctx.rng().nextInt(10)           // 5..14
ctx.rng().uniform(0.5, 1.5)         // double in [0.5, 1.5)
ctx.rng().nextDouble()              // 0.0..1.0
ctx.rng().gaussian(600, 80)         // normal distribution
ctx.rng().chance(0.1)               // true 10% of the time
```

### Game State

```java
ctx.game().playerTile()             // → Tile (shortcut)
ctx.client().loggedIn()             // → boolean
ctx.client().tick()                 // → int (game tick counter)
ctx.client().collision()            // → CollisionMap (for pathfinding)
```

---

## Model Types

### Entity (interface)
Base type for anything in the game world.
```java
entity.id()                // → int (game ID)
entity.name()              // → String
entity.tile()              // → Tile (world position)
entity.actions()           // → List<String> (right-click actions)
entity.screenBounds()      // → Rect or null (clickable screen area)
entity.valid()             // → boolean (still exists in game)
entity.hasAction("Attack") // → boolean
entity.onScreen()          // → boolean
```

### Actor extends Entity
Moving character (Player or NPC). Adds:
```java
actor.animation()          // → int (-1 = idle)
actor.moving()             // → boolean
actor.health()             // → double (0.0–1.0, or -1 if no health bar showing)
actor.idle()               // → boolean (animation == -1 && !moving) — this tick only, see idleTicks()
actor.animating()          // → boolean (animation != -1)
actor.interacting()        // → boolean (has a target)
actor.interactingName()    // → String or null
actor.inCombat()           // → boolean
```

### Npc extends Actor
```java
npc.index()                // → int, unique while the NPC exists
npc.dead()                 // → boolean (dying / health bar empty)
npc.interactingWithMe()    // → boolean (attacking the local player)
```

### Player extends Actor
No additional methods.

### GameObject extends Entity
Static scene objects (trees, rocks, doors, banks). No additional methods.

### GroundItem extends Entity
Items on the ground. Adds:
```java
groundItem.quantity()      // → int
```

### Item (record)
An item in a container (inventory, bank, equipment).
```java
item.id()                  // → int
item.name()                // → String
item.quantity()            // → int
item.slot()                // → int (container slot index)
item.actions()             // → List<String>
item.hasAction("Drop")     // → boolean
```

### Tile (record)
World coordinate.
```java
new Tile(3200, 3200)              // x, y (plane defaults to 0)
new Tile(3200, 3200, 1)           // x, y, plane
tile.x(), tile.y(), tile.plane()
tile.distance(other)              // → double (Euclidean)
tile.steps(other)                 // → int (Chebyshev / 8-directional steps)
tile.translate(dx, dy)            // → new Tile
```

### Area (record)
Rectangular tile region.
```java
new Area(minX, minY, maxX, maxY, plane)
Area.around(centerTile, radius)
area.contains(tile)               // → boolean
area.center()                     // → Tile
```

---

## Imports Cheat Sheet

```java
// Script framework
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.TreeScript;        // for decision-tree scripts
import org.bbnors.api.script.TaskScript;        // for priority-task scripts

// Entity types
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Tile;
import org.bbnors.api.model.Area;
import org.bbnors.api.model.Entity;

// Game helpers
import org.bbnors.api.game.Equipment;           // for slot constants
import org.bbnors.api.game.Bank;                // Bank.ALL, Bank.ALL_BUT_ONE
import org.bbnors.api.web.Places;               // named destinations
import org.bbnors.api.web.Place;
import org.bbnors.api.script.ScriptManifest.Category;

// Timing profiles (for sleepProfile)
import org.bbnors.engine.timing.TimingProfiles;

// Standard Java
import java.time.Duration;
import java.util.Optional;
```

---

## Complete Examples

See `bbnors-examples/src/main/java/org/bbnors/examples/`:

- **ChickenFighter** (TreeScript) — target selection that skips chickens fighting someone else, waits for the kill with live `valid()` + `idleTicks()`, loots feathers, walks to `Places.LUMBRIDGE_CHICKENS` if none are around.
- **GoblinBurier** (TreeScript) — same fight logic, `interactAndWait("Bones", "Bury", ...)`.
- **Woodcutter** (TaskScript) — chop until the tree turns into a stump, `bank().openNearest()`, `depositAllExcept(axes)`, walk back home.
- **WebRecorder** (raw Script) — records web roads while you walk.

## Common Patterns

### Wait for an action to complete
```java
if (ctx.interact(npc, "Attack")) {
    // valid() is live: true until the NPC dies. Also stop waiting if we quit fighting.
    ctx.waitUntil(() -> !npc.valid() || (!ctx.player().interacting() && ctx.idleTicks() >= 4))
        .timeout(Duration.ofSeconds(30))
        .await();
}
```

### Wait for animation to start
```java
if (ctx.interact(tree, "Chop down")) {
    ctx.waitUntil(() -> ctx.player().animation() != -1)
        .timeout(Duration.ofSeconds(4))
        .resetWhile(() -> ctx.player().moving())  // reset if walking to tree
        .await();
}
```

### Walk to something before interacting
```java
Optional<GameObject> tree = ctx.objects().name("Tree").action("Chop down").nearest();
if (tree.isPresent()) {
    if (!tree.get().onScreen() && ctx.player().tile().distance(tree.get().tile()) > 6) {
        ctx.walking().walkTo(tree.get().tile(), 4, Duration.ofSeconds(30));
    }
    ctx.interact(tree.get(), "Chop down");
}
```

### Bank cycle
```java
if (ctx.inventory().isFull()) {
    if (ctx.bank().openNearest()) {          // walks to the nearest bank if needed
        ctx.bank().depositAllExcept("Bronze axe");
        ctx.bank().close();
    }
}
```

### Use inventory items
```java
// Waits until the bones have actually left the inventory (idle() would be true immediately).
ctx.inventory().interactAndWait("Bones", "Bury", Duration.ofSeconds(3));
```

### Check if in an area
```java
Area lumbridgeChickens = new Area(3225, 3287, 3238, 3300, 0);
if (lumbridgeChickens.contains(ctx.player().tile())) {
    // we're at the chicken pen
}
```

---

## Important Rules

1. **Never use `Thread.sleep()`** — use `ctx.sleep()` or `ctx.waitUntil()`.
2. **Return values from `loop()`/`execute()` are delays in ms.** Return negative to stop.
3. **Entity data is snapshot-based.** Entity objects are created on the game's client thread and cached. The data in them is from the last game tick, not live — except `valid()`, which is live. Use `ctx.client().refresh(entity)` to get the newest snapshot of something you're holding.
4. **`ctx.interact()` handles everything.** You don't need to manage mouse movement, right-clicking, or menu selection. Just call `interact(entity, "Action")`.
5. **Scripts run on a daemon thread.** The ScriptRunner handles errors (up to 5 consecutive before FAILED state) and pause/stop.
6. **Don't trust a single `idle()`** to mean "finished" — use `ctx.idleTicks()` / `ctx.waitUntilIdle(...)`.
7. **Register every script in the ServiceLoader file.** If your script doesn't show up, check that its fully qualified class name is in `META-INF/services/org.bbnors.api.script.Script`.
