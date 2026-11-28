---
id: "MAINT-69-PLAN"
title: "Implementation Plan"
type: "plan"
parent_id: "MAINT-69"
folders:
  - "[[features/maint/69-index-stamp-fan-out/requirements|requirements]]"
---

# MAINT-69: Implementation Plan

Every builder run is `~/.cache/claude-scratch/lunar/bin/builder-run libvirt "<args>"` from the
worktree, with `test --rerun --no-build-cache`. The base commit is this item's branch point on `main`, `dcbadc49` or later
(its `LuaSnapshotCostSweepTest.BODY_EDIT` is `"local _ = 0; "`, the edit every DR sweep used).

**Sweep** (requirements TC 8):
`test --rerun --no-build-cache -PwithSnapshotSweep --tests *LuaSnapshotCostSweepTest.testM00aLuals --tests *LuaSnapshotCostSweepTest.testM11Factoryplanner --tests *LuaSnapshotCostSweepTest.testM27Druid --tests *LuaSnapshotCostSweepTest.testM10Opensmce`.
Each run deletes `build/snapshot-cost/`; after it, copy
`builder:/home/builder/lunar/build/snapshot-cost/sweep.jsonl` back with `scp` and keep it as
`<commit>-<run>.jsonl`. A miss is a row with `editStatus` (or `coldStatus`) not `ok`, or
`editMs` (or `coldMs`) 250 or more. A sweep is not re-run to get a passing count.

## Phases

### Phase 0: Base sweeps [Must]
- **Goal**: the base counts TC 8 compares against.
- **Tasks**:
  - [ ] Two Sweeps at the base commit.
- **Exit criteria**: two base `sweep.jsonl` files, every row's member one of the four.

### Phase 1: Lookup recording [Must]
- **Goal**: builds record their index lookups; nothing reads them yet.
- **Tasks**:
  - [ ] Create `lang/psi/types/LuaIndexLookups.kt` — design §2.1, §3.1.
  - [ ] `SourceFrame.lookups`, `absorb`, `isEmpty`, `reportLookup` (recording the answer's URLs) in `LuaTypeSourceRecorder` — design §2.2, §3.2.
  - [ ] `LuaSourceChangeTracker.currentEpoch`, `answerOf`, `LuaAnswerMemo` — design §2.3, §3.3.
  - [ ] The `LuaTypeManagerImpl` records of design §2.4's table and the `record` helper — design §2.4.
  - [ ] `LuaNameReference.lookupKeys` and `LuaExpectedCallbackResolver.recordNameKeys` — design §2.4, §2.5, §3.7.
- **Exit criteria**: the full unit suite passes unmodified (the tracker still sums the stamps).

### Phase 2: Per-key tracker [Must]
- **Goal**: the stamps stop being a count term.
- **Tasks**:
  - [ ] `LuaLookupState`, `LuaTrackedSources`, `lookupTerm`, `structureCount`; the new
    `LuaSourceSetTracker` shape and `getModificationCount`; `trackerFor`'s last statement and `currentAnswers`; remove
    `resolutionCount`, `LuaStampTotal.dumbValue` and `lastIndexTerm` — design §2.3, §3.4 to §3.6.
  - [ ] TC 15's construction line in `LuaSourceChangeTrackerTest` — design §2.6.
  - [ ] Create `LuaIndexLookupTest` with TC 1 to TC 6 and TC 9 to TC 11 — design §2.6.
  - [ ] Create `LuaIndexLookupPinnedTest` with TC 12 — design §2.7.
- **Exit criteria**: TC 1 to TC 7 and TC 9 to TC 12 pass; each mutation in requirements *Mutation checks* with a red
  test turns that test red, run one at a time with `--tests *LuaIndexLookup* --tests *LuaSourceChangeTracker* --tests *LuaTypesSnapshotCacheTest* --tests *StubGlobalSeedTypeTest* --tests *TypeEleven*`
  and restored after each; full unit suite and `ktlintCheck` pass.

### Phase 3: Change sweeps [Must]
- **Goal**: TC 8.
- **Tasks**:
  - [ ] Two Sweeps at the Phase 2 commit.
  - [ ] Count misses in the four base and change files; record the counts in the PR.
- **Exit criteria**: MAINT-69-03 and MAINT-69-04's rules hold.

## Requirement → Phase Coverage

| Requirement | Priority | Delivered in |
|-------------|----------|--------------|
| MAINT-69-01 | M | Phase 2 |
| MAINT-69-02 | M | Phases 1, 2 |
| MAINT-69-03 | M | Phases 0, 3 |
| MAINT-69-04 | S | Phases 0, 3 |

## Verification Tasks
- [ ] `LuaIndexLookupTest` — TC 1 to TC 6, TC 9 to TC 11; `LuaIndexLookupPinnedTest` — TC 12.
- [ ] MAINT-63's suites, unmodified apart from TC 15's construction line — TC 7.
- [ ] Sweeps — TC 8.

## Task Summary

| Phase | Status | Priority |
|-------|--------|----------|
| Phase 0: Base sweeps | todo | Must |
| Phase 1: Lookup recording | todo | Must |
| Phase 2: Per-key tracker | todo | Must |
| Phase 3: Change sweeps | todo | Must |
