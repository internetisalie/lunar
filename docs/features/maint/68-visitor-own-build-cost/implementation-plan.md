---
id: "MAINT-68-PLAN"
title: "Implementation Plan"
type: "plan"
parent_id: "MAINT-68"
folders:
  - "[[features/maint/68-visitor-own-build-cost/requirements|requirements]]"
---

# MAINT-68: Implementation Plan

## Commits
- **Base**: the `main` commit the branch starts from.
- **Change**: the branch head after Phase 1.

Every sweep is `~/.cache/claude-scratch/lunar/bin/builder-run libvirt "test -PwithSnapshotSweep
--rerun --no-build-cache --tests *SnapshotCostSweep*"` from the worktree, run one at a time. Copy
`build/snapshot-cost/` off the builder after each run, before the next one starts. MAINT-63
implementation plan Phase 2 *Samples* applies: a sweep that ran beside sim-app or another session's
JVM is discarded and rerun. Every probe below is a temporary edit, snapshotted and restored with the
`temporary-edits` skill, and never committed.

**Walk counter.** An `internal object Probe68Walks` in `src/main/kotlin/net/internetisalie/lunar/lang/psi/types/`
holds two `AtomicLong`s, `assignmentWalks` and `classTagWalks`, and `fun drain(): String` that
returns `"<assignmentWalks>\t<classTagWalks>"` and resets both to 0. In
`LuaSnapshotCostSweepTest.measureMember`, directly after `val edits = editPass(files, colds)`, append
`"${entry.name}\t${Probe68Walks.drain()}\n"` to `File(outputDir, "walks.tsv")`. The increments differ
by commit:
- at Base, `assignmentWalks.incrementAndGet()` immediately before the `findChildrenOfType(file,
  LuaAssignmentStatement::class.java)` line of `LuaImplicitFields.collect`, and
  `classTagWalks.incrementAndGet()` inside `catsClassTags`'s `flatMap` lambda, before its
  `findChildrenOfType`;
- at Change, `assignmentWalks.incrementAndGet()` as the first line of `fieldWrites`'s compute lambda,
  and `classTagWalks.incrementAndGet()` as the first line of `classTags`'s.

## Phases

### Phase 0: Base measurements [Must]
- **Goal**: the base half of TC 7 and TC 8, measured before any code changes.
- **Tasks**:
  - [x] From the worktree at Base, unmodified: two sweeps (TC 8's base sweeps).
  - [x] The walk counter at Base, one sweep (TC 7's base sweep), then restore.
- **Exit criteria**: three complete sweeps (2 026 rows each), with `walks.tsv` from the third, saved
  outside the worktree; `git status` shows no change under `src/`.

### Phase 1: Memo and callers [Must]
- **Goal**: MAINT-68-01 and MAINT-68-02.
- **Tasks**:
  - [x] Create `LuaFileDeclarationScan` in `src/main/kotlin/net/internetisalie/lunar/lang/psi/types/`
    — design §2.1, §3.1, §3.2, §3.4.
  - [x] Edit `LuaImplicitFields.collect`, delete the helpers design §2.2 names, and edit the
    `mayAssignMembers` KDoc and imports as §2.2 says — design §2.2, §3.3.
  - [x] Edit `LuaTypeManagerImpl.catsClassTags`, and remove imports that become unused
    — design §2.3.
  - [x] Create `LuaFileDeclarationScanTest` with TC 1, TC 2, TC 4 and TC 10 — design §2.4.
  - [x] Apply each of mutations 1, 2, 3, 4, 5, 6, 7, 8a and 8b of requirements alone, run `test --rerun
    --tests '*LuaFileDeclarationScanTest*'`, and confirm it turns its test red. Restore with the
    `temporary-edits` skill.
- **Exit criteria**: TC 1, TC 2, TC 3, TC 4 and TC 10 pass; `ktlintCheck` and the full unit suite
  (`test --rerun`) pass.

### Phase 2: Acceptance [Must]
- **Goal**: MAINT-68-03, MAINT-68-04, MAINT-68-05, MAINT-68-06.
- **Tasks**:
  - [x] TC 6 at Change.
  - [x] The walk counter at Change, one sweep (TC 7), then restore. If TC 7 fails, Phase 1 has a
    defect: return to Phase 1, and do not run the timed sweeps.
  - [x] Two sweeps at Change, no probe (TC 8). Apply TC 5 to the first base sweep and the first
    change sweep, in run order.
  - [x] If TC 8 fails and both change sweeps were clean by *Samples*: run one more clean change
    sweep. Recheck TC 8 with it in place of the change sweep with more total misses (on a tie, the
    later one). The rerun is used only for TC 8; TC 5 keeps the first change sweep. If TC 8 fails again,
    stop: do not merge, and report to the supervisor with the per-member table of misses and
    timeouts for every sweep.
  - [x] Retention (TC 9): register each file in a `Collections.synchronizedMap(WeakHashMap<PsiFile,
    Int>())` (value `file.textLength`) inside both compute lambdas of `LuaFileDeclarationScan`; in
    `LuaSnapshotCostSweepTest.measureMember`, after `editPass`, call `System.gc()`, then append one
    line per member to `build/snapshot-cost/retain.tsv`: `member`, then `memoOnlyLoaded` and
    `memoOnlyLoadedChars` as requirements MAINT-68-06 defines them. Run one change sweep with it,
    then restore.
- **Exit criteria**: TC 5, TC 6, TC 7, TC 8 and TC 9 hold; the PR records each run's counts,
  `walks.tsv` and `retain.tsv`.

## Requirement → Phase Coverage

| Requirement | Priority | Delivered in |
|-------------|----------|--------------|
| MAINT-68-01 | M | Phase 1 |
| MAINT-68-02 | M | Phase 1 |
| MAINT-68-03 | M | Phase 2 |
| MAINT-68-04 | M | Phase 0, Phase 2 |
| MAINT-68-05 | M | Phase 0, Phase 2 |
| MAINT-68-06 | M | Phase 2 |

## Verification Tasks
- [x] TC 1, TC 2, TC 4, TC 10 — `LuaFileDeclarationScanTest`; mutations 1, 2, 3, 4, 5, 6, 7, 8a
  and 8b.
- [x] TC 3 — the full unit suite in Phase 1.
- [x] TC 7 and TC 8 — base sweeps in Phase 0, change sweeps in Phase 2.
- [x] TC 5, TC 6 and TC 9 — Phase 2.

## Task Summary

| Phase | Status | Priority |
|-------|--------|----------|
| Phase 0: Base measurements | done | Must |
| Phase 1: Memo and callers | done | Must |
| Phase 2: Acceptance | done | Must |
