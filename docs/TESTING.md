# Testing

```bash
./gradlew test --continue          # all modules (bbnors-runelite downloads RuneLite from repo.runelite.net)
./gradlew :bbnors-api:test         # the interaction API
```

**312 tests** after deposit boxes, power mining and pickaxe replacement (2026-12-07; the
woodcutter reachability fix is `2e4a951`, 295 tests; Phase 4.2 is `2cdcbb7`, 284). **311 pass, 0
skipped, 1 known failure**: `MotionTest.betaTimingPeaksEarlierThanMinimumJerk` in
`bbnors-motion`, which the interaction-API work does not touch. A plain `./gradlew build` stops
on it, as it should. `./gradlew build -PskipKnownMotionFailure` excludes **exactly that one test
method** (it is not run, and Gradle does not report it as skipped); the other 18 motion tests
still run. `-x :bbnors-motion:test` is no longer recommended: it drops all 19 motion tests.

Evidence tiers: **simulator** = JUnit against `SimulatedGame`; **API/mock** = JUnit against
RuneLite API classes and proxy-mocked clients (no game running); **live** = recorded in a running
RuneLite client. Only the first two exist so far.

| Module | Tests | Status |
|---|---:|---|
| core | 8 | pass |
| motion | 19 | 18 pass, 1 known failure |
| engine | 28 | pass |
| api | 189 | pass (3 consecutive runs) |
| lab | 7 | pass |
| examples | 19 | pass (3 consecutive runs) |
| runelite | 42 | pass against the RuneLite API classes (API/mock, no live client) |

**What these tests prove and what they don't.** Everything in `bbnors-api` and `bbnors-examples`
runs against `SimulatedGame`. The adapter tests run against RuneLite API types with mocked
widgets and clients. **None of it shows the official client behaves the way the simulator
does.** The live-client checklist at the end of this file has **not been run** yet; until its
output is recorded, live behaviour is an assumption.

## Inventory

| Module | Class | Tests | What it covers |
|---|---:|---:|---|
| core | `CoreTest` | 8 | config parsing/validation/fallback, schema docs, event bus (supertypes, failure isolation, unsubscribe), RNG reproducibility and distribution moments, manual clock, geometry, ring-buffer log |
| motion | `PathAndTimingTest` | 9 | Bezier vs de Casteljau (degrees 1-10, 1e-7 px); analytic vs finite-difference P′, P″ for all path types; Catmull-Rom interpolation and C1 joins; arc-length accuracy and inversion (≤0.01 px); timing-law normalisation, monotonicity and derivatives; boundary conditions; beta(3,3) ≡ minimum-jerk; beta peak placement; Fitts values |
| motion | `MotionTest` | 10 | kinematic consistency (v, a vs finite differences, ∫v = L); every preset × 300 random cases: in-target, zero endpoint error, start exactness, duration bounds, sample continuity, no NaN; determinism; overshoot continuity; Fitts duration; stationary case; sampler end time; profile codec round trip and error reporting; invalid beta rejection; beta peaks earlier than minimum-jerk |
| engine | `InputEngineTest` | 7 | playback rate and tick grid, no duplicate events, in-target end; move+click ordering and hold bounds; typing with SHIFT and full release; untypeable characters rejected; camera KEYS convergence under ±25% rate error with simultaneous keys; DRAG and DIRECT modes; config problem reporting |
| engine | `InteractionManagerTest` | 9 | same-channel serialisation; disjoint channels concurrent; preempt lower priority; no preempt of higher priority; reject; reservation (no overtaking); cancel queued; cancelled key hold releases keys; failure propagation and channel release |
| engine | `TimingEngineTest` | 8 | wait success/timeout; `stableFor`; `resetWhile`; event wait without polling; manual scheduler ordering and fixed rate; real-time scheduler punctuality; timing-profile bounds and properties overrides |
| engine | `AwtComponentBackendTest` | 2 | real AWT event stream on a component: enter/move/press/release/click/drag/exit order, button and modifier masks, click suppression after movement; keys with SHIFT modifier and typed characters (`LISTENERS` delivery) |
| engine | `AdverseConditionsTest` | 2 | every profile under 0/4/12 ms scheduling jitter: in-target, ordered events; slow machine skips frames instead of stretching movements |
| api | `ActionTrackerTest` | 9 | action lifecycle (requested / executing / completed with result and duration), failures and cancellation, queued and nested steps, re-planning, stop gate, bounded history |
| api | `StatsAndChatTest` | 11 | unknown stats, combat level, boosts and drains, poison, XP table, chat marks / filters / bounded history, noted / stackable flags |
| api | `InterfacesAndDialogueTest` | 10 | generic interface discovery, widget trees, state-aware dialogue (NPC / player / options / level-up / input) |
| api | `SelectionAndProductionTest` | 9 | item selection and deselection, use-on, examine, Make-X production |
| api | `NpcServiceTest` | 9 | NPC service flows (tanner, shop, note exchanger) with before/after inventory verification |
| api | `ConditionsAndTimersTest` | 7 | XP / inventory / idle / object / HP / chat / interface conditions, timeouts that name the condition, tick and wall-clock timers |
| api | `GameReactionTest` | 8 | the shared "did the game react?" judgement: chat noise from players, refusals, animations already running, interface closing, walk cap, interrupts |
| api | `ReliabilityTest` | 16 | Phase 3 corrections, one previously wrong outcome per test (refusals, per-action counts, partial runs, level-up interrupts, timeouts, stale slots, dropped keystrokes, overflow...) |
| api | `WorkflowTest` | 5 | end-to-end workflows across several APIs, including failure and recovery |
| api | `ReviewRegressionTest` | 11 | Phase 4 pre-review regressions (see below) |
| api | `EvidenceModelTest` | 11 | Phase 4.1: use-on evidence vs proof, whole-word subject matching, stale evidence on the click's own tick, level-up box open before / during |
| api | `NpcAnswerTest` | 12 | Phase 4.1: NPC answers judged by `NpcService.Expect` (dialogue, shop, bank, production, other), delayed answers, dialogue already open, unrelated interfaces |
| api | `ProductionEdgeCaseTest` | 11 | Phase 4.1: variable yields, unrelated gains of the product, "make all" stopping with materials left, combat, failed (burnt) actions, nothing produced, early stop, known yields |
| api | `TickBoundaryTest` | 11 | Phase 4.2: the click-tick boundary with a scripted client (no simulator, no sleeps): the tick moving right after the tick check or right before the inventory read, answers on the first new tick or several ticks late, unrelated answers, click-tick changes, repeated polls, interfaces and chat published ahead of the tick |
| api | `ExamineTest` | 4 | Phase 4.1: the marked examine answer, not the first game message; unmarked clients give unconfirmed text |
| api | `ScriptCompilerTest`, `ScriptStorageTest`, `ScriptLabSimulationTest` | 7 + 6 + 6 | Script Lab: compiling scripts from source, storage, running them against the simulator |
| api | `PathFinderTest` | 3 | optimized A* equals reference cost on 200 random maps with legal steps; no corner cutting, adjacent goals; unreachable + reuse safety |
| api | `ScriptRegistryTest` | 3 | manifest metadata, fresh instances per `create`, duplicate ids rejected, helpful unknown-id error |
| api | `SimulationIntegrationTest` | 7 | bank open/close via menu or left click; walking through a fence gap; equip from inventory; tick cache hit/miss accounting; full woodcutter script deterministic across runs with every press released; runner FAILED after repeated errors; threaded runner stop |
| lab | `LabTest` | 7 | headless rendering with series colours present; palette cap enforced; export artefacts; JSON escaping; harness + full benchmark suite smoke run; evaluator recovers exact Fitts constants with randomness off; paired evaluation of presets (identical scenarios, 100% in target/continuity, precise slower and tighter than fast) |
| examples | `ExamplesTest` | 6 | ServiceLoader discovery; woodcutter banks across 3 seeds; chicken fighter (moving targets) attacks and loots across 2 seeds; shipped example config files load; the `api-smoke` and `interface-probe` scripts run against the simulator |
| runelite | `AdapterIntegrationTest` | 12 | snapshotting, liveness, refresh, idle tracking, collision copy, widget search, the client-thread bridge (mocked client); Phase 4.1: live reads throw instead of defaulting, the empty snapshot, immutability, readers on other threads see one tick, examine marking |
| runelite | `ClientThreadBridgeTest` | 10 | Phase 4.1: successful reads, legitimate false / empty / null answers, timeouts, late answers dropped, failures with their cause, closed and rejecting bridges, inline reads, diagnostic text |
| runelite | `RuneLiteInterfacesTest` | 9 | widget-tree reading against proxy-mocked interfaces: mount-point roots, sparse dynamic children, dynamic leaves, probe fallback, hidden state, clickability heuristic, the diagnostic report |
| runelite | `ChatTypeTest` | 3 | which RuneLite chat types count as GAME (broadcasts and the welcome message do not) |
| runelite | `HighlightRulesTest`, `ShapeUtilTest` | 3 + 2 | overlay highlight rules, shape geometry |
| examples | `DocSnippetsTest` | 1 | the code samples in SCRIPTING.md compile, register and run |

## Scenario coverage (requirement: "different conditions")

| Condition | Where |
|---|---|
| Every movement profile, random start/target sizes | `MotionTest`, `AdverseConditionsTest` |
| Scheduling jitter / slow machine | `AdverseConditionsTest` (jittery clock) |
| Camera rate miscalibration (0.8×, 1.0×, 1.25×) | `InputEngineTest` |
| Moving targets | `ChickenFighter` example test (wandering NPCs) |
| Off-screen targets requiring camera + walking | woodcutter scenarios |
| Concurrency, preemption, cancellation | `InteractionManagerTest` |
| Script errors, stop from another thread | `SimulationIntegrationTest` |
| Multiple seeds | examples, integration tests |
| Unrelated chat, inventory changes, interfaces and animations during an action | `GameReactionTest`, `ReviewRegressionTest` |
| A click the server never answers | `ReviewRegressionTest` (`ignoreNextServerResponse`) |
| Level-ups, partial exchanges, refusals, dropped keystrokes, stale slots | `ReliabilityTest`, `NpcServiceTest` |
| Stop requested mid-action | `GameReactionTest`, `ReliabilityTest`, `ActionTrackerTest` |

## Regression tests from the Phase 4 pre-review (`ReviewRegressionTest`)

Each was written first and failed against `a734f52` (except the NPC guard, which already passed),
then passes with the review's changes.

| Test | Defect it pins |
|---|---|
| `unrelatedGameMessagesDoNotVerifyAUseTheGameIgnored` | any game message (pet, ring, timer) during a use-on made it VERIFIED |
| `unrelatedMessageBeforeTheRealResponseIsNotTheEvidence` | noise arriving first became the "evidence" in the detail |
| `unrelatedMessagesDuringTheWalkToAnNpcDoNotVerifyTheUse` | noise during the walk verified a use the game then refused |
| `aMessageNamingTheItemsStillCounts` | (guard) a message naming the items still verifies |
| `unrelatedInventoryChangeDoesNotVerifyAUse` | any inventory change (coin pouch, late yield) verified a use-on |
| `levelUpBoxFromAnEarlierActionIsNotAReaction` | the level-up box counted as the game's answer |
| `blockAnimationWhileBeingHitDoesNotVerifyAUse` | a block animation while being hit counted as a reaction |
| `npcAnswerIsJudgedByTheInterfaceNotByNoise` | (guard) NPC answers are judged by the interface, not by chat |
| `unrelatedRefusalLookingMessageMidRunDoesNotEndProduction` | a "You need..." message mid-run ended production early (PARTIAL while still producing) |
| `allAtOnceProductionWithAKnownYieldIsCompleted` | an all-at-once producer (tanner) could not be reported COMPLETED |
| `allAtOnceProductionWithAnInferredYieldSaysTheYieldIsUnconfirmed` | the same run said "1 of 5 actions done" with no hint why |

Simulator test hooks added for these: `ignoreNextServerResponse()`, `showLevelUp(Skill)`,
`setPlayerHealthBar(double)`.

## Regression tests from Phase 4.1

Every test below was run against the Phase 4 code (`a734f52` + the Phase 4 diff, with only the new
simulator hooks added); both are now committed in `a35f999`. "Failed before" means it reproduced a defect there; "guard" means it
already passed and pins behaviour that must not regress; "new API" means it needs a 4.1 addition
and could not run before.

| Test | Before 4.1 | Defect or behaviour |
|---|---|---|
| `EvidenceModelTest.aMessageNamingTheItemsWithoutProofIsAcceptedNotVerified` | failed | a message naming the items (not a success) made a use-on VERIFIED |
| `EvidenceModelTest.anAnimationWithoutProofIsAcceptedNotVerified` | failed | an unrelated animation (an emote) made a use-on VERIFIED |
| `EvidenceModelTest.anUnrelatedMessageContainingTheItemNameInsideAWordDoesNotCount` | failed | "catalogue" matched "log" (substring matching) |
| `EvidenceModelTest.subjectWordsMatchWholeWordsSingularOrPlural` | failed | same, at the word-matching level |
| `EvidenceModelTest.anEarlierActionsAnswerOnTheClicksOwnTickIsStale` | failed | an earlier action's answer landing on the click's own tick verified the new use |
| `EvidenceModelTest.evidenceFirstThenProofIsVerifiedByTheProof` | new API | a message is evidence; the inventory change that follows is the proof |
| `EvidenceModelTest.aRealAnswerOnTheNextTickStillCounts`, `proofStillVerifiesAfterAnEarlierMessage`, three level-up tests | guard | real answers still verify; the level-up box never does |
| `NpcAnswerTest.anUnrelatedInterfaceDoesNotVerifyTalkTo` | failed | the tanning interface opening verified "Talk-to Phials" |
| `NpcAnswerTest.aDialogueAlreadyOpenMustChangeToCount` | failed | with a dialogue already open, the NPC's real answer was NOT_VERIFIED |
| `NpcAnswerTest.theExpectedDialogueVerifiesTalkTo`, `anExpectedShopVerifiesTrade`, `withoutAnExpectationAnInterfaceIsEvidenceNotProof`, `theWrongKindOfInterfaceIsNotProof`, `otherIsAnExplicitChoiceForAnyInterface` | new API | `NpcService.Expect` |
| `NpcAnswerTest.aDelayedAnswerAfterAWalkStillVerifies`, `aDialogueAlreadyOpenThatNeverChangesIsNotProof`, `aLevelUpBoxDuringTalkToIsNotTheAnswer` | guard | |
| `ProductionEdgeCaseTest.variableYieldsDoNotCompleteEarly` | failed | a double-yield action made the run COMPLETED one action early |
| `ProductionEdgeCaseTest.anUnrelatedGainOfTheProductIsNotCounted` | failed | 15 shafts from elsewhere were counted as production and ended the run early |
| `ProductionEdgeCaseTest.allModeThatStopsWithMaterialsLeftIsNotCompleted` | failed | "make all" that stopped with 4 logs left was COMPLETED |
| `ProductionEdgeCaseTest.stoppingWhileUnderAttackIsAnInterruption` | failed | combat stopping production was PARTIAL, not INTERRUPTED |
| `ProductionEdgeCaseTest.failedActionsAreReportedNotHidden`, `startedButNothingProduced` | failed | actions that used materials and made nothing (burnt) were not reported |
| `ProductionEdgeCaseTest.allModeThatUsesUpTheMaterialsIsCompleted`, `stoppingShortOfTheQuantityIsPartial`, `aKnownYieldStillCompletesInOneStep` | guard | |
| `ExamineTest.anUnrelatedMessageArrivingFirstIsNotTheExamineText` | failed | examine returned "Your ring of recoil has shattered." |
| `ExamineTest.noAnswerIsNotVerifiedEvenWithOtherMessagesAround` | failed | with no examine answer at all, an unrelated message was VERIFIED as the text |
| `ExamineTest.aClientThatCannotMarkExamineAnswersGivesUnconfirmedText` | new API | unmarked clients: ACCEPTED, never VERIFIED |
| `ExamineTest.theExamineAnswerIsVerified` | guard | |
| `AdapterIntegrationTest.readersOnOtherThreadsAlwaysSeeOneTicksData` | failed (getter reader) | on the Phase 4 adapter, a reader using getters with a tick check saw 96,000–274,000 torn reads per run (e.g. "tick 1001 with 2 NPCs"); 0 now |
| `AdapterIntegrationTest.liveReadsWithoutAnAnswerThrowInsteadOfReturningDefaults` | new API | a stuck client thread made `selectionActive()` false, `menu().isOpen()` false, slots "not visible" |
| `ClientThreadBridgeTest` (9) | new API | explicit read outcomes; `aLateAnswerAfterTheTimeoutIsDropped` also caught a 4.1 gap during development: a timed-out read still ran later on the client thread |
| `AdapterIntegrationTest.beforeTheFirstSnapshotNothingIsMadeUp`, `aSnapshotCannotBeChangedAfterPublication`, `examineAnswersAreMarkedAndForgottenWithTheChatBuffer` | new API | |

**One existing expectation changed on purpose:** `AdapterIntegrationTest.bridgeRunsOnTheClientThreadAndFallsBackWhenItIsStuck`
asserted that a stuck client thread returns the caller's fallback value. That fallback is the
defect Phase 4.1 removes. The test is now `...AndReportsATimeoutWhenItIsStuck`: the same time bound
(gives up in under 2.4 s, never blocks), but it must report TIMEOUT instead of producing a value.

**Simulator changes for realism** (both kept every existing test passing): an NPC or object
action next to the player now answers on the next tick instead of the click's own tick, and so
does examine. New test hooks: `onLeftPress`, `setProductionYields`, `failNextProductions`,
`interruptProduction`, `setMarksExamineMessages`.

## Regression tests from Phase 4.2

Run against the committed `a35f999` code (extracted with `git archive`) before the fix.

| Test | On `a35f999` | Defect |
|---|---|---|
| `TickBoundaryTest.tickAdvancesImmediatelyAfterTheTickCheck` | failed | **the tick-boundary race**: `now()` read the tick (still the click's), then the state separately; a tick published in between put the real answer into the "stale" baseline and it was never reported |
| `TickBoundaryTest.tickAdvancesImmediatelyBeforeSnapshotAcquisition` | failed | same race, the tick moving just before the inventory read |
| `TickBoundaryTest.anInterfaceShownByAClientEventBeforeTheTickMovesIsNotFolded` | failed | interfaces (published by client events, ahead of the tick number) were folded into the baseline on the click's tick: a real answer lost |
| `TickBoundaryTest.chatIsJudgedByItsOwnTickStamp` | failed | the chat position was folded on the click's tick, so a message stamped with the next tick was lost |
| `TickBoundaryTest` (7 others) | passed | guards: first-tick and late answers, unrelated answers, click-tick changes stay stale, repeated polls keep evidence and proof, level-up box, interfaces open at the press |
| `NpcAnswerTest.anUnrelatedInventoryChangeDoesNotHideTheNpcsAnswer` | failed | `NpcService` only looked at interfaces when `now()` reported INTERFACE; any inventory change outranked it and hid the NPC's dialogue for the rest of the wait |
| `NpcAnswerTest.noExpectedCategoryIsSatisfiedByAnotherCategory` | passed | guard: DIALOGUE, SHOP, BANK vs a production interface; PRODUCTION vs a dialogue |
| `ProductionEdgeCaseTest.twoActionsSeenAsOneStepDoNotOverstateCompletion` | passed | guard: 2 actions (15 + 30) are not 3 actions of 15 |
| `ProductionEdgeCaseTest.makeAllInterruptedByCombatIsNotCompleted` | passed | guard |
| `ClientThreadBridgeTest.closingFailsWaitingReadsAtOnceAndTheirWorkNeverRuns` | failed | `close()` only stopped new reads: a waiting read blocked until its timeout and reported TIMEOUT, and its queued work could still run after shutdown |

**Known, not solved** (documented in STATUS): a late answer to an earlier action on the *same*
items or slots, arriving on a later tick, still counts as proof; chat is judged by its tick stamp,
which assumes the client stamps it with the tick it belongs to (live check V1); a read that
times out *while* already running on the client thread completes there and its answer is dropped.

## Reachability fix (2026-12-06)

Reported in the live client: the woodcutter sometimes opened a nearby trapdoor or door instead of
the gate in the way, and kept clicking a tree the game answered "I can't reach that!" for.

| Test | On `2cdcbb7` | Defect |
|---|---|---|
| `ReachabilityTest.theGateThatBlocksTheWayIsOpenedNotANearbyTrapdoor` | failed: opened `[Trapdoor, Gate]` | doors chosen by name *containing* "door" (so "Trapdoor") and straight-line detour, not by whether they block the way |
| `ReachabilityTest.noDoorIsOpenedWhenTheWayIsAlreadyClear` | failed | a door was opened although the way round was open |
| `ExamplesTest.woodcutterIgnoresAFencedInTree` | failed: 0 logs in 60 loops | trees chosen by straight-line distance: stuck on a fenced-in tree |
| `ExamplesTest.woodcutterSkipsATreeTheGameSaysItCannotReach` | failed: 0 logs in 60 loops | "I can't reach that!" ignored: the same tree clicked forever |
| `ReachabilityTest` (5 others), `AdapterIntegrationTest.wallFlags…`, `…Footprint…` | new API | walking distance, skipping marked targets, the message, walls between tiles, multi-tile footprints |

Not live-validated: RuneLite's footprint (`getSceneMinLocation`, `sizeX/Y`) and wall flags are used
as documented by the API; check in game that trees next to fences are skipped or reached correctly.

## Combat reachability and the miner (2026-12-06)

| Test | On `2e4a951` | What it checks |
|---|---|---|
| `ExamplesTest.chickenFighterIgnoresAPennedInChicken` | failed: about 30 "I can't reach that!" in 150 loops | chickens picked by straight-line distance, so a fenced-in one kept being clicked |
| `ExamplesTest.minerMinesOnlyTheChosenRockAndBanksItKeepingThePickaxe` | new script | seeds 1-3: a full load of copper banked, tin next to it never mined, pickaxe kept |
| `ExamplesTest.minerSkipsARockTheGameSaysItCannotReach` | new script | the refused rock is skipped, other copper mined |
| `ExamplesTest.minerIgnoresAFencedInRock` | new script | the fenced-in rock is never clicked |
| `ExamplesTest.minerStopsWithoutAPickaxe` (now `...Anywhere`) | new script | stops cleanly, nothing mined |
| `ExamplesTest.rimmingtonMineIsOnTheWalkingWebFromDraynorBank` | new web road | a web route exists both ways |

GoblinBurier uses the same code as ChickenFighter, but the simulator has no goblins, so it has no
test of its own. The simulator gained rocks (`addRock`, one ore then "Rocks" for 8 ticks) and
NPC indexes; `Walking.markUnreachable` now follows an NPC by its index rather than its tile.

Not live-validated: the Rimmington mine tile (2977, 3240) and the road to it are approximate; the
rock names ("Copper rocks", ...) are the OSRS object names.

## Deposit boxes, power mining, pickaxe replacement (2026-12-07)

| Test | What it checks |
|---|---|
| `DepositBoxTest` (6) | open the nearest box / at a place (walks there), close; deposit 5 then all; all-except keeps the pickaxe; deposit-inventory; nothing happens while closed; unsupported amounts refused |
| `ExamplesTest.depositBoxMinerStoresFullLoadsInTheDepositBox` | seeds 1-2: a full load of copper stored via the box, pickaxe kept, box closed |
| `ExamplesTest.powerMinerDropsTheOreAndKeepsMining` | more than one inventory mined, nothing banked, ore on the ground, pickaxe kept |
| `ExamplesTest.aBrokenPickaxeIsSwappedForOneFromTheBank` | all three modes: withdraws and wields the bank's pickaxe, banks the broken one, mines again |
| `ExamplesTest.aPickaxeAboveYourMiningLevelIsSwappedForOneYouCanUse` | rune pickaxe at Mining 1: banked (not dropped), bronze wielded |
| `ExamplesTest.minerStopsWithoutAPickaxeAnywhere` | none held, none in the bank: stops cleanly |
| `AdapterIntegrationTest.theDepositBoxIsInterfaceGroup192...` | `KnownInterface.DEPOSIT_BOX` = `InterfaceID.BANK_DEPOSITBOX` (192); every known interface maps |

The simulator gained a deposit box (object "Bank deposit box", window group 192 with
Deposit-1/5/10/All ops and a "Deposit inventory" button), `addToBank`, wieldable pickaxes and the
"You need a pickaxe..." message.

Not live-validated: that the real deposit box's item components carry the Deposit-N / Deposit-All
options and its button the "Deposit inventory" option (if not, the miner logs what the window
shows); the Port Sarim deposit box tile (3045, 3235) and its road are approximate.

## Setup script

`scripts/setup-windows.ps1` has no automated test in the build. Its clone-update step was
exercised with PowerShell 7.4 against throwaway git repositories (clean / behind, uncommitted
changes, local commits, another branch, `-NoUpdate`, `-ForceReset` with stash and branch
backup, both flags, unreachable origin, already up to date). It has not been run under Windows
PowerShell 5.1 in this review.

## Notes

- Tests run in headless AWT mode; Swing UI interaction is verified manually (see
  MOVEMENT_VISUALIZATION.md); the renderer itself is tested.
- Timing-sensitive tests use virtual clocks; only `InteractionManagerTest`,
  `realTimeSchedulerFiresOnTime` and the threaded-runner test use real time, with generous
  bounds.

## Live-client validation checklist (not run)

To be run by hand in RuneLite, in this order; record the exact console / diagnostic output for
each. Nothing here has been run. Stage A and B are the original L1–L11 list (see the Phase 3
acceptance report); V1–V8 cover the assumptions Phase 4.1 added.

**Stage A (read-only):** L1 deselection, L2 amount prompt, L3 option menus, L4 production labels,
L5 clickability, L8 interface roots match (`interface structure ... OK`), L10 broadcasts are not
GAME.

**Phase 4.1 checks:**

| # | Check | How | Pass if |
|---|---|---|---|
| V1 | The server never answers on the click's own tick | run `api-smoke` / a use-on (knife on logs) a few times | use-on results are VERIFIED with "interface opened" / "inventory changed"; none fail with only "stale change on the click's own tick" while the game visibly answered |
| V2 | Bridge reads report problems instead of defaults | Adapter Diagnostic: read the `client-thread bridge:` line; then minimise or drag the window while a script runs | normal play: `timeout 0, failed 0`; while frozen: actions fail with "client thread did not answer within 1500 ms", not "nothing selected" / "not visible" |
| V3 | Snapshots are whole | normal play with the diagnostic on; any script | no change expected; watch for errors mentioning the snapshot; `idleTicks`, run energy and the inventory still update every tick |
| V4 | Examine answers are marked | examine an inventory item, an NPC and an object (e.g. with `interface-probe` or a one-line script calling `inventory().examine`) | `examine()` is VERIFIED with the item's own text; with chat spam around, still the right text |
| V5 | NPC answers by category | `services().flow(..).interact("Banker", "Talk-to")` and `.interact("Shop keeper", "Trade", Expect.SHOP)` | Talk-to: VERIFIED "dialogue interface opened [..]"; Trade with SHOP: VERIFIED "shop interface opened"; Trade without an Expect: ACCEPTED |
| V6 | The health bar shows when being hit, and is hidden otherwise | Diagnostic `health()` of the local player, idle vs being attacked | -1 when idle; 0..1 while hit; a production run stopped by an attack is INTERRUPTED |
| V7 | Production consumes and produces on the same tick | fletch arrow shafts (Make 5, Make All) with the knife | COMPLETED with 75 shafts / "make all" COMPLETED when the logs run out; no "appeared with nothing consumed" note |
| V8 | The level-up box group | trigger a level-up during production | production INTERRUPTED; a use-on right after it is not verified by the box |

**Stage B (only after Stage A and V1–V8 pass):** L6 level-up interrupts, L7 partial exchanges,
L9 walk cap, L11 scrolled lists.
