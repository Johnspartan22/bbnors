# Roadmap

> **Pending:** [OSRS_DIRECTION.md](OSRS_DIRECTION.md) proposes the OSRS-specific product roadmap (phases 0-9). Once approved, it replaces the prioritized table below.

## Interaction API phases (updated 2026-12-04)

| Phase | Commit | Scope | Evidence | Live client |
|---|---|---|---|---|
| 2a | `64dcea3` | player stats, chat history, noted / stackable item flags | simulator + unit tests | not validated |
| 2b | `2042e8d` | interfaces and widget trees, dialogue, production, NPC service flows, selection and use-on, conditions, timers | simulator + unit tests | not validated |
| 3 | `a734f52` | reaction judging, production outcomes, cancellation, exact interface reading in the adapter | simulator + adapter unit tests | **not validated** |
| 4 pre-review | `a35f999` | use-on evidence must concern the action; production ignores late refusal-like noise; explicit per-action yield; safe `setup-windows.ps1` | 11 regression tests | not validated |
| 4.1 | `a35f999` | evidence vs proof and a stale-tick filter for use-on; NPC answer categories; client-thread reads that report "no answer"; atomic adapter snapshots; conservative production; marked examine answers | 34 API + 14 adapter tests | not validated |
| 4.2 | the commit after `a35f999` | tick-boundary race in the stale filter; NPC answer hidden by inventory changes; bridge close vs waiting reads; targeted motion exclusion; docs | 15 API + 1 adapter tests | not validated |

**Gate before anything new:** run the live-client checklist in TESTING.md (Stage A, then the
Phase 4.1 checks V1–V8, then Stage B) and record the output. Fixes those runs expose come before
any Phase 5 work.

The pre-review candidates R1–R4 are done in Phase 4.1 (R1 atomic snapshot, R2 explicit bridge
results, R3 examine answers, via `GameClient.isExamineMessage` rather than a new chat type, R4
`NpcService.Expect`). Still open:

| # | Item | Why |
|---|---|---|
| R5 | Backend contract tests for `GameClient` (the old P6), starting with snapshot consistency, chat ordering and examine marking | makes the live assumptions testable offline |
| R6 | Subject-scoped refusals (a refusal only counts if generic, e.g. "Nothing interesting happens", or naming the items) | an unrelated "You need..." still makes a use-on NOT_VERIFIED |
| R7 | Irregular plurals and item-name aliases for subject matching, from live examples | "knives", abbreviated names |

## Status

| Area | Status |
|---|---|
| Core (clock, RNG, events, config, logging) | ✅ complete |
| Movement mathematics (paths, arc length, timing laws, Fitts, planner, profiles) | ✅ complete, tested |
| Interaction engine (manager, mouse, keyboard, camera, timing, schedulers, waits) | ✅ complete, tested |
| Scripting API (context, queries, managers, Task/Tree scripts, runner) | ✅ complete for the current `GameClient` surface |
| Pathfinding | ✅ local A*; ⚠️ `WebWalker` (web graph) exists, lightly tested in the simulator only |
| Simulated backend | ✅ movement, NPCs, objects, ground items, inventory, bank, equipment, menus, minimap, camera |
| Visualization lab | ✅ interactive + headless + batch evaluation; ⚠️ Swing UI interactions verified manually |
| Script registration | ✅ `ScriptRegistry` (ServiceLoader + explicit) |
| Benchmarks | ✅ suite, three recorded runs |
| Server bridge backend | ⏸ on hold: needs the target server environment identified and authorization confirmed |
| Footage analysis | ⏳ blocked on recordings |
| Official-client adapter | 🔧 in progress (learning experiment — ARCHITECTURE §2); Phase 2–4.1 API unvalidated live |
| Interaction API (stats, chat, interfaces, dialogue, production, NPC services, reactions) | ✅ simulator-tested; ⚠️ live client unverified |

## Prioritized remaining work

Ordered by value to a reusable framework. None of it requires external systems except P8.

| # | Task | Why | Size |
|---|---|---|---|
| P1 | **CI workflow** (GitHub Actions: `./gradlew build`, upload benchmark/evaluation artefacts) | keeps the test suite (284 tests) and `-Werror` enforced on every push; until the known `MotionTest` failure is fixed, CI can use `-PskipKnownMotionFailure` (excludes that one test only) | S |
| P2 | **Calibration tooling**: import cursor recordings (CSV), segment movements, fit Fitts a/b, peak, curvature, spread → profile file + lab comparison | turns every assumption in MOVEMENT_DEFAULTS §4 into a measured value | M |
| P3 | **Resolve the `wind` finding**: retune decimation/wind mapping or rename the preset; re-evaluate | the preset doesn't do what its name says | S |
| P4 | **Promote hard-coded overshoot/correction constants to profile fields** (correction a-factor, curvature, pause σ, overshoot range) | removes the last hidden assumptions in the planner | S |
| P5 | **Velocity-continuous re-planning** (planner accepts an initial velocity) | smooth re-aims at moving targets during, not after, a movement | M |
| P6 | **Backend contract test kit**: reusable tests any `GameClient` implementation must pass (menu semantics, bounds, tick monotonicity, collision) | makes new backends verifiable without the simulator | M |
| P7 | **Simulator scenario breadth**: doors/obstacles, a second plane, stacking rules, simulated server lag (dialogue widgets, a lost-response hook and chat noise are done) | tests framework behaviour under harder conditions | M |
| P8 | **Server bridge**, only after the server environment is named and authorization to integrate is confirmed; then protocol spec + client adapter + reference plugin | a real backend through the agreed architecture | M-L |
| P9 | **Long-distance pathfinding** (region graph with transports over the local A*) | walking beyond the local window | M |
| P10 | **Optional managers via `extension()`**: skills (chat and dialogue are done: Phase 2a/2b) | broader scripting coverage | S |
| P11 | **Lab**: overlay recorded trajectories, distribution plots (histograms) per metric | richer comparison once recordings exist | S-M |
| P12 | **Automated Swing UI smoke test** (needs a virtual display in CI) | moves `LabWindow` from beta to ready | S |

## Known limitations

- The interaction API (Phases 2–4.1) is verified against the simulator only; see STATUS "Known risks".
- `MotionTest.betaTimingPeaksEarlierThanMinimumJerk` fails (known; movement code is out of scope for the API work).
- Fitts and timing defaults are assumptions, not calibrated (no data provided yet).
- `KeyMap` covers a US layout only.
- `wind` preset is nearly straight (MOVEMENT_DEFAULTS §5).
- Camera rates, bindings and drag factors are defaults that must be measured per client.
- Catmull-Rom paths are C1 (curvature steps at joins); use Bezier profiles where C2+ matters.
- Benchmarks are not JMH; numbers are machine-specific and noisy on shared hardware.
- `SimulatedGame` is a fixture; its projection is a 2D approximation, not a 3D renderer.
