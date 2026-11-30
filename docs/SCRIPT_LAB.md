# bbnors Script Lab, Execution Monitoring & Visual Debugging

> **Added:** 2026-11-30 · **Author:** notkashez · **Java:** 21 (JDK required for the Lab)

The Script Lab is a live development environment inside the bbnors RuneLite plugin. You can write a script, save it, run it, pause it, stop it, and watch what the framework does, all without rebuilding the plugin. It has three parts:

1. **Lab tab**: create, edit, rename, delete and run scripts saved in `~/.runelite/bbnors/scripts/`.
2. **API log tab**: every API call with its method, parameters, result, whether the game confirmed it, how long it took, and any error.
3. **Overlays**: an execution-status box, an action-queue box, and an outline on the target the framework is acting on.

---

## 1. Architecture decisions

| Decision | Why |
|---|---|
| **Scripts are plain Java, compiled in memory with `javax.tools`** (`ScriptCompiler`) | They use the *same* `Script`/`ScriptContext` API as the compiled examples, so there's no second API or binding layer, and a Lab script can be moved into `bbnors-examples` unchanged. There are no new dependencies: Nashorn was removed from the JDK in 15, and GraalJS would add many MB to a plugin that has no dependencies. You get real compile errors with line/column numbers, and runtime stack traces point at the script's own lines. |
| **Restricted class loader** | Lab scripts can only see the JDK and the `org.bbnors.api/core/engine/motion` packages. `net.runelite.*` and `org.bbnors.runelite.*` are hidden, both at compile time and at run time. So a script can't call the RuneLite client directly, and it can't block the client thread. This is a guard rail, **not a sandbox**: see §7. |
| **One `ActionTracker` is the single source of truth** | The managers (`Interactions`, `Inventory`, `Bank`, `Walking`, `WebWalker`) and the script base classes (`TreeScript` leaves, `TaskScript` tasks) report each action to it. The overlays, the target highlight and the API log only *read* its immutable snapshot. Nothing is guessed or reconstructed. |
| **"Upcoming actions" are real plans** | An entry is queued only when a manager actually plans it: the web walker posts its remaining route (re-planned every leg), `Bank.openNearest()` posts "Walk to X bank" and "Open bank", and a script can `enqueue()` its own steps. Entries leave the queue when they run, or are cancelled when the plan changes or the parent fails. |
| **Honest results** | `COMPLETED` means the method finished its contract. The `verified` flag is only `true` when game state confirmed the effect (item count changed, bank opened, arrived at the tile). A delivered click (`Interactions.interact`, `Inventory.interact`) is `COMPLETED` but **not verified**. A method that returns `false` is `FAILED` with a reason. |
| **The watchdog runs inside `ScriptRunner`** (`script.watchdog-ms`, default 60 s) | It fails a script that shows no sign of life for that long: no `ctx.sleep`, `waitUntil` poll, `checkStop`, or tracked API activity. That catches busy loops and `Thread.sleep`. |
| **Overlays never block** | Render methods read a `volatile` snapshot. The highlight resolves the target's raw RuneLite object and draws only if it is still in the newest scene snapshot (`RuneLiteGameClient.latest`), so a despawned NPC or a chopped tree is never outlined. |
| **Stopping is enforced in three layers** | 1. `runner.stop()` interrupts the script and cancels queued input. 2. The tracker's gate throws `CancellationException` on any new API action. 3. The input engine is closed, so even a script that swallows exceptions can't move the mouse again. |

### Execution states

```
QUEUED ──start──▶ EXECUTING ──▶ COMPLETED (verified | not verified) | FAILED | CANCELLED
REQUESTED ──────▶ EXECUTING ──▶ …
QUEUED ──(parent ended / plan changed)──▶ CANCELLED (or simply removed from the plan)
```

- **REQUESTED**: an API method was called and its preconditions are being checked.
- **QUEUED**: planned, not started.
- **EXECUTING**: input is being sent, or the framework is waiting on the game.
- **COMPLETED / FAILED / CANCELLED**: terminal. Each comes with a result, an error and a duration.

---

## 2. Using the Script Lab

1. Build and launch as usual: `.\scripts\setup-windows.ps1`. This uses `gradlew run`, which runs on your JDK 21, so the compiler is available. If RuneLite runs on a stripped runtime, the Lab tab shows a red "No Java compiler" warning. Compiled-in scripts still work in that case.
2. Click the **B** icon, then the **Lab** tab. On first start, the example test scripts are copied into the folder.
3. **New** asks for a name and creates a runnable template. **Edit** (or double-click) opens the editor window.
4. In the editor window:
   - **Save** (Ctrl+S) saves the file.
   - **Check** compiles without running.
   - **Run** (Ctrl+Enter) saves, compiles and starts the script.
   - **Pause/Resume** and **Stop** control the running script.
   - Errors appear in the *Problems* list. Click one to jump to its line.
5. In the sidebar: **Run** compiles and starts the *saved* file. **Pause** toggles pause/resume. **Stop** stops immediately.
6. **Rename** renames the file. Close its editor window first.
7. **Delete** moves the file to `.trash/`, so it can be recovered.
8. **Examples** re-adds any missing example. Existing ones are never overwritten.
9. **Folder** opens the scripts folder.

The status box at the bottom of the panel shows state, runtime, loops, errors and the status line. For Lab scripts, any failure is shown with **the script's line number**, for example `NullPointerException at MyScript.loop (line 42)`.

### Saving, loading and running

- Scripts are `~/.runelite/bbnors/scripts/<Name>.java`. You can also edit them with any editor and press **Run**.
- Writes are atomic (temp file + move), so a crash never leaves half a file.
- `lab.properties` in the same folder remembers the selected script across restarts.
- The class name inside a script doesn't have to match the file name. The compiler uses the first non-abstract class that implements `Script` and has a no-argument constructor.
- Each **Run** compiles fresh and creates a new instance, so edits take effect immediately. No restart, no rebuild.

### Writing a Lab script

```java
import org.bbnors.api.script.*;
import java.time.Duration;

@ScriptManifest(id = "lab-my-test", name = "My test", author = "notkashez")
public class MyTest implements Script {
    @Override
    public int loop(ScriptContext ctx) {
        if (ctx.player() == null) return 600;
        ctx.npcs().name("Chicken").action("Attack").nearest().ifPresent(c -> {
            ctx.actions().target(c);                 // outline it for the whole step
            if (ctx.interact(c, "Attack")) {
                ctx.waitUntil(() -> !c.valid()).timeout(Duration.ofSeconds(30)).await();
            }
        });
        return 600;                                  // ms until the next loop; negative = stop
    }
}
```

Entry point: `loop(ctx)`. Optional: `onStart(ctx)` and `onStop(ctx)`. `TreeScript` and `TaskScript` work too. Always use `ctx.sleep`/`ctx.waitUntil`, never `Thread.sleep`, or the watchdog will stop the script.

**Test scripts** extend `org.bbnors.api.lab.LabTestScript`. `run(ctx)` runs once. `check(ctx, name, passed, detail)` records PASS/FAIL in the log, in the API log and in the overlays, and the script prints a summary at the end.

### Example scripts (copied into the folder on first start)

| Script | Covers |
|---|---|
| `BankTest` | Find the nearest bank (loaded or via the web), open it, deposit all except an item, withdraw 1 / 5 / 3 (Withdraw-X typing) / 10, deposit 5, deposit all, optionally deposit inventory, close. Every step is checked against the real inventory. |
| `WalkTest` | Walk to a coordinate (local), plan and print a web route, web-walk to a named `Place`, walk part-way back and re-route, open a door on the way, walk back. |
| `InteractionTest` | Find an NPC and a game object by name, interact, confirm from game state (`interacting()`, `animating()`), and check that invalid targets fail cleanly. |
| `InventoryTest` | Full check, find by name and ID, counts, use item on item, drop one (verified), drop all. |
| `ApiProbe` | Makes deliberately failing calls and prints the tracked results (method, params, result, state, duration, error). |

Edit the constants at the top of each test (item names, NPC names, target place) to match where you stand.

---

## 3. API diagnostics

- **API log tab:** newest first, colour-coded (yellow executing, green completed, red failed, orange cancelled). `✓` means verified and `✓?` means "input sent, effect not verified". Select a row to see the method, parameters, target, destination, result, error and duration. The filters are *API calls*, *Failed only*, *Not verified* and *Everything*. **Copy** copies the visible list; **Freeze** stops live updates.
- **From a script:** `ctx.actions().history()` returns the same entries (`ActionView.summary()` formats one line), and `ctx.actions().snapshot()` returns active, queued and recent actions plus the target and destination.
- **Your own steps:**

  ```java
  ActionTracker a = ctx.actions();
  ActionTracker.Action deposit = a.enqueue("bank", "Deposit logs");   // shows as UPCOMING
  a.run(deposit, () -> ctx.bank().depositAll("Logs"), true);          // EXECUTING → COMPLETED/FAILED
  ```

---

## 4. Overlays

| Overlay | Position | Content |
|---|---|---|
| Execution status | top-right | `bbnors — <script>`, Status, Info (the script's status line), Action (innermost executing action), Target, Destination, Error/Warning (last failure, shown for 15 s) |
| Action queue | top-right, below the status overlay | **NOW**: the active chain, with the innermost in yellow. **UPCOMING ACTIONS**: numbered planned steps. **RECENT**: the last finished actions, `✓` green / `✗` red / `–` orange. Capped at *Queue entries* lines. |
| Target highlight | in the scene | A `ModelOutlineRenderer` outline around the current target NPC or object (it follows animation and movement), plus an optional translucent hull fill. Removed as soon as the action ends or the target is gone. |

Both boxes can be moved with Alt-drag like any RuneLite overlay, and they don't block clicks on the game.

### Settings (RuneLite config → bbnors)

All settings take effect immediately and persist via RuneLite's config.

- **Overlays:** execution status overlay; action queue overlay; queue entries (3–20); show finished actions; overlay text size (Small / Regular / Bold); show when no script runs.
- **Target highlighting:** master switch; NPCs; monsters (attackable NPCs); game objects; outline; fill; outline colour; monster colour; fill colour (with alpha); outline width (1–10); outline feather (0–4).
- **Script Lab:** watchdog seconds (0 = off, default 60).

---

## 5. Automated tests

All of these were **executed** in the development environment with JUnit-compatible runners (73 existing + 28 new in `bbnors-api`/`bbnors-examples`, plus 12 in `bbnors-runelite`):

| Test class | What it proves |
|---|---|
| `ActionTrackerTest` | State transitions, results/duration, false → FAILED with reason, exceptions/cancellation, queued steps cancelled with their parent, re-planning, target/destination lifecycle (no entity kept in history), stop gate, unwinding, history bound, error expiry |
| `lab.ScriptStorageTest` | Create/save/load across instances (≈ restart), name validation, rename (+ selected state), delete → `.trash`, Lab state persistence, examples installed once and never overwrite edits |
| `lab.ScriptCompilerTest` | Compile + fresh instances + manifest, error line numbers, RuneLite hidden at compile time, reflection into hidden packages fails at run time, missing script class rejected, runtime error line numbers, **every bundled example compiles** |
| `lab.ScriptLabSimulationTest` | Compiled scripts run against the simulated game with the real API: honest result reporting (unverified clicks, missing items/bank items fail with reasons), deposit/withdraw verified against the inventory, tree target recorded, threaded pause/resume/stop, no actions after stop, repeated errors → FAILED with source line, watchdog stops a busy loop, script steps/targets tracked |
| `bbnors-runelite/AdapterIntegrationTest` | Adapter logic against the **real RuneLite API interfaces** (compiled from RuneLite's source) with in-test proxies: snapshot/liveness/refresh across ticks, dying NPC invalid, snapshot tick + idle ticks + run energy, collision copy isolation, **deposit-inventory button found by action, not the `DEPOSITWORN` constant**, client-thread bridge (runs on the client thread, falls back on timeout), stale targets resolve to nothing |
| `HighlightRulesTest`, `ShapeUtilTest` | Highlight toggles per kind; inner click rect stays inside concave shapes and is clipped to the viewport |

`gradlew build` runs all of them. The `bbnors-runelite` tests need the RuneLite client jar on the test classpath (added as `testImplementation`), but **not** a running client.

**Need a real RuneLite client (manual):** overlay rendering, outline drawing, the Swing UI, RuneLite config persistence, real widget geometry and menus, mouse input, everything in §6.

---

## 6. Real-client checklist

The adapter compiles against RuneLite's current source with `-Xlint:all -Werror`, but it has **not been run in a live client by Claude**. Everything below is **UNVERIFIED** until you tick it off:

| # | Check | Status |
|---|---|---|
| 1 | The Lab tab opens | ☐ unverified |
| 2 | A script can be pasted into the editor and saved | ☐ unverified |
| 3 | A saved script is still there after restarting RuneLite | ☐ unverified |
| 4 | Start / pause / resume / stop work (status box and overlay follow) | ☐ unverified |
| 5 | `BankTest` reports accurate results | ☐ unverified |
| 6 | Withdrawals/deposits match the real inventory (incl. Withdraw-X typing) | ☐ unverified |
| 7 | `WalkTest`: local and web walking (incl. Lumbridge stairs) | ☐ unverified |
| 8 | API log shows calls with params / results / errors | ☐ unverified |
| 9 | Status overlay updates (action, target, destination, error) | ☐ unverified |
| 10 | Action queue shows the web route and bank-trip steps and updates | ☐ unverified |
| 11 | NPC and monster outlines follow the selected target | ☐ unverified |
| 12 | Game-object outline (tree, booth, door) | ☐ unverified |
| 13 | Each visual feature toggles independently, without a restart | ☐ unverified |

---

## 7. Security

Lab scripts are **trusted code** and run with RuneLite's full permissions. A script can read and write your files, open network connections, use reflection, start threads or call `System.exit`. The class-loader restriction only stops *accidental* use of RuneLite internals; it is not a security boundary. Only run scripts you wrote yourself or have read line by line. Don't paste scripts from strangers.

---

## 8. Known limitations

- **A JDK is required to compile Lab scripts.** The standard RuneLite launcher's bundled runtime may not include `javac`, so use the dev launcher (`gradlew run`).
- **Java can't force-kill a thread.** A script stuck in a busy loop with no `ctx` calls is failed by the watchdog and its input is disabled, but its thread keeps burning CPU until RuneLite restarts. The panel says so.
- **Bank items must be on the "View all items" tab.**
- **No syntax highlighting or autocompletion in the editor.** It's a plain text area with line numbers. Edit in an IDE if you prefer: the files are ordinary `.java` files.
- **Outline width and feather follow RuneLite's `ModelOutlineRenderer` limits.**
- **Ground items are tracked as targets but not outlined.** Only NPCs and game objects are drawn.
- **One script runs at a time.** Starting another stops the current one.
