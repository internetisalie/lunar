---
id: "MAINT-71-RISKS"
title: "Risks & Gaps"
type: "risk"
parent_id: "MAINT-71"
folders:
  - "[[features/maint/71-inferred-read-fan-out/requirements|requirements]]"
---

# MAINT-71: Risks & Gaps

## Verdict of the prototype stage
Recording a settled inferred read as a verifiable door read works: the readers it should keep are kept,
and the readers it should rebuild are rebuilt (DR-05). It does not move the sweep. Edit-cascade misses
are 93 and 97 with the change against 96 and 93 at the base. Total misses are 177 and 171 against 167
and 158, so the two ranges do not overlap and the change is worse (DR-01, DR-04). The cascade outside
factoryplanner falls from 24 and 22 to 14 and 17. factoryplanner rises from 72 and 71 to 79 and 80,
because many re-verifications there find a different answer (Risk 1.1), and each of those pays for a rebuild as well as the check.
No design or implementation plan is written. The item is cancelled and folded into [[MAINT-70]], to be
revisited once [[MAINT-66]] makes cycle answers root-independent (Gap 2.1).

## Critical Risks

### Risk 1.1: Re-verification of a cycle-tangled answer finds a different answer
- **Impact**: the reader is rebuilt anyway, after paying for a re-resolution that builds the
  dependency's snapshot inside `getModificationCount`. That makes the member slower than the base.
- **Likelihood**: high in factoryplanner. In proto3b, 101 of 364 module re-verifications and 14 of
  17 global ones differ there; elsewhere at most 9 per member (DR-04).
- **Mitigation**: none inside this item. The differing answers are reads whose value depends on which
  build started the cycle, which is [[MAINT-66]]'s subject.

### Risk 1.2: Fingerprinting an inferred answer is unbounded
- **Impact**: MAINT-67's encoding walks a type once per path. Declared types are trees, so that is
  cheap. `graphTypeToLuaType` shares nodes, so an inferred answer is a DAG with cycles, and the walk
  is exponential on it. In druid it took cold reads from 4.6 s to 491 s (DR-02).
- **Likelihood**: certain for druid-shaped files.
- **Mitigation, measured**: a per-node digest memo by identity, plus a 20 000-node budget that gives
  an always-mismatching digest when exceeded. With both, druid still spends 3.3 s in fingerprinting
  per sweep, and 33 answers exceed the budget (DR-04).

### Risk 1.3: A kept reader retains another file's PSI
- **Likelihood**: not observed. On DR-05's fixture the kept reader's snapshot reaches 0 PSI elements
  of another file, and 0 invalid ones. No corpus walk was run.

## Design Gaps

### Gap 2.1: Cancel, or fold into MAINT-70
- **Question**: is a recovery of 5 to 10 edit-cascade misses outside factoryplanner worth a second
  door kind, a fingerprint budget, and a snapshot build inside a tracker check?
- **Resolved by**: the roadmap owner. A plan written now would be measured against the base and
  fail its own sweep acceptance (DR-04).

## Pre-Implementation De-risking Tasks
Every sweep is `test -PwithSnapshotSweep --rerun --no-build-cache --tests *SnapshotCostSweep*` on the
libvirt builder, run from the worktree at `7ea2620f`, with the named change applied as an uncommitted
edit. Each run's `sweep.jsonl`, `ranked.tsv`, `verdict.txt`, `run.log` and `tree.diff` are under
`~/.cache/claude-scratch/maint-71/runs/<run>/` (local, not committed). A complete sweep has 2026 rows.
Counts: *misses* is the verdict's `misses` line. *Cascade* is `ranked.tsv` rows whose cause is
`edit cascade`. *Edit builds* is the sum of `editBuilds`, a count that does not depend on load. The
builder was not idle for these sweeps: each started right after this session's previous run, and the
1-minute load was 1.56 for proto3b and 2.69 for base2.

| ID | Action | Resolves | Status |
|----|--------|----------|--------|
| DR-01 | Base sweeps | the comparison | done |
| DR-02 | Prototype v1, swept | the approach | done: worse |
| DR-03 | Prototype v2, swept | Risk 1.2, the source set | done: worse |
| DR-04 | Prototype v3, swept twice | the approach | done: no gain |
| DR-05 | Correctness probes | Risk 1.3, soundness | done |

### DR-01: base
| Run | Misses | Edit | Cold | Timeouts | Cascade | Cascade outside factoryplanner | Edit builds |
|---|---|---|---|---|---|---|---|
| base1 | 167 | 129 | 38 | 75 | 96 | 24 | 4500 |
| base2 | 158 | 117 | 41 | 75 | 93 | 22 | 4293 |

### DR-02: v1, `resolveModule` and `resolveGlobal` as doors
Both resolvers run their body inside `recordingDoor`, as `resolveType` does. A cached or fresh answer
reaches the reader as covered sources and a `LuaDoorRead` keyed `module:<name>` or `global:<name>`.
`sameAnswer` re-resolves through the matching resolver under `isolated`. A per-tracker thread-local
guard marks the tracker stale if the check re-enters it. An answer whose frame holds an in-progress
hit or a pending frame replays every covered URL and lookup as raw. Result (run proto1): 273 misses,
190 edit, 83 cold, 109 timeouts, 125 cascade. druid's cold total went from 4.6 s to 491 s and all 45
of its files were unmeasured (Risk 1.2). luals' edit builds went from 50 to 283.

### DR-03: v2, the door read lists only the answer's raw sources
v1's read listed every covered source as well, so a change behind an inner declared-type door forced
a module re-resolution. v2 keeps the door frame on the cached answer. Its read lists only that
frame's raw URLs and forwards the inner door reads. The fingerprint memoizes per-node digests by
identity. Result (proto2): 250 misses, 131 cascade, druid cold 119 s. A probe sub-sweep over luals,
gitsigns, blinkcmp and druid counted 0 module or global re-verifications in luals while its edit
builds stayed at 272. The cause was v1's raw replay of unsettled answers: it made sources raw that
are covered at the base.

### DR-04: v3, unsettled answers replay as at the base
An unsettled answer replays its door frame, which holds exactly what the base frame held. The
fingerprint has the 20 000-node budget. This is the mechanism a design would specify. The diff is
`~/.cache/claude-scratch/maint-71/prototype-v3.diff` (SHA-256 prefix `9bac6fa8538d7148`). The diff
also carries its counting probe (`Probe71`, printed to `probe71.txt` per member) and the throwaway
tests of DR-05.

| Run | Misses | Edit | Cold | Timeouts | Cascade | Cascade outside factoryplanner | Edit builds | factoryplanner edit misses |
|---|---|---|---|---|---|---|---|---|
| proto3 | 177 | 135 | 42 | 87 | 93 | 14 | 4219 | 80 |
| proto3b | 171 | 131 | 40 | 88 | 97 | 17 | 4354 | 80 |

Against DR-01, edit builds outside factoryplanner fall from 2576 and 2568 to 2370 and 2397.
factoryplanner's edit misses rise from 76 and 74 to 80, and timeouts rise by 12 or 13. Re-verification
outcomes in proto3b, from `probe71.txt`:
- factoryplanner: modules 263 same and 101 different; globals 3 same and 14 different.
- druid: modules 47 same and 9 different; 33 answers over the fingerprint budget.
- opensmce: modules 141 same and 2 different.

### DR-05: correctness probes
`LuaInferredDoorReadProbeTest` (throwaway, in the DR-04 diff) ran on v1 (`runs/probe2`) and on v2
(`runs/probe3`), each run using `BasePlatformTestCase` and `addFileToProject`:
- P1: `mod71.lua` = `local M = { k = 1 }\nfunction M.f()\n  return 1\nend\nreturn M\n`, read by
  `local m = require("mod71")\nlocal y = m.k`. A body edit to `mod71.lua` keeps the reader.
- P3: a global function `G71` and its reader. A body edit keeps the reader.
- P2 and P4: changing `k`'s value or `G71`'s return to a string gives `string`, equal to a full
  rebuild.
- P5: a `require` cycle, edited, settles to the rebuilt type.

P1 to P5 pass on v1 (`probe2`) and on v2. With the doors switched off (`-PinferredOff`, run `probe2-off`), P1
and P3 turn red, so they detect a reader that is not kept. On v2, P6 ran: after an edit that kept the
type, the kept reader's snapshot reached `0/0` other-file/invalid PSI elements, the same as a rebuilt
one. Its navigation half was vacuous, because the fixture's `t.k` resolved to `null` before the edit.

On v1 and v2 these existing tests fail, each because it asserts that a module or global read lands
in `frame.urls` or `frame.lookups`, a premise this change moves (`probe1`, `probe3`):
- `LuaTypeManagerRecordingTest`: `testResolvingAModuleRecordsTheFileItWasReadFrom` and
  `testResolvingAGlobalRecordsTheFileItWasReadFrom`.
- `LuaSourceChangeTrackerTest`: MAINT-63 TC 1.
- `LuaIndexLookupTest`: MAINT-69 TC 1.

On v2, `LuaTypeSourceRecorderCoverageTest` also failed, because it requires a single `CachedAnswer(`
construction.

Not run on v3: the unit probes, the full unit suite, and the `-PwithCorpus` baselines. Nothing will be
built from v3, so they were not run.

## Technical Debt & Future Work
- If this is revived inside [[MAINT-70]]: the source set of DR-03, the base-equivalent unsettled
  replay of DR-04, and a fingerprint whose cost is bounded on inferred DAGs (Risk 1.2) are the
  measured prerequisites.

## See Also
- Requirements: [requirements.md](requirements.md)
- MAINT-67 risks DR-02, the upper bound this item was filed from:
  [../67-edit-fan-out/risks-and-gaps.md](../67-edit-fan-out/risks-and-gaps.md)
