# $bbnors

A modular interaction-simulation and automation framework in Java 21: movement mathematics,
timing and scheduling, mouse/keyboard/camera input, interaction state management, a
DreamBot-inspired scripting API, and a first-class visualization and benchmarking lab.

**This is a learning experiment.** The project is being adapted to work with the official OSRS
client, not just the built-in simulator. The goal is to learn how game automation frameworks
interface with real clients — how `GameClient` adapters are built, how input delivery works
against a live window, and how the framework's abstractions hold up outside a controlled
simulation.

The core is backend-agnostic. Game state comes in through one interface, `GameClient`, with a
complete simulated backend for tests and development, and an in-progress adapter for the
official client. The project does **not** include detection-evasion functionality; see
[docs/ARCHITECTURE.md §2](docs/ARCHITECTURE.md).

![Movement comparison](docs/images/compare-laws.png)

## Where it stands (2026-12-04)

- **Interaction API, Phases 2a, 2b and 3 are on `main`**: player stats, chat history, noted and
  stackable item flags (2a); interfaces, dialogue, production (Make-X / tanner / smithing), NPC
  service flows, item selection and use-on, conditions and timers (2b); and a reliability layer
  that judges whether the game actually reacted, tracks production outcomes, and cancels cleanly
  on stop (3). Most actions return an `ActionResult` that says attempted / accepted / verified.
- **Phase 4 and 4.1 are committed** (`a35f9995f7e070b95bee809118528cfc5d14a9ff`): use-on results
  separate evidence from proof and ignore stale evidence; NPC answers are checked against an
  expected interface category; client-thread reads report "no answer" instead of a default; the
  adapter publishes each tick's data as one snapshot; production outcomes are conservative;
  examine returns the game's examine answer. **Phase 4.2** (the commit after `a35f999`) fixes a
  tick-boundary race in that stale-evidence filter and a few related defects; see TESTING.
- **Verified against the simulator only.** All of the above passes its automated tests against
  `SimulatedGame` and the RuneLite API classes, but **none of it has been validated in the live
  client yet**. The live-client checklist (L1–L11) has not been run, so treat every live-client
  behaviour as an assumption until it has. See [STATUS](docs/STATUS.md) and
  [TESTING](docs/TESTING.md).
- The RuneLite adapter type-checks and its unit tests pass against the RuneLite API. The full
  plugin is built on Windows by `scripts/setup-windows.ps1`; no plugin-build or in-game result for
  Phase 3 has been reported yet.

## Modules

| Module | Purpose | Game-independent |
|---|---|---|
| `bbnors-core` | clock, RNG, event bus, typed config, logging | ✅ |
| `bbnors-motion` | Bezier / Catmull-Rom / wind paths, arc length, timing laws, Fitts, planner, profiles | ✅ |
| `bbnors-engine` | interaction manager, mouse, keyboard, camera, timing profiles, waits, schedulers | ✅ |
| `bbnors-api` | `GameClient` SPI, queries, managers, pathfinding, script runtime, simulator | uses `GameClient` |
| `bbnors-lab` | Swing visualizer, headless export, benchmark suite | ✅ (plus a simulator benchmark) |
| `bbnors-runelite` | RuneLite plugin: official client `GameClient` adapter | uses RuneLite API |
| `bbnors-examples` | example scripts against the simulator | — |

## Quick start

```bash
./gradlew build -PskipKnownMotionFailure          # compile + tests, minus ONE known motion test (see note)
./gradlew :bbnors-lab:run                         # interactive movement lab
./gradlew :bbnors-examples:run --args="list"              # registered scripts
./gradlew :bbnors-examples:run --args="woodcutter 300 7"
./gradlew :bbnors-lab:bench                       # benchmarks → bench-results/
./gradlew :bbnors-lab:run --args="evaluate --profiles standard,precise,fast --trials 600"   # batch profile evaluation
```

## A script

```java
public final class Woodcutter extends TaskScript {
    public Woodcutter() {
        add(new Task() {                       // bank when full
            public String name() { return "bank"; }
            public int priority() { return 10; }
            public boolean accept(ScriptContext c) { return c.inventory().isFull(); }
            public int execute(ScriptContext c) {
                if (!c.bank().open()) return 1200;
                c.bank().depositAll("Logs");
                c.bank().close();
                return 300;
            }
        }, new Task() {                        // otherwise chop
            public String name() { return "chop"; }
            public boolean accept(ScriptContext c) { return c.player().idle(); }
            public int execute(ScriptContext c) {
                c.objects().name("Tree").action("Chop down").nearest().ifPresent(t -> {
                    if (c.interact(t, "Chop down")) {
                        c.waitUntil(() -> c.player().animation() != -1)
                         .timeout(Duration.ofSeconds(4)).resetWhile(() -> c.player().moving()).await();
                    }
                });
                return 600;
            }
        });
    }
}
```

Run it deterministically: `Simulation.create(42).runner(new Woodcutter()).runInline(500)`.

**Test note:** 295 tests in total. One of them, `MotionTest.betaTimingPeaksEarlierThanMinimumJerk`,
is a known failure in the movement module, which the interaction-API work does not touch, so a
plain `./gradlew build` currently fails on it. The other 294 pass. `-PskipKnownMotionFailure`
excludes exactly that one test method (it is not run); the other 18 motion tests still run. `bbnors-runelite` tests need
the RuneLite artifacts from `repo.runelite.net`. Details in [TESTING](docs/TESTING.md).

**Windows setup:** `scripts/setup-windows.ps1` never discards local work. It updates the clone only
by fast-forwarding a clean `main`; otherwise it stops and lists what is there. Use `-NoUpdate` to
build the clone exactly as it is (for example a patch under test), or `-ForceReset` to discard
local changes (after backing them up in a stash and a branch).

## Using the movement engine on its own

```java
MovementProfile p = new MovementProfiles().get("precise");
Motion m = new MotionPlanner().plan(p, new Vec2(80, 400), Rect.centered(new Vec2(600, 120), 30, 30), new Rng(7));
TrajectorySamples s = MotionSampler.sample(m, 200);
System.out.println(MotionMetrics.of(s, m.end(), null));   // duration, peak speed, jerk, ...
```

## Documentation

| | |
|---|---|
| [OSRS_DIRECTION](docs/OSRS_DIRECTION.md) | **proposal:** OSRS product direction, honest assessment, gap analysis, phased roadmap |
| [DEVELOPER_GUIDE](docs/DEVELOPER_GUIDE.md) | **start here**: rules, writing scripts, backends, extending movement/engine, adding modules |
| [SCRIPTING](docs/SCRIPTING.md) | ScriptContext, TaskScript, TreeScript, runner lifecycle, registration |
| [SCRIPT_API](docs/SCRIPT_API.md) | script API reference |
| [ARCHITECTURE](docs/ARCHITECTURE.md) | modules, scope boundary, decisions (ADRs), threading |
| [MODULES](docs/MODULES.md) / [API_INVENTORY](docs/API_INVENTORY.md) | curated module map / generated public API |
| [STATUS](docs/STATUS.md) | production-ready vs beta vs experimental |
| [SIMULATOR](docs/SIMULATOR.md) | simulated server architecture and limitations |
| [MOVEMENT_DEFAULTS](docs/MOVEMENT_DEFAULTS.md) | every default: derived, measured, engineering choice or assumption |
| [GAME_CLIENT](docs/GAME_CLIENT.md) | the adapter interface |
| [RUNELITE_SETUP](docs/RUNELITE_SETUP.md) | complete setup guide: build, install, test against the official client |
| [MOVEMENT_ENGINE](docs/MOVEMENT_ENGINE.md) | paths, arc length, timing laws, planning, playback |
| [TIMING_ENGINE](docs/TIMING_ENGINE.md) | timing profiles, waits, schedulers |
| [MOVEMENT_VISUALIZATION](docs/MOVEMENT_VISUALIZATION.md) | the lab: comparison, replay, batch evaluation |
| [PERFORMANCE](docs/PERFORMANCE.md) | benchmarks and the decisions they drove |
| [TESTING](docs/TESTING.md) | test inventory and scenarios |
| [RESEARCH](docs/RESEARCH.md) / [API_COMPARISON](docs/API_COMPARISON.md) | DreamBot / RSBot-lineage review |
| [CONFIGURATION](docs/CONFIGURATION.md) | every setting (generated) |
| [IMPLEMENTATION_LOG](docs/IMPLEMENTATION_LOG.md) / [COMMIT_HISTORY](docs/COMMIT_HISTORY.md) / [ROADMAP](docs/ROADMAP.md) | history, commits with files, prioritized next steps |
