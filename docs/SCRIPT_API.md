# bbnors Script API Reference

> **Audience:** LLMs and developers writing bbnors scripts.  
> **Java version:** 21  
> **Last updated:** 2026-11-29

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
org.bbnors.examples.YourNewScript
```

### Build & Run

```powershell
cd C:\Users\simon\bbnors
.\scripts\setup-windows.ps1    # builds everything and launches RuneLite
```

Then in RuneLite: wrench icon → enable "bbnors" → click the **B** sidebar icon → select your script → click Start.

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

Annotate your script class to give it metadata. The `id` is what you type in RuneLite to select it.

```java
@ScriptManifest(
    id = "my-script",           // required, unique, lowercase with hyphens
    name = "My Script",         // display name
    description = "What it does.",
    version = "1.0",
    author = "YourName",
    category = "combat"         // free-form: "combat", "skilling", "example", etc.
)
```

---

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
.where(e -> e.health() > 0)        // custom predicate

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

The interaction engine handles everything: moves mouse to entity, checks hover entry, left-clicks if it matches (fast path), otherwise right-clicks and finds the action in the context menu.

### Inventory

```java
ctx.inventory().items()             // → List<Item> all items
ctx.inventory().first("Bones")      // → Optional<Item>
ctx.inventory().contains("Bones")   // → boolean
ctx.inventory().count("Logs")       // → int (total quantity across stacks)
ctx.inventory().usedSlots()         // → int
ctx.inventory().emptySlots()        // → int
ctx.inventory().isFull()            // → boolean
ctx.inventory().isEmpty()           // → boolean
ctx.inventory().interact("Bones", "Bury")   // clicks action on item
ctx.inventory().drop("Logs")        // drops first stack
ctx.inventory().dropAll("Logs")     // drops all stacks, returns count
```

### Banking

```java
ctx.bank().isOpen()                 // → boolean
ctx.bank().open()                   // → boolean — finds & opens nearest bank
ctx.bank().items()                  // → List<Item> bank contents
ctx.bank().count("Logs")            // → int
ctx.bank().depositAll("Logs")       // → boolean
ctx.bank().depositInventory()       // → boolean — deposit all button
ctx.bank().withdraw("Bones", 1)     // → boolean — withdraw 1
ctx.bank().withdraw("Bones", Integer.MAX_VALUE)  // withdraw all
ctx.bank().close()                  // → boolean
```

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

### Walking

```java
ctx.walking().walkTo(tile)                          // walks to tile (tolerance=1, 2min timeout)
ctx.walking().walkTo(tile, 3, Duration.ofSeconds(30))  // custom tolerance & timeout
ctx.walking().step(tile)                            // single minimap click towards tile
ctx.walking().path(tile)                            // → List<Tile> A* path
```

Walking uses A* pathfinding on the collision map and clicks the minimap. It recomputes the path each step, so it handles doors, moving obstacles, and misclicks.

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

```java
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
ctx.rng().nextInt(5, 15)            // 5..14
ctx.rng().nextDouble()              // 0.0..1.0
ctx.rng().nextGaussian()            // normal distribution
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
actor.health()             // → double (0.0–1.0, or -1 if unknown)
actor.idle()               // → boolean (animation == -1 && !moving)
```

### Npc extends Actor
No additional methods.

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

// Timing profiles (for sleepProfile)
import org.bbnors.engine.timing.TimingProfiles;

// Standard Java
import java.time.Duration;
import java.util.Optional;
```

---

## Complete Example: Chicken Fighter

This is the actual `ChickenFighter.java` from the codebase — a TreeScript that attacks chickens and loots feathers.

```java
package org.bbnors.examples;

import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Npc;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.TreeScript;
import org.bbnors.engine.timing.TimingProfiles;

import java.time.Duration;
import java.util.Optional;

@ScriptManifest(id = "chickens", name = "Chicken fighter", category = "example",
        description = "Attacks wandering chickens and picks up the feathers they drop.")
public final class ChickenFighter extends TreeScript {

    private final Node root = branch("root", c -> true,
            leaf("loot", c -> feathers(c).isPresent() && !c.inventory().isFull(),
                 ChickenFighter::loot),
            leaf("fight", c -> c.player().idle()
                 && c.npcs().name("Chicken").within(8).exists(),
                 ChickenFighter::fight),
            leaf("wait", c -> {
                c.sleepProfile(TimingProfiles.ACTION_REACTION);
                return 300;
            }));

    @Override
    protected Node root() {
        return root;
    }

    private static Optional<GroundItem> feathers(ScriptContext c) {
        return c.groundItems().name("Feather").within(6).nearest();
    }

    private static int loot(ScriptContext c) {
        GroundItem f = feathers(c).orElseThrow();
        if (c.interact(f, "Take")) {
            c.waitUntil(() -> !f.valid())
             .timeout(Duration.ofSeconds(6)).await();
        }
        return 200;
    }

    private static int fight(ScriptContext c) {
        Npc chicken = c.npcs().name("Chicken").action("Attack")
            .within(8).nearest().orElse(null);
        if (chicken != null && c.interact(chicken, "Attack")) {
            c.waitUntil(() -> !chicken.valid())
             .timeout(Duration.ofSeconds(15)).await();
        }
        return 300;
    }
}
```

---

## Common Patterns

### Wait for an action to complete
```java
if (ctx.interact(npc, "Attack")) {
    ctx.waitUntil(() -> !npc.valid())       // wait until it dies
        .timeout(Duration.ofSeconds(15))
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
    ctx.bank().open();
    ctx.bank().depositAll("Logs");
    ctx.bank().close();
}
```

### Use inventory items
```java
ctx.inventory().interact("Bones", "Bury");
ctx.waitUntil(() -> ctx.player().idle())
    .timeout(Duration.ofSeconds(3)).await();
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
3. **Entity data is snapshot-based.** Entity objects are created on the game's client thread and cached. The data in them is from the last game tick, not live.
4. **`ctx.interact()` handles everything.** You don't need to manage mouse movement, right-clicking, or menu selection. Just call `interact(entity, "Action")`.
5. **Scripts run on a daemon thread.** The ScriptRunner handles errors (up to 5 consecutive before FAILED state) and pause/stop.
6. **Register every script in the ServiceLoader file.** If your script doesn't show up, check that its fully qualified class name is in `META-INF/services/org.bbnors.api.script.Script`.
