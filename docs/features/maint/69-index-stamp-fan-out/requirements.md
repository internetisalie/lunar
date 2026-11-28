---
id: "MAINT-69"
title: "69: Index Stamps Invalidate Every Snapshot"
type: "feature"
status: "planned"
priority: "high"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-69: Index Stamps Invalidate Every Snapshot

## Overview
Every unpinned snapshot's churn dependency includes `LuaSourceChangeTracker.resolutionCount`, the
total of the index modification stamps of `StubUpdatingIndex`, `LuaGlobalAssignmentIndex`,
`LuaCatsTypeNameIndex`, `LuaReceiverMemberIndex` and `LuaMemberFieldIndex`. An edit that changes any
file's index data moves a stamp, and every snapshot in the project is then stale. Local declarations
are stubbed, so adding `local x = …` inside a function body is such an edit.

A whitespace edit changes no index data, which is why the MAINT-60 sweep, which appended `"\n"`,
did not show this. Its edit now inserts `local _ = 0;` in a function body.

The fix replaces the stamp term with per-lookup dependencies. A build records each index lookup it
makes with a fingerprint of the set of files that answered, and records every answering file's URL as
a source. When the stamps move, a snapshot re-fingerprints its lookups and is rebuilt only if a set of
answering files changed; a change to what an answering file says moves that file's URL counter
(design §1, *Target State*).

## Evidence
MAINT-60 sweep with the body edit, libvirt builder, luals + opensmce + factoryplanner + druid
(316 files), probes applied as temporary edits. Edit misses (over 250 ms or timed out):

| Dependency rule | luals | opensmce | factoryplanner | druid | Misses | Timeouts |
|---|---|---|---|---|---|---|
| As shipped | 21 | 19 | 83 | 24 | 147 | 128 |
| Own file only, stamps kept | 21 | 19 | 83 | 23 | 146 | 130 |
| Stamps dropped | 21 | 21 | 69 | 23 | 134 | 109 |
| Own file only, stamps dropped | 6 | 10 | 22 | 23 | 61 | 5 |

The stamps and the per-source counters each invalidate the dependents on their own, so removing
either alone changes little. This item removes the stamp channel. [[MAINT-67]] works on the
per-source one and cannot remove it wholesale (design §3.2, *The answering-file URL counters are
load-bearing*), so the last row is not the expected landing of the two together.

## Scope
- In scope: the index term of an **unpinned** snapshot's churn dependency
  (`LuaSourceSetTracker`), and recording the index lookups a build makes.
- Out of scope: the per-source fan-out through recorded URLs and pending frames ([[MAINT-67]]);
  the pinned branch's code (TYPE-11), though its pin rate changes (design §6); `LuaFileBindingsIndex` answers (risks Risk 1.2); answers read from
  half-built snapshots inside `require` cycles ([[MAINT-66]]).

## Functional Requirements

| ID | Requirement | Priority | Status | Description |
|----|-------------|----------|--------|-------------|
| MAINT-69-01 | **An edit that changes no looked-up answer keeps the snapshot** | M | Not Implemented | After an edit to file F, a cached unpinned snapshot that did not record F stays valid when no index lookup it recorded has a different answer, even when index modification stamps moved. |
| MAINT-69-02 | **No stale snapshot** | M | Not Implemented | An unpinned snapshot is rebuilt when an index lookup it recorded (design §2.4) answers differently, when a file in such an answer changes (design §2.4, *The choke point*), and in every case MAINT-63's tests cover: its recorded sources, file-less events, dumb mode and an unavailable index. |
| MAINT-69-03 | **Fewer edit misses on the four measured members** | M | Not Implemented | The MAINT-60 sweep of luals, factoryplanner, druid and opensmce with the function-body edit: the higher edit-miss count of two sweeps at this item's commit is at least 5 below the lower count of two sweeps at the base commit. Margin and measured counts: risks DR-03. |
| MAINT-69-04 | **Checking is cheap** | S | Not Implemented | The higher cold-miss count of the same two sweeps at this item's commit is at most the lower base cold-miss count plus 6. Measured counts: risks DR-03. |

## Test Cases
TC 1 to TC 6 and TC 9 to TC 11 are methods of `net.internetisalie.lunar.type.LuaIndexLookupTest` (design §2.6), and TC 12 of `LuaIndexLookupPinnedTest` (design §2.7): each
adds files with `myFixture.addFileToProject`, reads snapshots with `LuaTypesSnapshot.forFile` in a
read action, and edits through the helpers named there. "Kept" is `assertSame` with the earlier
snapshot, "rebuilt" is `assertNotSame`.

| # | Requirement | Given (input) | When (action) | Then (expected) |
|---|-------------|---------------|---------------|-----------------|
| 1 | MAINT-69-01 | `g.lua` = `G69 = 1\n`; `r.lua` = `local y = G69\nprint(y)\n`; `u.lua` = `local function f()\n  return 1\nend\nreturn f\n`. Read `r`. Premise, asserted: `r`'s frame `lookups` holds the key `GLOBAL_ASSIGNMENT`/`PROJECT`/`G69`, and its `urls` do not hold `u.lua`'s URL | `insertInFunctionBody(u, "local _ = 0; ")`, then read `r` | `r` is kept. Premise, asserted after the edit: `FileBasedIndex.getInstance().getIndexModificationStamp(StubUpdatingIndex.INDEX_ID, project)` differs from its value before the edit |
| 2 | MAINT-69-01 | the TC 1 files. Read `r` | `append(u, "function Other69() end\n")` | `r` is kept: the edit changes the answer of `GLOBAL_ASSIGNMENT`/`Other69`, which `r` never looked up |
| 3 | MAINT-69-02 | the TC 1 files. Read `r`; the type of `y` is `number` | `append(u, "G69 = 'str'\n")` | `r` is rebuilt, and the settled type of `y` equals the type after `forceFullRebuild` |
| 4 | MAINT-69-02 | `cls.lua` = `---@class C69\nlocal C69 = {}\nreturn C69\n`; `uc.lua` = `---@type C69\nlocal o\nlocal y = o:go()\nprint(y)\n`; `other.lua` = `local q = 1\n`. The type of `y` is `undefined` | `append(other, "---@return number\nfunction C69:go() return 1 end\n")` | the type of `y` is `number`. Premise, asserted before the edit: `uc`'s frame `lookups` holds `RECEIVER_MEMBER`/`ALL`/`C69` |
| 5 | MAINT-69-02 | `e.lua` = `local x = 1\nprint(x)\n` | inside `DumbModeTestUtils.runInDumbModeSynchronously(project) { … }` read `e` twice (`s1`, `s2`); after it returns, read `e` | nothing throws; `s2` is `s1`; inside dumb mode, `LuaTypesSnapshot.churnDependencyFor(e, frame of s1)`'s `modificationCount` is at least `DUMB_OFFSET`; the read after dumb mode is rebuilt. Premise: `s1`'s frame `lookups` is empty |
| 6 | MAINT-69-02 | a `LuaLookupState(10)` | `state.checked(11, true)`, `state.checked(11, true)`, `state.checked(10, true)`, `state.checked(12, false)` | returns 1, 1, 1, 1; `drift()` is 1 |
| 7 | MAINT-69-02 | `LuaSourceChangeTrackerTest` (every method, TC 15 with design §2.6's construction line), `LuaTypeSourceRecorderTest`, `LuaTypeSourceRecorderCoverageTest`, `LuaTypeManagerRecordingTest`, `LuaTypesSnapshotCacheTest`, `StubGlobalSeedTypeTest`, every `TypeEleven*Test` | run them | all pass. MAINT-63's TC 3, TC 4, TC 14 and `TypeElevenDr15LateLibraryAnswerTest` are the cases the stamps covered (risks DR-04) |
| 8 | MAINT-69-03, -04 | implementation plan *Sweep*, twice at the base commit and twice at this item's commit | count, over each `sweep.jsonl`, edit rows and cold rows with status not `ok` or time 250 ms or more | MAINT-69-03's and MAINT-69-04's rules hold for the higher change count against the lower base count |
| 9 | MAINT-69-02 | `od.lua` = `---@param cb fun(x: string)\nfunction O69.f(cb) end\n`; `ob.lua` = `O69.f(function(x) print(x) end)\n`. The type of the last `x` in `ob` is `string` | `replaceText(od, "x: string", "x: number")`, then read `ob` | the type of that `x` equals its type after `forceFullRebuild` (`number`). Premise, asserted: `od.lua`'s URL is in `ob`'s frame `urls` |
| 10 | MAINT-69-02 | the TC 4 files, except `other.lua` = `C69.x = 1\n`. Premise, asserted: `other.lua`'s URL is in `uc`'s frame `urls` (it answers `RECEIVER_MEMBER`/`C69`) | `append(other, "---@return number\nfunction C69:go() return 1 end\n")` | the type of `y` is `number` |
| 11 | MAINT-69-02 | `od.lua` = `---@param cb fun(x: string)\nfunction O69.f(cb) end\nfunction O69.f(cb) return 1 end\n`; `ob.lua` as in TC 9. Premise, asserted: `od.lua`'s URL is in `ob`'s frame `urls` | `replaceText(od, "function O69.f(cb) return 1 end\n", "")`, then read `ob` | the type of the last `x` in `ob` equals its type after `forceFullRebuild` (`string`) |
| 12 | MAINT-69-02 | `LuaIndexLookupPinnedTest` (design §2.7). Definition library `luassert`: `lib.lua` = `---@meta\n\n---@class K12\n---@field f number\nlocal K12 = {}\nreturn K12\n`, `alpha.lua` = `---@type K12\nlocal k = nil\nlibVal = k.f\n`. Read `alpha`. Project: `reader.lua` = `local v = libVal\nprint(v)\n`, `shared.lua` = `local unrelated = 1\n`, `other.lua` = `local q = 1\n`. Read `reader` (`s0`). Premises, asserted: `alpha`'s frame `lookups` hold `CLASS_NAME`/`ALL`/`K12`; `churnDependencyFor(alpha, that frame)` is `LuaLibraryProvenance.getInstance(project).generationTracker()`; `s0`'s frame `lookups` hold `CLASS_NAME`/`ALL`/`K12` | `append(shared, "---@class K12\nlocal K12x = {}\n")`, read `reader` (`s1`); `append(other, "function Other12() end\n")`, read `reader` (`s2`); `append(other, "function Other12b() end\n")`, read `reader` (`s3`) | `s1` is not `s0`; `s2` is `s1`; `s3` is `s2`; `alpha`'s snapshot is still the one read first |

### Mutation checks

| # | Mutation | Turns red |
|---|----------|-----------|
| 1 | `LuaSourceSetTracker` adds the stamp total (MAINT-63's `resolutionCount`) in place of `lookupTerm` | TC 1 and TC 2: `r` is rebuilt (risks DR-05) |
| 2 | `lookupTerm` treats every check as unmoved (no fingerprint compare) | TC 3, TC 4; MAINT-63 TC 3, TC 4, TC 14 `gtab`, `lclass0`, `gfunc`, `method`, `mfield2`; `TypeElevenDr15LateLibraryAnswerTest` (risks DR-05) |
| 3 | `doResolveGlobal` drops both `GLOBAL_ASSIGNMENT` records | TC 1 (its premise), TC 3; MAINT-63 TC 3, `gtab`, `gfunc`; `TypeElevenDr15LateLibraryAnswerTest` (risks DR-05) |
| 4 | `catsClassTags` drops its `CATS_TYPE_NAME` record | MAINT-63 TC 4, `lclass0` (risks DR-05) |
| 5 | `addMethodsOf` drops its `RECEIVER_MEMBER` record | TC 4, TC 10; MAINT-63 `method` (risks DR-05) |
| 6 | `resolveCalleeDeclaration` drops `recordNameKeys` | TC 9, TC 11; MAINT-63 `mfield2` (risks DR-05) |
| 7 | `LuaLookupState.checked` assigns `validatedEpoch` without the `epoch > validatedEpoch` test, or increments `drift` without `moved` | TC 6: the second call returns 2; or the fourth returns 2 |
| 8 | `currentEpoch` catches nothing | `LuaTypesSnapshotCacheTest.testTargetSwitchInvalidatesSnapshot`, `StubGlobalSeedTypeTest.testTargetSwitchInvalidatesSeededSnapshot_DR_03b` (TC 7; risks DR-05) |
| 9 | `reportLookup` drops `report(answer.urls)` | TC 9, TC 10, TC 11 (risks DR-07) |
| 10 | `lookupTerm` step 1 returns `state.drift()` without `DUMB_OFFSET` | TC 5: the count inside dumb mode is below `DUMB_OFFSET` (risks DR-05) |
| 11 | `trackerFor` keeps `frame.lookups` as recorded instead of re-taking them (design §3.5 step 2) | TC 12: `s2` is not `s1` (risks DR-05) |

## Acceptance Criteria
- [ ] TC 1 to TC 7 and TC 9 to TC 12 pass, and each mutation listed above with a red test turns it red.
- [ ] TC 8 holds on the recorded sweeps.
- [ ] `ktlintCheck` and the full unit suite pass.

## Non-Functional Requirements
- Every new method runs in a read action and holds no `Project`, `PsiFile` or `VirtualFile` in a
  field outside the existing project service (engineering contract §4).
- No index query runs while `LuaLookupState`'s monitor is held (design §3.4).

## Dependencies
[[MAINT-63]] (the tracker this extends). [[MAINT-67]]: design §3.2, *The answering-file URL counters
are load-bearing*.

## See Also
- Design: [design.md](design.md)
- Plan: [implementation-plan.md](implementation-plan.md)
- Risks: [risks-and-gaps.md](risks-and-gaps.md)
