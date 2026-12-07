# bbnors Script API Reference

> **Audience:** LLMs and developers writing bbnors scripts.  
> **Java version:** 21  
> **Last updated:** 2026-12-06 (rev 3: Phase 2a–4.2 APIs: action results, item selection and use-on,
> stats, chat, interfaces, dialogue, production, NPC services, conditions, timers, examine)  
> **Framework author:** notkashez  
> **Live editing:** write and run scripts without rebuilding in the Script Lab — see `SCRIPT_LAB.md`.

> ⚠️ **Live-client status:** everything added in rev 3 is tested against the simulator and the
> RuneLite API classes, **not yet in the live game**. If a call behaves differently in game,
> that is a bug to report: see the live checklist in `TESTING.md`.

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

| Area | Call | Section |
|---|---|---|
| world entities | `ctx.npcs()`, `objects()`, `players()`, `groundItems()`, `player()` | Entity Queries |
| clicking things | `ctx.interact(entity, "Action")` | Interacting |
| inventory / bank / equipment | `ctx.inventory()`, `bank()`, `equipment()` | Inventory, Banking |
| using items on things | `ctx.inventory().useOnItem/useOnNpc/useOnObject` | Item Selection and Use-On |
| skills, HP, prayer, run | `ctx.stats()` | Stats |
| chat history | `ctx.chat()` | Chat |
| any interface | `ctx.interfaces()` | Interfaces and Widget Trees |
| NPC dialogue | `ctx.dialogue()` | Dialogue |
| Make-X, tanner, smithing | `ctx.production()` | Production |
| NPC services (tanner, exchanges, shops) | `ctx.services()` | NPC Service Flows |
| waiting on game state | `ctx.conditions()`, `ctx.waitFor(...)`, `ctx.waitUntil(...)` | Conditions, Waiting |
| timers | `ctx.timers()` | Timers |
| walking | `ctx.walking()`, `ctx.web()` | Walking |

### Reading action results (`ActionResult`)

Newer API methods (rev 3) return an `ActionResult` instead of a `boolean`, so you can tell
**"I clicked it"** apart from **"the game confirmed it worked"**:

| Status | `attempted()` | `accepted()` | `verified()` | Meaning |
|---|---|---|---|---|
| `NOT_ATTEMPTED` | ✗ | ✗ | ✗ | nothing was clicked (item missing, NPC not found...) |
| `REJECTED` | ✓ | ✗ | ✗ | the click didn't go through (menu entry not found, mis-click) |
| `ACCEPTED` | ✓ | ✓ | ✗ | clicked, and the game answered, but **nothing proved the result** (e.g. only a message or an animation) |
| `NOT_VERIFIED` | ✓ | ✓ | ✗ | clicked, but the game refused ("Nothing interesting happens.") or did nothing |
| `VERIFIED` | ✓ | ✓ | ✓ | the game state confirms it: the items changed, or the expected interface opened |

```java
ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
if (r.verified()) {
    // proven: e.g. the Make-X menu opened
} else {
    ctx.log().warn("use failed: " + r);   // toString() shows status, reason and detail
}
r.status();   // the enum above
r.reason();   // why it is not VERIFIED ("" when it is)
r.detail();   // what was observed ("interface opened [270]", the examine text, ...)
```

`success()` is the same as `verified()`. **Only `VERIFIED` is proof.** Treat `ACCEPTED` as
"probably happened, check before relying on it", and don't blindly retry a `NOT_VERIFIED` that
says the player was *still walking* (the use may still happen).

**`ClientUnavailableException`** (`org.bbnors.api.model`): if the RuneLite client thread doesn't
answer a read (frozen, loading, minimised, shutting down), API calls throw this instead of
returning a made-up `false`/empty answer. It's unchecked; the action is recorded as failed. If you
want to ride out short freezes, catch it and back off:

```java
try {
    ctx.inventory().select("Knife");
} catch (ClientUnavailableException e) {
    ctx.log().warn("client not answering (" + e.kind() + "): " + e.getMessage());
    return 2000;   // try again in 2 s
}
```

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

### Item Selection and Use-On

```java
ctx.inventory().select("Knife")                     // → ActionResult, VERIFIED when the item is selected
ctx.inventory().deselect()                          // clicks the selected item again
ctx.inventory().selected()                          // → Optional<Item>
ctx.inventory().hasSelection() / isSelected("Knife")

ctx.inventory().useOnItem("Knife", "Logs")          // → ActionResult (also by id, or Item objects)
ctx.inventory().useOnNpc("Oak logs", phials)        // noted or unnoted, first match
ctx.inventory().useOnNpc("Oak logs", true, phials)  // true = the noted stack specifically
ctx.inventory().useOnObject("Copper ore", furnace)
ctx.inventory().useOn(itemId, entity)               // any entity, by item id
```

How a use-on is judged:

- **VERIFIED** only on proof: the two items' slots or counts changed, or an interface opened
  (Make-X, a dialogue...). The level-up box never counts.
- **ACCEPTED** if the game answered but didn't prove anything: a message naming the items, or
  an animation (while you're not being hit).
- **NOT_VERIFIED** on a refusal ("Nothing interesting happens.", "You can't...") or no reaction.
  The reason lists any unrelated evidence that was ignored (other messages, other slots).
- Walking to the target extends the wait (up to a cap).
- A leftover selection is cleared afterwards.

⚠️ Don't start a second use-on with the **same items** while the first is unresolved: a late
answer to the first can be counted for the second.

The older `use("Tinderbox", "Logs")` / `useOn("Bones", altar)` still exist and return `boolean`
(click only, no verification).

**Noted items:**

```java
ctx.inventory().firstNoted("Oak logs") / firstUnnoted("Oak logs")   // → Optional<Item>
ctx.inventory().countNoted("Oak logs") / countUnnoted("Oak logs")
item.noted() / item.stackable()
```

**Examine:**

```java
ActionResult r = ctx.inventory().examine("Logs");   // VERIFIED, detail = the examine text
Optional<String> text = ctx.inventory().examineText("Logs");
```

Examine picks the game's actual examine answer, not just the first chat line, so a ring
shattering at the same moment won't be returned as the text.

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

### Deposit boxes

Deposit only (no withdrawing, no bank PIN). Same style as the bank:

```java
ctx.depositBox().isOpen()
ctx.depositBox().open()                                   // nearest *loaded* box (walks up to it)
ctx.depositBox().open(Places.PORT_SARIM_DEPOSIT_BOX)      // walk there (web walker), then open
ctx.depositBox().deposit("Iron ore", 5)                   // 1, 5, 10 or Bank.ALL only
ctx.depositBox().depositAll("Iron ore")
ctx.depositBox().depositAllExcept("Rune pickaxe")
ctx.depositBox().depositInventory()                       // the "Deposit inventory" button
ctx.depositBox().close()                                  // close button, falls back to Esc
```

It works on the deposit box window's components (`KnownInterface.DEPOSIT_BOX`, found by item and
option), so it follows the window in any client layout.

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

### Stats

```java
ctx.stats().known()                     // false until the first game tick has been read
ctx.stats().base(Skill.MINING)          // real level from XP
ctx.stats().current(Skill.ATTACK)       // with boosts/drains (= boosted())
ctx.stats().boost(Skill.STRENGTH)       // current - base (negative when drained)
ctx.stats().isBoosted(s) / isDrained(s)
ctx.stats().xp(Skill.WOODCUTTING)
ctx.stats().hasLevel(Skill.SMITHING, 15)
ctx.stats().combatLevel()

ctx.stats().hp() / maxHp() / hpPercent() / hpMissing()
ctx.stats().prayer() / maxPrayer() / prayerPercent()
ctx.stats().runEnergy() / runEnabled() / staminaActive()
ctx.stats().specialPercent() / weight() / world()
ctx.stats().poisoned() / venomed() / poisonedOrVenomed() / poisonImmune() / venomImmune()
```

`Skill` (`org.bbnors.api.model.Skill`) has every skill, including `SAILING`.

### Chat

```java
long mark = ctx.chat().mark();                           // remember "now"
// ... do something ...
ctx.chat().since(mark)                                   // → List<ChatMessage> newer than the mark
ctx.chat().gameSince(mark, "you get some", "you mine")   // a GAME message containing any of these?
ctx.chat().firstGameSince(mark, "you need")              // → Optional<ChatMessage>
ctx.chat().lastGame()                                    // newest server message
ctx.chat().lastMatching(Pattern.compile("You have \\d+ charges"))
ctx.chat().messages()                                    // the last ~100, oldest first
```

`ChatMessage`: `text()`, `type()` (`GAME`, `PUBLIC`, `PRIVATE`, `CLAN`, `TRADE`, `OTHER`), `sender()`,
`tick()`, `seq()`, `contains("text")`. Only `GAME` messages come from the server. Player chat,
broadcasts and the login welcome message are never `GAME`.

### Conditions and WaitResult

Named, reusable wait conditions. The name shows up in timeout reasons, so failures explain
themselves.

```java
WaitResult w = ctx.waitFor(ctx.conditions().xpGained(Skill.MINING), Duration.ofSeconds(6));
if (w.met()) { ... } else { ctx.log().warn(w.reason()); }   // e.g. "timed out after 6000 ms waiting for: 1+ xp gained in Mining"

// combine
Condition done = ctx.conditions().itemProduced("Copper ore", 1)
        .or(ctx.conditions().idleFor(3))
        .or(ctx.conditions().chatContains("no ore"));
ctx.waitFor(done, Duration.ofSeconds(20));

// your own
Condition rockGone = Condition.of("rock depleted", () -> !rock.valid());
```

Built in (`ctx.conditions().…`):

| Group | Conditions |
|---|---|
| stats | `xpGained(skill)`, `xpGained(skill, amount)`, `hpChanged()`, `hpAtMostPercent(p)`, `statsChanged()`, `boostedLevel(skill, test, desc)` |
| player | `idle()`, `idleFor(ticks)`, `animating()`, `moving()`, `at(tile)` |
| inventory | `inventoryChanged()`, `inventoryCountChanged(name)`, `inventoryCount(name, test, desc)`, `itemProduced(name, amount)`, `itemPresent(name)`, `itemGone(name)` |
| interfaces | `interfaceOpen(group or KnownInterface)`, `interfaceClosed(...)`, `dialogueOpen()`, `dialogueClosed()`, `dialogueAdvanced()`, `dialogueOptionsShown()` |
| world | `objectGone(object)`, `gone(entity)`, `npcNearby(name, radius)`, `npcValid(npc)` |
| other | `chatContains(fragments...)`, `ticksPassed(n)` |

`WaitResult`: `met()`, `timedOut()`, `elapsedMs()`, `description()`, `reason()`.

### Timers

```java
ctx.timers().start("break", Duration.ofMinutes(45));
ctx.timers().startTicks("respawn", 50);          // game ticks (600 ms each)
ctx.timers().expired("break")                    // → boolean
ctx.timers().remaining("break")                  // → Duration
ctx.timers().remainingTicks("respawn")
ctx.timers().elapsed("break")
ctx.timers().reset("break") / stop("break") / remove("break")
```

### Interfaces and Widget Trees

Works with any interface, not only the known ones.

```java
ctx.interfaces().open()                              // → Set<Integer> open group ids
ctx.interfaces().isOpen(KnownInterface.BANK)         // or isOpen(groupId)
ctx.interfaces().waitOpen(KnownInterface.SHOP, Duration.ofSeconds(3))   // → WaitResult
ctx.interfaces().waitClosed(groupId, Duration.ofSeconds(3))

// find widgets
Optional<WidgetNode> w = ctx.interfaces().query(KnownInterface.SHOP)
        .name("Bronze pickaxe").action("Buy 1").visible().first();
ctx.interfaces().queryOpen().textContains("Click here to continue").first();

// click them (moves the mouse, checks the action, uses the menu if needed)
ActionResult r = ctx.interfaces().click(w.get(), "Buy 1");
ctx.interfaces().clickAndWait(w.get(), "Buy 1", ctx.conditions().itemPresent("Bronze pickaxe"), Duration.ofSeconds(3));
```

`WidgetQuery` filters: `group`, `id`, `child`, `index`, `parent`, `type`, `text`,
`textContains`, `name`, `nameContains`, `label`, `labelContains`, `action`, `actionContains`,
`itemId`, `hasItem`, `spriteId`, `visible`, `clickable`, `where(...)`. Terminals: `list()`,
`first()`, `count()`, `exists()`, `labels()`.

`WidgetNode`: `text()`, `plainText()` (colour tags removed), `name()`, `actions()`, `itemId()`,
`itemQuantity()`, `bounds()`, `visible()`, `clickable()`, `children()`, `descendants()`.

`KnownInterface`: `DIALOGUE_NPC`, `DIALOGUE_PLAYER`, `DIALOGUE_OPTIONS`, `DIALOGUE_SPRITE`,
`DIALOGUE_DOUBLE_SPRITE`, `DIALOGUE_MESSAGE`, `LEVEL_UP`, `CHATBOX`, `MAKE_X`, `SMITHING`,
`TANNING`, `SHOP`, `BANK`, `INVENTORY`.

The probe script `interface-probe` prints every open interface's widget tree to the console,
which is the easiest way to find what to query.

### Dialogue

```java
ctx.dialogue().isOpen()
ctx.dialogue().type()                 // NONE, NPC, PLAYER, OPTIONS, SPRITE, DOUBLE_SPRITE, MESSAGE, LEVEL_UP, INPUT
ctx.dialogue().speaker() / text() / options()
ctx.dialogue().canContinue() / hasOption("Yes") / isInputOpen()

ctx.dialogue().continueDialogue()                         // → ActionResult (one step)
ctx.dialogue().continueUntilOptions(Duration.ofSeconds(10))
ctx.dialogue().select("Yes please.")                      // exact (case-insensitive), else first containing it
ctx.dialogue().select(2)                                  // by position (1-based)
ctx.dialogue().continueUntilClosed(Duration.ofSeconds(15))
ctx.dialogue().enterAmount(27)                            // "Enter amount:" prompt
ctx.dialogue().enterText("hello")

ctx.dialogue().waitForOpen(d) / waitForClose(d) / waitForOptions(d) / waitForChange(d)   // → WaitResult
```

### Production (Make-X, tanner, smithing)

Open the interface first (e.g. `useOnItem("Knife", "Logs")`), then:

```java
ctx.production().waitOpen(Duration.ofSeconds(2))           // → WaitResult
ctx.production().options()                                 // → List<Option>: label(), itemId(), actions()
ctx.production().option("Arrow shafts")

// fire and forget
ctx.production().make("Arrow shafts", 5)                   // → ActionResult (Production.ALL for all)

// make AND follow the run to the end
ProductionResult p = ctx.production().produce("Arrow shafts", 5, "Arrow shaft", Duration.ofSeconds(60));
p.outcome();     // COMPLETED, PARTIAL, INTERRUPTED, TIMED_OUT, NOTHING_PRODUCED, NOT_STARTED
p.produced();    // items actually made by this run
p.actions();     // make-actions done
p.reason();      // why it isn't COMPLETED
p.completed();   // outcome == COMPLETED

// when the game makes everything in one go (tanner), say how many per action:
ctx.production().produce("Soft leather", 5, "Leather", 1, Duration.ofSeconds(15));
```

The arguments are the **product label** as shown in the menu ("Arrow shafts"), then the
**item name** that appears in your inventory ("Arrow shaft").

What each outcome means:

| Outcome | When |
|---|---|
| `COMPLETED` | the requested number of actions happened. For `ALL`: a material **ran out** |
| `PARTIAL` | stopped early (out of materials, a refusal...). For `ALL`: stopped with materials left |
| `INTERRUPTED` | a level-up, another interface, moving, or being attacked stopped it |
| `TIMED_OUT` | still going when the timeout ran out |
| `NOTHING_PRODUCED` | started but made none. Burnt/failed attempts are counted in the reason |
| `NOT_STARTED` | the product or amount couldn't be chosen, or nothing started |

Items gained from anywhere else (a pickup, a trade) are never counted as produced.
`makeAndWait(...)` is the `ActionResult` version (`VERIFIED` only when `COMPLETED`).

### NPC Service Flows

A small builder for multi-step NPC interactions: checks requirements, runs the steps, and
verifies the inventory change at the end.

```java
NpcService.Result r = ctx.services().flow("tan hides")
        .requireItem("Cowhide", 1)
        .requireItem("Coins", 5)
        .interact("Ellis", "Trade", NpcService.Expect.PRODUCTION)
        .produce("Soft leather", Production.ALL)
        .expectGain("Leather", 1)
        .expectLoss("Cowhide", 1)
        .run(Duration.ofSeconds(20));

if (!r.success()) ctx.log().warn(r.reason());   // which requirement / step / expectation failed
r.delta().gained("Leather");                     // what actually changed
r.steps();                                       // each step's ActionResult
```

Steps: `interact(npc, action[, Expect])`, `useItemOn(item, noted, npc)`, `selectOption(text)`,
`continueDialogue()`, `enterAmount(n)`, `waitForInterface(KnownInterface)`,
`produce(product, quantity)`, `clickInterface(known, label, action)`,
`step(name, () -> ActionResult)`.

Requirements: `requireFreeSlots(n)`, `requireItem(name, count)`, `requireItem(name, noted, count)`,
`require(description, () -> boolean)`.

Expectations: `expectGain(...)`, `expectLoss(...)`, `expectAnyChange()`, `expect(...)`,
`failOnMessage("You can't afford")`.

**`NpcService.Expect`**: what an NPC should open when clicked: `DIALOGUE`, `SHOP`, `BANK`,
`PRODUCTION`, or `OTHER` (any interface).

- With an `Expect`, the step is `VERIFIED` only when that kind of interface opens.
- `"Talk-to"` expects `DIALOGUE` and `"Bank"` expects `BANK` automatically.
- Any other action without an `Expect` gives `ACCEPTED` (something opened, but nothing said
  what should). Flows still continue on `ACCEPTED`.

### Walking (local + web)

```java
ctx.walking().walkTo(Places.VARROCK_WEST_BANK)              // anywhere on the web → there
ctx.walking().walkTo(tile)                                  // tolerance 1, 4 min timeout
ctx.walking().walkTo(tile, 3, Duration.ofSeconds(30))
ctx.walking().walkTo(Area.around(tile, 4))
ctx.walking().reachable(tile)                               // local A* path exists right now?
ctx.walking().path(tile)                                    // → List<Tile> local A* path
ctx.walking().step(tile)                                    // one minimap click
ctx.walking().openDoorTowards(tile)                         // open the door/gate that actually blocks the way to tile
ctx.walking().setAutoRun(false)                             // run is toggled on automatically by default

ctx.web().nearestBank()                                     // → Optional<Place>
ctx.web().route(tile)                                       // planned web route (debug)
```

**Reaching targets (walking distance, not straight line):**

```java
ctx.walking().nearestReachable(ctx.objects().name("Copper rocks").action("Mine"))   // → Optional, by walking distance
ctx.walking().reachDistance(rock)            // steps to a tile you can use it from; -1 = blocked (fence, wall, closed gate)
ctx.walking().canReach(rock)
long mark = ctx.chat().mark();               // before the click...
ctx.walking().unreachableSince(mark)         // ...true after "I can't reach that!"
ctx.walking().markUnreachable(rock, Duration.ofMinutes(2))   // nearestReachable skips it until then (an NPC is followed by its index as it wanders)
ctx.walking().isMarkedUnreachable(rock) / clearUnreachable()
```

`nearest()` on a query measures a straight line, so a rock or tree just behind a fence counts as
"closest". `nearestReachable` measures the actual walk, and a target counts only if you can stand
next to it with no wall or fence in between. Doors: `walkTo` opens only a door or gate that
separates you from the destination. Trapdoors and unrelated doors are never chosen.

**Local vs web:** the client only loads ~104×104 tiles around you. If the destination is loaded and reachable, `walkTo` uses local A* (minimap clicks, recomputed each step, opens doors when stuck). Otherwise it uses the **web walker**: a graph of road waypoints (`bbnors-api/src/main/resources/org/bbnors/api/web/f2p.web`) covering Lumbridge (incl. the upstairs bank via the staircase), Draynor, Port Sarim, Rimmington, Falador, Barbarian Village, Edgeville, the GE and Varrock. It walks leg by leg to the furthest loaded web node, uses stairs on the way, and finishes with a local walk.

**Places** (`org.bbnors.api.web.Places`): `LUMBRIDGE_BANK, DRAYNOR_BANK, VARROCK_WEST_BANK, VARROCK_EAST_BANK, GRAND_EXCHANGE, EDGEVILLE_BANK, FALADOR_EAST_BANK, FALADOR_WEST_BANK, LUMBRIDGE, DRAYNOR_VILLAGE, VARROCK_SQUARE, BARBARIAN_VILLAGE, EDGEVILLE, FALADOR_PARK, PORT_SARIM, RIMMINGTON, LUMBRIDGE_CHICKENS, LUMBRIDGE_GOBLINS, LUMBRIDGE_TREES, DRAYNOR_WILLOWS, VARROCK_WEST_TREES, RIMMINGTON_MINE, PORT_SARIM_DEPOSIT_BOX` (Al Kharid is listed but not on the web: toll gate).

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

// Results, conditions, services
import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.game.Condition;
import org.bbnors.api.game.WaitResult;
import org.bbnors.api.game.Production;          // Production.ALL
import org.bbnors.api.game.ProductionResult;
import org.bbnors.api.game.NpcService;          // flows, NpcService.Expect
import org.bbnors.api.model.Skill;
import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.WidgetNode;
import org.bbnors.api.model.ClientUnavailableException;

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

- **ChickenFighter** (TreeScript) — picks the nearest free chicken by walking distance (one behind a fence is ignored, one the game can't reach is skipped for 30 s), waits for the kill with live `valid()` + `idleTicks()`, loots feathers, walks to `Places.LUMBRIDGE_CHICKENS` if none are around.
- **GoblinBurier** (TreeScript) — same fight logic, `interactAndWait("Bones", "Bury", ...)`.
- **Miner** (TaskScript) — reusable: `new Miner(Mode.BANK / DEPOSIT_BOX / DROP, mine, bank, "Copper rocks")` mines the rocks you name and banks, deposit-boxes or drops the ore; replaces a missing or unusable pickaxe from the bank. **RimmingtonMiner** has ready-made deposit-box and power-mining scripts. See "Mining workflow" below.
- **Reach** (package-private helper) — the pick-by-walking-distance / approach-past-a-gate / skip-when-refused logic the examples share; copy it into your own scripts.
- **Woodcutter** (TaskScript) — chop until the tree turns into a stump, `bank().openNearest()`, `depositAllExcept(axes)`, walk back home.
- **WebRecorder** (raw Script) — records web roads while you walk.
- **ApiSmoke** (`api-smoke`) — exercises selection, use-on, examine and production; prints a summary.
- **InterfaceProbe** (`interface-probe`) — prints open interfaces, dialogue state and production options.
- **StatsProbe** — prints stats and chat.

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

### Fletch with a knife (use-on + production)
```java
if (ctx.inventory().useOnItem("Knife", "Logs").verified()
        && ctx.production().waitOpen(Duration.ofSeconds(2)).met()) {
    ProductionResult p = ctx.production().produce("Arrow shafts", Production.ALL, "Arrow shaft", Duration.ofMinutes(2));
    ctx.log().info(p.toString());   // e.g. COMPLETED: 405 produced (27 of all actions, 15 per action)
}
```

### Talk to an NPC and pick an option
```java
ctx.npcs().name("Banker").nearest().ifPresent(b -> ctx.interact(b, "Talk-to"));
if (ctx.dialogue().waitForOpen(Duration.ofSeconds(5)).met()
        && ctx.dialogue().continueUntilOptions(Duration.ofSeconds(10)).verified()) {
    ctx.dialogue().select("I'd like to access my bank account, please.");
}
```

### Mine until the rock is gone or XP comes in
```java
ctx.objects().name("Copper rocks").action("Mine").nearest().ifPresent(rock -> {
    if (ctx.interact(rock, "Mine")) {
        ctx.waitFor(ctx.conditions().xpGained(Skill.MINING)
                .or(ctx.conditions().objectGone(rock))
                .or(ctx.conditions().idleFor(4)), Duration.ofSeconds(15));
    }
});
```

### Pick the nearest target you can actually reach, skip ones the game refuses
```java
Optional<GameObject> rock = ctx.walking().nearestReachable(ctx.objects().name("Copper rocks").action("Mine"));
if (rock.isPresent()) {
    long mark = ctx.chat().mark();
    if (ctx.interact(rock.get(), "Mine")) {
        boolean started = ctx.waitUntil(() -> ctx.player().animating() || ctx.walking().unreachableSince(mark))
                .timeout(Duration.ofSeconds(4)).resetWhile(() -> ctx.player().moving())
                .await().satisfied() && ctx.player().animating();
        if (!started && ctx.walking().unreachableSince(mark)) {
            ctx.walking().markUnreachable(rock.get(), Duration.ofMinutes(3));   // next loop picks another rock
        }
    }
}
```

### Mining workflow (any rock, any mine: bank, deposit box or power mining)

`Miner` does the whole loop; you choose what happens to a full inventory, the rocks, the mine
and where the ore goes:

```java
new Miner(Mode.BANK,        Places.RIMMINGTON_MINE, Places.DRAYNOR_BANK,           "Iron rocks")
new Miner(Mode.DEPOSIT_BOX, Places.RIMMINGTON_MINE, Places.PORT_SARIM_DEPOSIT_BOX, "Iron rocks")
new Miner(Mode.DROP,        Places.RIMMINGTON_MINE, null,                          "Iron rocks")   // power mining
new Miner(Mode.DROP,        null, null, "Tin rocks", "Copper rocks")   // where you start
    .pickaxeBank(Places.DRAYNOR_BANK)                                  // where a new pickaxe comes from
```

`null` for the bank / deposit box means the nearest one. To add it to the panel, make a class
with a no-argument constructor and a manifest, and list it in
`META-INF/services/org.bbnors.api.script.Script` (exactly how `RimmingtonMiner.Copper` does it):

```java
@ScriptManifest(id = "my-coal", name = "Coal miner", category = Category.SKILLING)
public final class MyCoal extends Miner {
    // the mine tile: stand in the mine and read it from the "Web recorder" script
    public MyCoal() { super(Mode.DROP, Place.spot("My mine", 3082, 3400, 0), null, "Coal rocks"); }
}
```

Each loop runs the first task that applies:

1. **Get pickaxe** when there's no usable one: none held or worn, only a "Broken pickaxe ...", one above your Mining level, or the game said "You need a pickaxe...". Opens the pickaxe bank, deposits the useless ones, withdraws the best pickaxe you have the Mining level for, wields it if your Attack level allows (else mines from the inventory), and banks the one it swapped out. Stops if the bank has none. (Pickaxes don't break in OSRS any more, so in practice this covers a missing or wrong-level pickaxe.)
2. **Unload** when the inventory is full:
   - `BANK`: `bank().open(place)` (or `openNearest()`), `depositAllExcept(Miner.PICKAXES)`, close.
   - `DEPOSIT_BOX`: `depositBox().open(place)` (or the nearest loaded box), `depositAllExcept(Miner.PICKAXES)`, close. If the pickaxe is worn and item-by-item fails, it uses "Deposit inventory".
   - `DROP`: `inventory().dropAllExcept(pickaxes + uncut gems)`; gems too if they fill the inventory.
3. **Go to mine** when none of the rocks are within 20 tiles and you're more than 12 steps from the mine.
4. **Mine**: `nearestReachable` rock within 20 tiles of the mine; click "Mine"; wait for the animation (or "I can't reach that!"); then wait until the rock turns into "Rocks" (`valid()` false, also when another player got it), the inventory is full, or you've been idle 3 ticks. A refused rock is skipped for 3 minutes, one that twice never started for 1 minute. If every rock is mined out it waits for respawns.

Ready-made: `rimmington-copper / tin / iron / gold / clay` (Port Sarim deposit box) and
`rimmington-power-copper / tin / iron` (drop); both fetch a new pickaxe from Draynor bank.

Rock names are the in-game object names: "Copper rocks", "Tin rocks", "Iron rocks", "Gold rocks",
"Clay rocks", "Coal rocks", "Silver rocks", "Mithril rocks", "Adamantite rocks".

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
8. **Check `verified()`, not just "no exception".** `ACCEPTED` and `NOT_VERIFIED` mean the effect isn't proven. Read `reason()` before retrying.
9. **Expect `ClientUnavailableException` during client freezes.** It means "no answer", never "false". Catch it in `loop()` if you want to back off instead of counting an error.
10. **One use-on per item pair at a time.** Wait for the result before using the same items again.
11. **The build treats warnings as errors.** Unused imports are fine, but unchecked casts and similar warnings fail the build, so fix them.
