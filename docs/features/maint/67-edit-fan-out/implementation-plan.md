---
id: "MAINT-67-PLAN"
title: "Implementation Plan"
type: "plan"
parent_id: "MAINT-67"
folders:
  - "[[features/maint/67-edit-fan-out/requirements|requirements]]"
---

# MAINT-67: Implementation Plan

Every builder run is `~/.cache/claude-scratch/lunar/bin/builder-run libvirt "<args>"` from the
worktree, with `test --rerun --no-build-cache`. The base commit is this item's branch point on
`main`, `4a791d5b` (BUG-125) or later.

**Sweep** (requirements TC 13):
`test --rerun --no-build-cache -PwithSnapshotSweep --tests *LuaSnapshotCostSweepTest.testM00aLuals --tests *LuaSnapshotCostSweepTest.testM10Opensmce --tests *LuaSnapshotCostSweepTest.testM11Factoryplanner --tests *LuaSnapshotCostSweepTest.testM27Druid`.
Delete `builder:/home/builder/lunar/build/snapshot-cost/` before each run; after it, copy
`sweep.jsonl` back with `scp` and keep it as `<commit>-<run>.jsonl`. Per row: an edit miss is
`editStatus != "ok"` or `editMs >= 250`; a cold miss is the same over `coldStatus`/`coldMs`; a
timeout is `editStatus == "timeout"` or `coldStatus == "timeout"`. The run ends `BUILD SUCCESSFUL`:
the sweep's verdict assertion, `LuaSnapshotCostSweepTest.testZzVerdict`, is not selected by these
`--tests` filters, so the build's result says nothing about the counts. A sweep is **complete** when
its `sweep.jsonl` has 316 rows — luals 21, opensmce 126, factoryplanner 124, druid 45, by the
`member` field — and no other member; an incomplete sweep (a preempted or killed run) is discarded
and run again. A complete sweep is not re-run to get a passing count.

## Phases

### Phase 0: Base sweeps [Must]
- **Goal**: the base counts TC 13 compares against.
- **Tasks**:
  - [x] Two Sweeps at the base commit, each started only when the builder is otherwise idle: the
    first field of `ssh builder cat /proc/loadavg` is below 1.00, and
    `ssh builder "ps -eo pid,args | grep '[s]im-app'"` lists no process (the builder is shared with
    sim-app Gradle builds; wait for them, never stop them; this worktree's own idle Gradle daemon
    does not count). Record that 1-minute load with the sweep's counts.
- **Exit criteria**: two complete base `sweep.jsonl` files (*Sweep*), each with its starting load
  recorded.
- **Recorded** at `eba21817` (the plan on `4a791d5b`), both complete:

  | Sweep | 1-minute load at start | Edit misses | Cold misses | Timeouts | luals edit misses |
  |-------|------------------------|-------------|-------------|----------|-------------------|
  | base 1 | 0.00 | 139 | 31 | 124 | 21 |
  | base 2 | 0.86 | 140 | 31 | 127 | 21 |

### Phase 1: Door reads [Must]
- **Goal**: covered URLs stop being sources; door reads are recorded and re-verified.
- **Tasks**:
  - [x] Create `LuaTypeFingerprint.kt` (`LuaTypeDigest`, `LuaTypeFingerprint`) — design §2.1, §3.3.
  - [x] `SourceFrame(isDoor)`, the three sets, `absorb`, `absorbCovered`, `isEmpty`, routing in
    `report`/`replay`/`reportLookup`, `recordingDoor`, `isolated`, `reportDoorRead`, `LuaDoorRead` —
    design §2.2, §3.1, §3.2 steps 1–2.
  - [x] `CachedAnswer.fingerprint`, `recordInto` returning `CachedAnswer`, `resolveType`'s two paths,
    `reportTypeAnswer`, `typeFingerprint` — design §2.3, §3.2 steps 3–5.
  - [x] `LuaTrackedAnswers`, `LuaTrackedSources.answers`, `trackerFor` steps 1–2, `trackedLookups`,
    `LuaDoorState`, `doorTerm`, `sameAnswer`, `getModificationCount`, `collectPending` — design §2.4,
    §3.4, §3.5.
  - [x] `isPinnable`'s clause — design §2.5.
  - [x] `LuaIndexLookups.answerOf(files)` maps `fileIds` and `urls` from one sorted list of (id, URL) pairs — design §3.5.
  - [x] The edits to existing tests of design §2.7.
  - [x] Create `LuaTypeFingerprintTest` (TC 15) and `LuaTypeDoorReadTest` (TC 1–4, 6, 8–11, 14,
    16–22) and `LuaTypeDoorReadPinnedTest` (TC 23); TC 7 in
    `TypeElevenIncompleteFrameDecisionTest`; TC 12 in `LuaTypeSourceRecorderTest` — design §2.7.
- **Exit criteria**: TC 1 to TC 12 and TC 14 to TC 23 pass; each mutation in requirements *Mutation checks*
  turns its tests red, run one at a time with `--tests *LuaTypeDoorReadTest* --tests *TypeElevenIncompleteFrameDecisionTest* --tests *LuaIndexLookupTest* --tests *LuaSourceChangeTrackerTest* --tests *LuaIndexLookupPinnedTest* --tests *LuaTypeSourceRecorderTest* --tests *LuaTypeFingerprintTest* --tests *LuaTypeDoorReadPinnedTest*`
  and restored after each; full unit suite and `ktlintCheck` pass.
- **Recorded**: TC 1 to TC 12, TC 14 to TC 23 and the suites of design §2.7
  pass (73 tests in the eight classes above); each of the 42 mutations, and mutation 1 with TC 1's
  `urls` premise removed, turns its listed tests red, run alone and restored byte for byte. TC 14's
  lookup records the current answer (risks DR-08). Full unit suite: 3957 tests, 0 failures,
  0 errors, 4 skipped; `ktlintCheck` passes.

### Phase 2: Change sweeps [Must]
- **Goal**: TC 13.
- **Tasks**:
  - [x] Two Sweeps at the Phase 1 commit, each started only when the builder is otherwise idle, as
    in Phase 0 (load below 1.00, no sim-app process; sim-app's builds are waited for, never
    stopped).
  - [x] Count edit misses, cold misses, timeouts and luals edit misses in the four files; record the
    counts in the PR, each sweep's row with the 1-minute load at its start.
- **Exit criteria**: two complete change `sweep.jsonl` files (*Sweep*), each with its starting load
  recorded; MAINT-67-06, -07 and -09
  hold; MAINT-67-08's comparison is recorded in the PR, and a miss of it is named there (a Should,
  it does not block the item).
- **Recorded** at `5d3d54d5` (Phase 1), both complete, against the base sweeps of Phase 0:

  | Sweep | 1-minute load at start | Edit misses | Cold misses | Timeouts | luals edit misses |
  |-------|------------------------|-------------|-------------|----------|-------------------|
  | change 1 | 0.99 | 131 | 31 | 91 | 12 |
  | change 2 | 0.88 | 124 | 29 | 86 | 7 |

  MAINT-67-06: 131 against 139. MAINT-67-07: 91, 33 below 124. MAINT-67-08: 31 against an
  allowance of 35 (31 + 4). MAINT-67-09: 12 against at most 14.

## Requirement → Phase Coverage

| Requirement | Priority | Delivered in |
|-------------|----------|--------------|
| MAINT-67-01 | M | Phase 1 |
| MAINT-67-02 | M | Phase 1 |
| MAINT-67-03 | M | Phase 1 |
| MAINT-67-04 | M | Phase 1 |
| MAINT-67-05 | M | Phase 1 |
| MAINT-67-06 | M | Phases 0, 2 |
| MAINT-67-07 | M | Phases 0, 2 |
| MAINT-67-08 | S | Phases 0, 2 |
| MAINT-67-09 | M | Phases 0, 2 |

## Verification Tasks
- [x] `LuaTypeDoorReadTest` — TC 1–4, 6, 8–11, 14, 16–22; `LuaTypeFingerprintTest` — TC 15;
  `LuaTypeDoorReadPinnedTest` — TC 23;
  `TypeElevenIncompleteFrameDecisionTest` — TC 7;
  `LuaTypeSourceRecorderTest` — TC 12.
- [x] The suites of design §2.7 and the full unit suite — TC 5.
- [x] Sweeps — TC 13.

## Task Summary

| Phase | Status | Priority |
|-------|--------|----------|
| Phase 0: Base sweeps | done | Must |
| Phase 1: Door reads | done | Must |
| Phase 2: Change sweeps | done | Must |
