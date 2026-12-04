---
id: "MAINT-68"
title: "68: Visitor Cost of Slow Files"
type: "feature"
status: "done"
priority: "medium"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-68: Visitor Cost of Slow Files

## Overview
Most of the sweep's MAINT-68 misses are spent in the visitor (`file.accept` in
`LuaTypesVisitor.buildSnapshot`), not the checker (risks DR-01). Cold builds spend their visit
mainly on parsing other files: genuine first-touch work. Builds after an edit spend it mainly
re-materializing classes, because every edit drops `LuaTypeManagerImpl`'s type cache, and each
materialization walks the declaring files' whole PSI again (`LuaImplicitFields.collect`,
`LuaTypeManagerImpl.catsClassTags`), once per class name. This item memoizes those two walks per
file version, so a file is walked once per walk kind until it changes. Measured on the prototype:
most whole-file walks removed (risks DR-07), no bound worse and findings unchanged (DR-03).
Parent: [[features/maint/requirements|MAINT]]. Measurement feature: [[MAINT-60]].

## Scope

### In Scope
- A per-file memo of the `---@class` tags by head name and of the `base.field = …` writes by base
  name, cached on the file and invalidated only by a change to that file.
- `LuaImplicitFields.collect` and `LuaTypeManagerImpl.catsClassTags` reading the memo instead of
  walking the file.

### Out of Scope
- Parsing other files on a cold build (risks Gap 2.1).
- Rockspec discovery rerun after every edit (risks Gap 2.2).
- Re-indexing the edited document on the first index query after an edit (MAINT-69's stamps).
- Check-phase cost: [[MAINT-61]] and BUG-126. The misses of this item that are check-dominated
  (risks DR-01) stay where they are.
- Other whole-file `LuaCatsClassTag` walks outside type resolution (documentation, navigation,
  rename). They are not on the snapshot build path.
- The verdict's attribution heuristic (MAINT-61 risks Gap 2.2).

## Functional Requirements

| ID | Requirement | Priority | Status | Description |
|----|-------------|----------|--------|-------------|
| MAINT-68-01 | **One walk per file version** | M | Full | Each memo of a file is computed once and served to every later read until that file changes. A change to another file does not invalidate it (design §3.4) |
| MAINT-68-02 | **Same members** | M | Full | Class materialization through the memo gives the same members and member types as the full walk, including the first-write-wins order across `Name.f` and `self.f` writes (design §3.3) |
| MAINT-68-03 | **Findings unchanged** | M | Full | The sweep's cold and edit finding digests are equal at base and change on enough compared rows, and the corpus ratchet stays green |
| MAINT-68-04 | **Fewer whole-file walks** | M | Full | Over one base and one change sweep with the walk counter, the change total is at most 15 % of the base total, and no member's count of either walk kind is higher at change than at base |
| MAINT-68-05 | **No bound worse** | M | Full | Over two base and two change sweeps, per bound the higher change miss count is at most the lower base count plus that bound's margin, and timeouts stay under their ceilings |
| MAINT-68-06 | **Bounded retention** | M | Full | The memo pins only its own file's PSI, and the text whose AST only the memo keeps loaded stays under 700 000 characters at the end of every member |

## Detailed Specifications

### MAINT-68-03: compared rows
Rows of the `luals` member are left out of the comparison: BUG-104 can vary its findings between runs
of the same code. Of the rest, at least 1 500 cold rows (`ok` and not prebuilt in both sweeps) and
1 915 edit rows (`ok` in both) are compared. Each floor is the lowest count over the seven sweep
pairs of risks DR-03 and DR-06 (cold 1 514, edit 1 927), less the timeout margin of MAINT-68-05 (11),
rounded down to a multiple of 5 (1 503 → 1 500, 1 916 → 1 915).

### MAINT-68-04: the walk count
A walk is one whole-file `PsiTreeUtil.findChildrenOfType`, of either kind: assignments
(`LuaImplicitFields.collect`) or class tags (`LuaTypeManagerImpl.catsClassTags`). At base it is
counted at each call; at change, at each run of a compute lambda of `LuaFileDeclarationScan`. The
counter is implementation plan Phase 0's probe. The count does not depend on how fast the builder
is, but it is not exact. It moves when a pass times out and stops early; when the platform collects a
`PsiFile` and its memo with it; and, because the sweep runs in unit-test mode, when
`IdempotenceChecker` re-runs a cached computation to check it, about one cached read in 1 000
(registry `platform.random.idempotence.check.rate`, default 1000). That re-run adds about 0.1 % to
either sweep, which is negligible next to the 15 % ceiling. The ceiling is about three times the
ratio risks DR-07 measured, to leave room for the first two.

### MAINT-68-05: margins and false passes
A miss is a pass that is not `ok` or reads 250 ms or more, counted by `SnapshotCostVerdict`'s rule.
Base and change commits are defined in the implementation plan.
- **Miss margins**: edit 12, cold 4. Each is the largest spread between two sweeps of the same code
  measured so far: this item's base pair and its three change-code sweeps (risks DR-03, DR-06), and
  MAINT-63 risks DR-25.
- **Timeouts**: the higher change timeout count is at most the lower base count plus 11, the
  spread of the three change-code sweeps. Timeouts outside `factoryplanner` are at most 9 in each
  change sweep: two above the most measured in any sweep (DR-03, DR-06).
- **False passes**: a regression no larger than a margin can pass. A change that adds up to 12 edit
  misses, 4 cold misses or 11 timeouts may pass or fail depending on the samples, so this requirement
  reliably rules out only a regression larger than the noise. The gain is judged by MAINT-68-04,
  which timing does not move.
- **False failures**: a change with no regression fails only if its sweeps differ from the bases by
  more than the largest same-code spread measured. None of the measured same-code pairs does (risks
  DR-03).

### MAINT-68-06: what is measured
At the end of each member's edit pass: the files whose memo is live, that hold no snapshot
(`LuaTypesVisitor.KEY` unset), and whose AST is loaded (`PsiFileImpl.isContentsLoaded`). Their
summed `textLength` is `memoOnlyLoadedChars`. Files of earlier members whose `PsiFile` is still
reachable are counted too, so the value is a ceiling for the session, not a per-member figure. The
probe calls `System.gc()` before counting, so files that are only weakly reachable are not counted.
The ceiling is the largest value measured (risks DR-06) plus about a quarter for headroom.

## Test Cases
TC 1, TC 2, TC 4 and TC 10 are unit tests in `LuaFileDeclarationScanTest` (design §2.4).

| # | Requirement | Given (input) | When (action) | Then (expected) |
|---|-------------|---------------|---------------|-----------------|
| 1 | MAINT-68-01 | `lib.lua` = `---@class Foo` / `Foo = {}` / `Foo.a = 1`, and `other.lua` open in the editor | read `classTags(lib)` and `fieldWrites(lib)`; insert `local y = 2` into `other.lua` and commit; read both again; append `Foo.b = 2` to `lib.lua` and commit; read both again | after the other-file edit, both reads return the same instances (`assertSame`), and `PsiModificationTracker.modificationCount` has grown. After the own edit, `classTags` returns a different instance and `fieldWrites(lib)["Foo"]` fields are `[a, b]` |
| 2 | MAINT-68-02 | `p.lua` = `---@class P` / `local P = {}` / `function P:m() self.v = "s" end` / `P.v = 1` | `LuaTypeManagerImpl(project).resolveType("P", file)?.resolveMember("v")?.type?.name` | `"string"` |
| 3 | MAINT-68-02 | `LuaImplicitFieldsTest`, `LuaUnhostedClassResolutionTest`, `MemberEnumerationDestubTest` | run them, unmodified | all pass |
| 4 | MAINT-68-02 | `t.lua` = `---@class A` / `A = {}` / `---@class Box<T>` / `Box = {}` / `---@class A` / `A2 = A` | `classTags(t)` | keys `{A, Box}`; `A` holds 2 tags, the first with the lower `textOffset`; `Box` holds 1 |
| 5 | MAINT-68-03 | the first base sweep and the first change sweep of TC 8, in run order (a rerun under implementation plan Phase 2 does not replace it) | compare `digest` (cold, rows `ok` and not prebuilt in both) and `editDigest` (rows `ok` in both) per row, `luals` left out | no row differs; at least 1 500 cold and 1 915 edit rows compared |
| 6 | MAINT-68-03 | the change commit | `test -PwithCorpus --rerun --no-build-cache` | BUILD SUCCESSFUL; `LuaCorpusSweepTest`, `LuaTortureCorpusTest` and `LuaInspectionParityTest` results present with this run's timestamp |
| 7 | MAINT-68-04 | one base and one change sweep with the walk counter of implementation plan Phase 0 | sum both columns of each `walks.tsv`, overall and per member | change total ≤ 15 % of base total; per member and kind, change ≤ base; every member and kind above 0 at base is above 0 at change (all 53 such pairs are, risks DR-07) |
| 8 | MAINT-68-05 | two sweeps at base and two at change (`test -PwithSnapshotSweep --rerun --no-build-cache --tests '*SnapshotCostSweep*'`), no probe | count misses per bound and timeouts from each `sweep.jsonl` | MAINT-68-05's margins and ceilings hold |
| 9 | MAINT-68-06 | one change sweep with the retention probe of implementation plan Phase 2 | read its `retain.tsv` | every line's `memoOnlyLoadedChars` is below 700 000 |
| 10 | MAINT-68-01 | `IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)`; `defs = myFixture.addFileToProject("defs.lua", …)`, held in a local for both rounds so the platform cannot collect the file and its memo between them; its text is `---@class U` / `U = {}` / `U.u = 1` / (blank) / `---@class H` / `local H = {}` / `H.h = 2`; `usage = myFixture.configureByText("consumer.lua", "local x = 1\n")`; `LuaFileDeclarationScan.classTagComputes` and `fieldWriteComputes` set to 0 | twice, each time with a new `LuaTypeManagerImpl(project)` and inside `runReadAction`: `resolveType("U", usage)` (un-hosted: `catsClassTags` via `materializeUnhostedClass`, then `collect`) and `resolveType("H", usage)` (hosted: `collect` via `materializeClass`) | both rounds: `U` is a `LuaClassType` whose `getMembers()` holds `u`, and `H` one whose members hold `h`. After both rounds: `classTagComputes.get() == 1` and `fieldWriteComputes.get() == 1` |

### Mutation checks
TC 1, TC 2, TC 4 and TC 10 are falsifiers; TC 3, TC 5 and TC 6 are regression checks; TC 7 is a
work count; TC 8 and TC 9 are performance checks.

| # | Mutation | Why it turns red |
|---|----------|------------------|
| 1 | a memo's dependency is `PsiModificationTracker.MODIFICATION_COUNT` instead of the file | TC 1: the other-file edit moves the count, so the second read is a new instance (executed, risks DR-04) |
| 2 | no memo: each call computes the scan | TC 1: `assertSame` fails on the first re-read; TC 10: `classTagComputes` is 2 (one per round, from `U`) and `fieldWriteComputes` is 4 (`U` and `H` each call `collect` once per round) |
| 3 | the memo never invalidates (`ModificationTracker.NEVER_CHANGED`) | TC 1: the own edit returns the old instance, and `fieldWrites` holds `[a]` |
| 4 | `collect` merges the receiver and `self` groups without sorting by `order` | TC 2: `P.v` is `number`, because the receiver group comes first (executed, risks DR-04) |
| 5 | `classTags` uses `associateBy` instead of `groupBy` | TC 4: `A` holds 1 tag |
| 6 | `classTags` keys on the tag's `LuaCatsArgType` text instead of `LuaCatsDeclarations.classHeadName` | TC 4: the key is `Box<T>`, so `Box` is absent |
| 7 | `classTags` reverses each group (`.mapValues { it.value.asReversed() }`) | TC 4: `A`'s first tag has the higher offset |
| 8a | caller walks the file directly instead of reading the memo: `catsClassTags` keeps `.flatMap { PsiTreeUtil.findChildrenOfType(it, LuaCatsClassTag::class.java) }.filter { LuaCatsDeclarations.classHeadName(it) == name }` | TC 10: `classTagComputes` is 0 |
| 8b | caller walks the file directly instead of reading the memo: `collect` keeps its `findChildrenOfType(file, LuaAssignmentStatement::class.java)` loop over `collectFromAssignment` | TC 10: `fieldWriteComputes` is 0 |

## Acceptance Criteria
- [x] TC 1, TC 2, TC 3, TC 4 and TC 10 pass, and each of mutations 1, 2, 3, 4, 5, 6, 7, 8a and 8b
  turns its test red.
- [x] TC 5, TC 6, TC 7, TC 8 and TC 9 hold, with every run's numbers in the PR.

## Non-Functional Requirements
- The memo is read inside the caller's read action and holds only PSI of the file it is cached on
  (engineering contract §4, heavy-object retention).
- No `plugin.xml` change.

## Dependencies
- [[MAINT-60]] (the sweep, done). MAINT-63 risks DR-25 (margins).

## See Also
- Design: [design.md](design.md)
- Plan: [implementation-plan.md](implementation-plan.md)
- Risks: [risks-and-gaps.md](risks-and-gaps.md)
