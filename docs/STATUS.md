# Component status

> Updated 2026-12-04. Phases 2a–4.1 are committed (Phase 4 + 4.1 in
> `a35f9995f7e070b95bee809118528cfc5d14a9ff`); Phase 4.2 is the commit after it. **Nothing in the
> interaction API is verified against the live client**: every row below that mentions the
> official client is backed by automated simulator tests and RuneLite-API / mock unit tests only.
> A row moves only when live-client evidence (the checklist in TESTING.md) has been recorded.
>
> Evidence tiers used below: **committed** (in `main`), **simulator** (JUnit against
> `SimulatedGame`), **API/mock** (JUnit against RuneLite API classes and proxy-mocked clients, no
> game running), **live** (recorded in a running RuneLite client: none yet).

**Production-ready** means: complete for its documented contract, covered by automated tests
including edge cases, documented, exercised in integration scenarios, no known defects.
**Beta** means it works and is tested, but only against the simulator or a narrow environment, or
has known gaps. **Experimental** means it works but its behaviour or defaults still need
validation. "Production-ready" refers to engineering maturity within this framework, not to any
particular deployment.

## Production-ready

| Component | Evidence |
|---|---|
| core: `Clock`s, `Rng`, `EventBus`, `Config`/`Setting`/`ConfigSchema`, `Log` | `CoreTest`; used by every module |
| motion: `BezierPath`, `LinearPath`, `ArcLengthTable`, timing laws (`MINIMUM_JERK`, `BetaLaw`, `SMOOTHSTEP`, `TrapezoidalLaw`, `LINEAR`) | analytic vs numeric checks, reference implementations (de Casteljau), measured accuracy |
| motion: `PathMotion`, `SequenceMotion`, `MotionPlanner`, `EndpointModel`, `Fitts`, `MotionSampler`, `MotionMetrics`, `ProfileCodec` | kinematic consistency; 300 random cases per preset in `MotionTest` and 600 paired trials per preset in docs/evaluation: 100% in target, 100% continuous |
| engine: `InteractionManager` (channels, policies, cancellation) | 9 concurrency tests, repeated runs without flakes |
| engine: `MouseController`, `KeyboardController` | playback grid, ordering, hold bounds, release on cancel, scheduling-jitter scenarios |
| engine: `TimingProfiles`, `Waits`, `ManualScheduler`, `RealTimeScheduler` | `TimingEngineTest` |
| engine: `RecordingBackend`, `AwtComponentBackend` (mouse; keys in `LISTENERS` mode) | event-stream tests on a real component |
| api: `GridPathFinder` | equal cost to reference A* on 200 random maps; benchmarked |
| api: `GameState`, `EntityQuery` | cache accounting test; benchmarked |
| api: `ScriptRunner`, `TaskScript`, `TreeScript`, `ScriptRegistry`, `ScriptContext` | lifecycle, error budget, threaded stop, registry tests, examples across seeds |
| lab: `ChartRenderer`, `Exporter`, `ProfileEvaluator`, `EvaluationRenderer`, `bench.*`, CLI | rendering/export/evaluator tests (exact Fitts recovery), suite smoke test |

## Beta

| Component | Why not production-ready |
|---|---|
| `CameraController` | converges under ±25% rate error, but only against `SimulatedCamera`; real clients need calibrated rates, key bindings and drag factors |
| `Interactions`, `Walking`, `Bank`, `Inventory`, `Equipment`, `Widgets`, `CameraActions` | correct against the simulator's menu and interface model; a real backend may differ in menu layout and interface behaviour |
| Phase 2a: `Stats`, `Chat`, noted / stackable `Item` flags | simulator and unit tests (`StatsAndChatTest`); live chat types mapped from RuneLite names, live behaviour unverified |
| Phase 2b: `Interfaces`, `InterfaceTree` / `WidgetNode`, `Dialogue`, `Production`, `NpcService` flows, item selection and use-on, `Conditions`, `Timers`, `ActionTracker` | simulator tests (`InterfacesAndDialogueTest`, `SelectionAndProductionTest`, `NpcServiceTest`, `ConditionsAndTimersTest`, `ActionTrackerTest`); interface structure, clickability and prompt components in the live client are **assumptions** (checklist L1–L5, L8) |
| Phase 3: reaction judging (`GameReaction`), `ProductionResult` outcomes, interruptible waits, adapter exact interface reading | simulator tests (`ReliabilityTest`, `WorkflowTest`, `GameReactionTest`, `ReviewRegressionTest`) and adapter unit tests; **not run in the live client** |
| Phase 4.1: evidence vs proof for use-on, stale-tick filter, NPC answer categories (`NpcService.Expect`), conservative production (attributed gains, ALL needs a material to run out, combat interrupts, failed actions), marked examine answers | simulator tests (`EvidenceModelTest`, `NpcAnswerTest`, `ProductionEdgeCaseTest`, `ExamineTest`); **depends on live assumptions listed in TESTING.md (V1–V8)** |
| `bbnors-runelite` adapter | type-checks and passes 38 unit tests against the RuneLite API: atomic per-tick `ClientSnapshot`, client-thread reads that report TIMEOUT / FAILED / UNAVAILABLE instead of defaults, examine marking; the Phase 2–4.1 code has not been run in the live client |
| `AwtComponentBackend` key delivery in `DISPATCH` mode | depends on the target component having keyboard focus (documented); not testable headless |
| `RobotBackend` | needs a display; not covered by automated tests |
| `CatmullRomPath` | correct and tested, but only C1: curvature (normal acceleration) steps at joins |
| `SimulatedGame` | complete as a fixture; limitations in SIMULATOR.md |
| `LabWindow` (Swing UI) | renderer and evaluator are tested; the UI interactions themselves are verified manually, not automatically |

## Experimental

| Component | Open question |
|---|---|
| All movement and timing **defaults** | uncalibrated assumptions; see MOVEMENT_DEFAULTS.md |
| `PathGenerators.wind` / `wind` preset | evaluation shows it is *straighter* than `standard` (median straightness 0.996); the decimation and spline fit remove most of the wobble |
| Overshoot model | plausible structure (overshoot, pause, correction), parameters not validated against data |
| `KeyMap` | US layout only |

## Known risks in the interaction API (open)

After Phase 4.1. Fixed items are listed in TESTING.md under the regression tables.

| Risk | Effect | Mitigation today |
|---|---|---|
| The stale-evidence rule assumes the server never answers on the click's own tick | if the live client ever shows an answer on that tick, a real answer is ignored (false NOT_VERIFIED) | only inventory / animation are folded, only from a coherent read still on the click's tick (Phase 4.2); interfaces are never folded; **live check V1** |
| Chat is judged by its own tick stamp | if the live client stamps the next tick's message with the old tick (event before the tick number moves), that message is ignored | messages are never proof, so this can only turn ACCEPTED into NOT_VERIFIED, never lose a VERIFIED; **live check V1** |
| A late answer to an *earlier* action, landing on a later tick and involving the *same* items or slots | **still counts as this action's proof** (not solved) | subject filter rules out other items; nothing rules out the same items: avoid issuing a new use-on on the same items until the previous one is resolved |
| Refusal detection is text-based (`Chat.REFUSAL_HINTS`) and not subject-scoped | an unrelated "You need..." during a use-on reads as a refusal (NOT_VERIFIED); a refusal without a known phrase is missed | production ignores refusal-like messages after the first item while production continues |
| Subject words match regular plurals only | "knives" does not match "Knife"; a success message naming neither item is ACCEPTED, not VERIFIED | inventory / interface proof does not depend on wording |
| `NpcService.interact` without an expectation (actions other than Talk-to / Bank) | an interface is only evidence: ACCEPTED, never VERIFIED | pass `NpcService.Expect`; flows also check their inventory expectations |
| Production counts a gain only when something else was consumed in the same observed step | production that consumes nothing, or a script poll gap over a tick that merges an unrelated gain into a real step, is mis-attributed | atomic per-tick changes in OSRS; polls every 50 ms |
| Inferred yields need one observed step per action | if two actions merge into one observed step (script thread stalled > 1 tick), an inferred-yield run ends PARTIAL instead of COMPLETED (safe direction) | pass `perAction` when known |
| "Make all" is COMPLETED only when a consumed material reaches 0 | leftovers too small for another action (e.g. 5 feathers + 5 shafts) give PARTIAL with "materials left" | conservative by design |
| Combat interruption is inferred from the health bar | a run stopped for another reason while the bar happens to show is called INTERRUPTED | live check V6 |
| Client-thread reads now throw `ClientUnavailableException` | a script that does not catch it fails the action (and counts toward the error budget) instead of carrying on with a made-up answer | intended; message says why; bridge counters in the diagnostic |
| Getters on different snapshot fields can still straddle a tick boundary | two separate calls may come from two ticks | each `ClientSnapshot` is whole; `GameReaction` re-reads its baseline when the tick moved |

## Not implemented

The server bridge (blocked until the server environment and authorization are confirmed; see
ROADMAP); calibration from recordings; footage analysis; a skills manager. (The official-client
adapter, web walking, chat and dialogue now exist; see Beta.)

## Out of scope

Hooks, injection, reflection or memory reading of the official OSRS client, and anti-cheat or
detection-evasion functionality (ARCHITECTURE §2).
