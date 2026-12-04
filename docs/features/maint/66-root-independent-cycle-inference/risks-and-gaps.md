---
id: "MAINT-66-RISKS"
title: "Risks & Gaps"
type: "risk"
parent_id: "MAINT-66"
folders:
  - "[[features/maint/66-root-independent-cycle-inference/requirements|requirements]]"
---

# MAINT-66: Risks & Gaps

## Verdict
Parked after two Step 9 review rounds (both FAIL). The canonical view (c1) is root-independent, but
it costs an extra cycle build that nothing is shown to recover: luals' cold regression comes from
cycle rebuilds that visitor work ([[MAINT-68]]) will not remove, and the way [[MAINT-70]] would
recover the edit share (not re-closing the cycle after an edit) breaks c1's own guarantee, since the
edited member would then read the canonical member's final snapshot rather than its partial one.
Cancelled root builds also leave non-canonical products cached. "design §…" below refers to the
unreviewed draft kept with the prototype diffs in `~/.cache/claude-scratch/maint-66/drafts/r2/`.

## Overview
Two answers to "what does a cycle member report" were prototyped at `7ea2620f`. The prototype diffs
are in `~/.cache/claude-scratch/maint-66/` and on no branch. They carry `Cut66` mode switches
(`-Pm66mode=<mode>`) and counters that do not ship.

- **Self-rooted view (P2).** Each file reports the build of itself with nothing cached. It is correct
  but makes every factoryplanner file a cold miss (DR-04). Not adopted.
- **Canonical view (c1).** Every member reports the view built from the member with the smallest URL
  (design). It is root-independent on every fixture and probed member (DR-06). Its cost is one extra
  cycle build per read that closes a cycle at a non-canonical member (DR-08). **Prototyped, not adopted.** The final
  prototype is `prototype-c1r2.diff`.

## Critical Risks

### Risk 1.1: Cycle cost rises, mostly after edits
- **Description**: a read that closes a cycle at a non-canonical member builds the cycle a second
  time under the canonical member (design §3.3 step 3). After an edit this recurs whenever the edited
  member's rebuild closes the cycle again. Measured per member and attributed in DR-08.
- **Impact**: Medium. The release gate counts misses. Against base, a sweep has 5 to 23 more edit
  misses and 14 to 22 more edit timeouts; cold misses stay within ±1 per member.
- **Mitigation**: ceilings in MAINT-66-08 stop the cost from growing unnoticed. The edit share is
  handed to [[MAINT-70]] as a new baseline (its requirements, "Baseline after MAINT-66"): re-verifying
  a stale member's cycle reads instead of rebuilding it stops the cycle closing again. The luals
  cold rise belongs to `compiler.lua`, already a [[MAINT-68]] miss, and MAINT-70 does not recover it.

### Risk 1.2: A cut whose target is off the visible stack
Under `LuaTypeSourceRecorder.isolated` (MAINT-67 re-verification), a file can be in progress while
its frame is hidden. The design records no cut then (design §3.1 steps 2 and 3). The final prototype
counted such cuts as `cut.offstack`; the counter never fired in `sweep-r2a`, `sweep-r2b` or
`probe-r2-c1`. Low.

### Risk 1.3: opensmce's root probe is intermittent without any cycle activity
- **Observed**: `exportDiffer=12`, under the `Game/` classes and `RootScene.lua`, in 2 of 7 probe
  runs (P1 and c1's `probe-c2`; `probe-c2` also had `untaintedDiffer=18`). The other five (`off`,
  `p2b`, `p2c`, `c1a`, `r2-c1`) gave 0 in every column.
- **Why it is not this item's mechanism**: opensmce's runs report `cut=33` and no
  `cut.effective`: 33 cuts anchored and none reached a target, so no cycle closed.
- **Status**: TC 9 excludes opensmce from its pass condition. The cause is not established.

### Risk 1.4: A suppressed `Rebuild` leaves a member non-canonical
- **Description**: during the canonical build, a `Rebuild` met for a member already being rebuilt is
  discarded (design §3.3 Bound). That member keeps the canonical build's view, which may differ from
  the view of a member with a still smaller URL that the first build did not reach.
- **Measured** (counter `c1.suppressed`): `sweep-r2a` blinkcmp 2, snabb 1; `sweep-r2b` blinkcmp 2,
  factoryplanner 1. The root probe found no differing file on blinkcmp or factoryplanner (DR-06).
- **Impact**: Low. No observed root dependence; MAINT-66-06 states the exception.

### Risk 1.5: Readers on other threads
- **Description**: snapshots and `CachedAnswer`s are shared. A thread B that reads a product of
  thread A's open cycle does not join it: `propagateCut` checks only B's stack. B's own products
  then keep A's non-canonical intermediate view until their own invalidation. A's close clears the
  members' slots and drops the cycle's answers, so later reads on any thread see the canonical view.
- **Why it is accepted**: the base caches the same intermediate products as final for every thread
  and never replaces them; c1 narrows that to products B derived while A's cycle was open. No
  publication step is added. `dropAnswers` removes under `synchronized(map)`, as every other writer.
- **Impact**: Low. MAINT-66-01 is stated per reading thread (requirements NFR). Not measured: the
  sweep and the probe are single-threaded.

### Risk 1.6: Members are found again by URL
The prototype held `PsiFile`s in its thread-local state; the design holds URLs and resolves them with
`VirtualFileManager.findFileByUrl` and `PsiManager.findFile` (design §3.3 step 3). Light-fixture
files have `temp:///src/…` URLs, which `TempFileSystem` resolves. TC 1 to TC 8 at Phase 2 are the
check; a URL that no longer resolves skips that member, and a missing canonical file falls back to
`forFile(psiFile)`.

## Design Gaps

### Gap 2.1: `LuaTypeReference.memoizedAnswer` is a fourth answer store
`LuaTypeReference.kt:43` memoizes a resolved type with its `SourceFrame` per reference object, outside
the three caches `dropAnswers` clears. The prototype counted its tainted hits (`typeref.tainted`): 0
on every probed member. Left as is.

## Technical Debt & Future Work
- `globalCache` is keyed by name alone, but `doResolveGlobal` excludes the reading file. A global's
  cached answer may depend on which file read it first, even outside a cycle. Seen in code only.
- `LuaTypeFingerprint` gives an opaque type a new serial on each call. A probe that compares answers
  must fingerprint twice and drop the keys whose digests differ (design §3.5 step 6).

## Pre-Implementation De-risking Tasks

| ID | Action | Resolves | Status |
|----|--------|----------|--------|
| DR-01 | Base sweep figures at `7ea2620f` | baseline | done |
| DR-02 | P2 on fixtures, with mutations | P2 correctness | done |
| DR-03 | P2 root probe | P2 correctness | done |
| DR-04 | P2 cold cost | P2 cost | done: infeasible |
| DR-05 | c1 without the `isSnapshotUnderConstruction` cuts | design §3.4 | done: dropped |
| DR-06 | c1: fixtures, mutations, root probe, sweeps | the design | done: adopted |
| DR-07 | c1: unit suite and `-PwithCorpus` | MAINT-66-09 | done |
| DR-08 | Where c1's cost comes from; ceilings | MAINT-66-08, Risk 1.1 | done |

### DR-01: Base
Source: MAINT-71 DR-01's sweeps at the same HEAD, `~/.cache/claude-scratch/maint-71/runs/base1` and
`base2`.

| Run | Misses | Edit | Cold | Timeouts |
|---|---|---|---|---|
| base1 | 167 | 129 | 38 | 75 |
| base2 | 158 | 117 | 41 | 75 |

At the base, the root probe (`-Pm66mode=off`) finds three files whose findings or export depend on
the root: blinkcmp `luasnip.lua` (findings), factoryplanner `SimplexTableau.lua` (findings) and
tntmetrics `metrics/init.lua` (export).

### DR-02 to DR-04: P2 (self-rooted view)
**Correctness.** P2 made BUG-102 §1.3 give a = b = `[64,70 NUM]` in both orders. BUG-102 §1.3 states
three findings for that fixture; every run here measured two. P2's root probe found 0 differing files
on six members.

**Cost.** factoryplanner's cold total went from 4653 ms to 199037 ms: 124 of 124 files cold misses,
3063 builds. Building every factoryplanner file self-rooted at the base takes 221 s, so the cost
belongs to the semantics, not the mechanism. P2 also produced a `CachedValue` non-idempotence error:
it added `EVER_CHANGED` only when a build was cut, so one file's dependency list had 3 entries on one
path and 4 on another. The design keeps the dependency list one shape on every path.

### DR-05: The `isSnapshotUnderConstruction` cuts
The first c1 prototype gave `LuaMemberResolution.kt:172`, `LuaColonCallResolution.kt:56` and
`LuaNameReference.kt:65`, `:77` a `reportCut`. They fired (gitsigns `site.nameref65=159`) but no
probe or sweep counted one reaching a target, and no light fixture reaches them. The final prototype
gates them off; its fixtures, mutations, probe and sweeps below are measured without them.

### DR-06: c1 (canonical view)
**Fixtures** (`Maint66CycleProbeTest`, whose files match the requirements' fixtures):
- `fx-r2-c1` matches requirements TC 1 to TC 8 exactly.
- `fx-r2-off` (base) gives TC 2, 4, 5 and 6 red, TC 1, 3, 7 and 8 green. Base `t`-first builds
  `[package, m, k, t]` and reports t = `[87,93 NUM]`, m = `[]`.

**Mutations**, each run once and compared with the c1 fixtures:

| Mode | Mutation | Changed output |
|---|---|---|
| `c1-nrd` | no rebuild | b-first a=`[]`, b=`[64,70]`; e2-first a=`[]`, b=`[64,70]`; t-first builds `[package, m, k, t]`, t=`[87,93]` |
| `c1-nrdrop` | no answer drop at a canonical root | a-then-e e=`[]` |
| `c1-kg` | no `asFreshRoot` | e2-first a=`[]`, b=`[64,70]` |
| `c1-ngc` | re-entrancy guards report no cut | e2-first a=`[]`, b=`[64,70]` |
| `c1-ndm` | door target not mapped to a file frame | e2-first a=`[]`, b=`[64,70]` |
| `c1-nprop` | no propagation | t-first builds `[package, m, k, t, t, m]` |

**Root probe** (`probe-r2-c1`):

```
test -PwithSnapshotSweep -PwithRootProbe -Pm66mode=c1 --rerun --no-build-cache
```

| Member | Findings / export differ | Untainted reads differ | Cold ms | Reverse cold ms / misses / max |
|---|---|---|---|---|
| gitsigns | 0 / 0 | 0 of 2994 | 8236 | 3242 / 3 / 708 |
| blinkcmp | 0 / 0 | 0 of 3494 | 4586 | 1578 / 1 / 633 |
| opensmce | 0 / 0 | 0 of 2721 | 4313 | 3170 / 3 / 803 |
| factoryplanner | 0 / 0 | 0 of 2082 | 4586 | 7430 / 1 / 5982 |
| tntmetrics | 0 / 0 | 0 of 407 | 307 | 176 / 0 / 117 |
| tntcrud | 0 / 0 | 0 of 1277 | 761 | 289 / 0 / 136 |
| tntqueue | 0 / 0 | 0 of 376 | 575 | 159 / 0 / 137 |

- factoryplanner has one cycle of 62 members. In reverse order the first read builds it and rebuilds
  it under the canonical member: 192 builds, against 130 in sweep order.
- Without `asFreshRoot` (run `probe-c1a`), blinkcmp's `luasnip.lua` differs in findings: TC 9's red.

**Sweeps**, each full. c1a/c1b ran the first prototype (with the DR-05 cuts); r2a/r2b the final one.

| Run | Misses | Edit | Cold | Timeouts |
|---|---|---|---|---|
| c1a | 181 | 140 | 41 | 97 |
| c1b | 175 | 134 | 41 | 95 |
| r2a | 179 | 140 | 39 | 95 |
| r2b | 176 | 134 | 42 | 89 |

Cold misses stay in base's range to within ±1 per member.

### DR-07: Unit suite and corpus under c1
Commands: `test -Pm66mode=c1 --rerun --no-build-cache` and
`test -PwithCorpus -Pm66mode=c1 --rerun --no-build-cache`.

- Final prototype (`suite-r2-c1`): 4006 tests, 3 failures, all expected. Two are prototype-only
  probe methods whose assertions expect P2; the third is the assertion below.
- No `-PwithCorpus` baseline test fails (first prototype).
- One existing assertion changes, in
  `TypeElevenDr14InProgressTest.testTheInProgressFixtureIsRejectedByTheRescuedGlobalAndNotByAnAbsence`:

  ```
  expected:<[]> but was:<[global:InnerSeed]>   (innerFrame.absences)
  ```

  - `inner.lua` and `outer.lua` form a cycle, and `inner.lua` has the smaller URL, so it is canonical
    and rebuilt as its own root. Its view meets the `InnerSeed` global guard, so the frame holds an
    absence. Its `urls` now also list `temp:///src/p.lua`.
  - The test's other two assertions still hold: `rescuedGlobals` contains `global:OuterSeed`, and
    `inProgressHits` is not empty.
  - TYPE-11 design §3.3 step 4 and step 7 now both reject the pin, which is conservative.
    Implementation-plan Phase 4 updates the test and `TypeElevenIncompleteFrameDecisionTest`'s KDoc.

### DR-08: Where c1's cost comes from
**Mechanism.** A read that closes a cycle at a non-canonical member builds the cycle again under the
canonical member. After an edit, the edited member rebuilds rooted at itself and, when that closes
the cycle again, the cycle is rebuilt once more. Edit builds roughly double on the affected members:
luals 50/52 → 112/114, snabb 47/47 → 93/99 (base1/base2 → r2a/r2b).

**Harness amplification.** The sweep edits `temp://` copies of corpus files, and module resolution
mixes them with the on-disk `file://` copies. `"file:" < "temp:"`, so a canonical member is always
an on-disk file and an edited copy is never canonical. An IDE edit to an on-disk member that is
canonical costs nothing extra.

**Not avoidable in the design.** Two cheaper variants were measured and dropped:
- Building a stale member's last canonical member first: fewer timeouts but more misses (luals edit
  misses 9 → 17).
- Stopping the module fallback at a candidate in progress: no change.
The extra build is the price of a fixed member, at most one per affected read (MAINT-66-06).

**Per member**, misses present in both r2 sweeps and in neither base, by owner from the sweep's
`verdict.txt`:

| Member | Edit misses (base1/2 → r2a/b) | Timeouts | Cold total ms | New misses, owner |
|---|---|---|---|---|
| luals | 6/7 → 8/9 | 3/3 → 8/8 | 9841/10154 → 13587/15483 | 4 edit, MAINT-68 |
| factoryplanner | 76/74 → 81/77 | 69/68 → 80/74 | 7118/5854 → 6984/5178 | 3 edit, MAINT-70 |
| blinkcmp | 4/3 → 6/6 | 0/0 → 0/0 | | 2 edit, MAINT-70 |
| snabb | 5/5 → 6/7 | 0/0 → 4/3 | | 1 edit, MAINT-70 |
| gitsigns | 3/2 → 4/4 | 0/0 → 0/1 | | 1 edit, MAINT-70 |
| awesome | 1/1 → 2/2 | | | 1 edit, MAINT-70 |
| differ | | | | 1 edit, MAINT-70 |

Two base misses are gone in both r2 sweeps (`differ/lua/differ/git/init.lua` and `luals/script/vm/operator.lua`, both edit).
The luals cold rise is `script/vm/compiler.lua` (9.7 s → about 15 s, 110 → 163 builds), already a
MAINT-68 cold miss.

**Ceilings** (MAINT-66-08), the maxima over c1a, c1b, r2a and r2b: cold misses ≤ 42, edit misses
≤ 140, timeouts ≤ 97. Per-member cold total ≤ 1.6 × max(base1, base2) + 500 ms: luals is closest, at
15937 ms against 16746 ms.

**Reverse pass at the base** (`probe-r2-off`, `-Pm66mode=off`), the base figures of TC 11:

| Member | Base reverse cold ms / misses / max | c1 (DR-06) |
|---|---|---|
| gitsigns | 2830 / 3 / 599 | 3242 / 3 / 708 |
| blinkcmp | 1810 / 1 / 618 | 1578 / 1 / 633 |
| opensmce | 3705 / 3 / 860 | 3170 / 3 / 803 |
| factoryplanner | 3579 / 1 / 2467 | 7430 / 1 / 5982 |

factoryplanner's reverse first read roughly doubles (130 → 192 builds): it builds the 62-member
cycle under a non-canonical member and again under the canonical one. Misses do not change. The
same run reproduces DR-01's base root dependence (blinkcmp and factoryplanner `findingsDiffer=1`).

**Conclusion.** The rise is bounded at one extra cycle build per affected read. The edit share is
plausibly recoverable by MAINT-70. The luals cold share is not: it sits on a MAINT-68 miss.

## See Also
- [requirements.md](requirements.md)
- BUG-102 §6: [bug report](../../bug-fixes/102-require-cycle-findings-depend-on-build-order/bug-report.md)
