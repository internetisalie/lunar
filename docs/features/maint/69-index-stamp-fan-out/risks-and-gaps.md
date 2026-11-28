---
id: "MAINT-69-RISKS"
title: "Risks & Gaps"
type: "risk"
parent_id: "MAINT-69"
folders:
  - "[[features/maint/69-index-stamp-fan-out/requirements|requirements]]"
---

# MAINT-69: Risks & Gaps

## Critical Risks

### Risk 1.1: A build reads an index answer through a site that records no lookup
- **Impact**: a snapshot kept after a declaration elsewhere changes its answer: a wrong type until
  an unrelated change rebuilds it.
- **Likelihood**: low. DR-01 compared every platform lookup made inside a build with the
  instrumented sites.
- **Mitigation**: design §2.4's site table and its list of queries that bypass the choke point are
  the complete list at DR-01's commit. A new index query in the type engine calls `reportLookup`,
  as a new consumed file reports its URL (TYPE-11's rule).

### Risk 1.2: `LuaFileBindingsIndex` answers are not keyed
- **Impact**: a binding added to a platform package file or a `require`d file changes a bare
  callee's resolution without a rebuild.
- **Likelihood**: low. The files queried are the platform package files (read-only bundled stubs)
  and the files the reader `require`s; a `require`d module the build resolves is recorded by
  `getModuleType`'s `reportFile`. MAINT-63 left the same index out of its stamps (its design §3.3).
- **Mitigation**: none beyond MAINT-63's.

### Risk 1.3: Index data changes with no PSI event
- **Impact**: an external change to a file with no loaded PSI moves a stamp but no file counter.
- **Mitigation**: the stamp still moves the epoch, so the next check compares fingerprints (design
  §3.4). `LuaTypeManagerImpl`'s memoized answers, which a rebuild replays, depend on
  `MODIFICATION_COUNT` today and are unchanged by this item. Those memo frames are cleared on every
VFS batch (`PsiVFSListener.kt:139-147`, `:160` in `intellij-community`, reaching `LuaTypeManagerImpl.kt:59-93`), so a
re-take (design §3.5) never fixes a fingerprint to a stale memo.

### Risk 1.4: Fingerprint collision
- **Impact**: two different answers hash equal and the snapshot is kept.
- **Likelihood**: a 32-bit `List.hashCode` collision between the answer before and after one edit.
  The hash is over file ids, per JVM, and never persisted.
- **Mitigation**: none; accepted.

## Design Gaps

None open. A file that answers a lookup but that no consumer reads (an `@alias`-only file in a
`CATS_TYPE_NAME` answer, the second of two declarations `resolve()` discards) is recorded by design
§2.4's choke point like any other answering file (DR-07).

## Technical Debt & Future Work
- The per-source fan-out is [[MAINT-67]]'s. It must keep the answering-file URL counters (design
  §3.2, *The answering-file URL counters are load-bearing*), so it is not expected to reach the
  requirements *Evidence* table's last row.

## Pre-Implementation De-risking Tasks

### Premises
| Premise | Kind | Settled by |
|---|---|---|
| The stamps cover late declarations in files a build never recorded, and nothing else covers them | runtime | DR-04 |
| Every lookup a build makes in the indexes of design §2.1's `LuaLookupIndex` goes through design §2.4's choke point | runtime | DR-01 |
| Recording every answering file's URL makes a content change in any of them rebuild the reader | runtime | DR-07 |
| Recording those URLs costs no edit misses against base | runtime | DR-03 |
| A function-body edit changes no recorded lookup's fingerprint | runtime | DR-02 (drift), TC 1 in DR-06 |
| Re-fingerprinting on an edit is cheap | runtime | DR-02 |
| A lookup replayed from a pinned frame stops moving the reader once re-taken, and keeps moving it if copied | runtime | DR-05 row 11 |
| Recording answering-file URLs costs library snapshots their pin | runtime | DR-08 (luals runtime stubs only) |
| Per-key dependencies give the "Stamps dropped" effect | runtime | DR-03 |
| `getIndexModificationStamp` updates its index before answering | read | `FileBasedIndexEx.java:352-357` |
| `StubIndex.getContainingFilesIterator` is public and not internal | read | `StubIndex.java:116` (`intellij-community`), present in GoLand 2026.2.3's `intellij.platform.indexing.jar` |

### Results
Executed 2026-11-28 on the libvirt builder, at `5b21ce5c` (DR-01, DR-02, DR-04, DR-03's base 1)
and at `dcbadc49` (every other row), plus a throwaway prototype of design §2 to §3 with probe
counters (no proof branch; the prototype is not kept). DR-01, DR-02 and DR-04 ran an earlier
prototype that hashed `RECEIVER_MEMBER` values and recorded no answering-file URLs; neither change
touches what they measure (which queries a build makes, what re-checking costs, which tests the
stamps alone hold up). The two commits
differ only in `LuaSnapshotCostSweepTest` and a MAINT-60 doc. A `MODE` switch in the
prototype selects `keys` (the design), `stamps` (MAINT-63's `resolutionCount` as the count term) or
`none` (no index term and no lookups recorded). Every sweep ran with `BODY_EDIT = "local _ = 0; "`,
which `main` has from `dcbadc49`; "Sweep" is implementation plan *Sweep*.

**DR-01: every lookup a build makes in the indexes of `LuaLookupIndex` goes through a recorded site. CONFIRMED.**
The probe read the platform's own lookup counters
(`IndexLookupTimingsReporting.IndexOperationAggregatesCollector`'s
`entriesLookupDurationsMsByIndexId` and `stubEntriesLookupDurationsMsByIndexId`, interval counts)
at the start and end of each top-level build, and counted calls at the §2.4 sites, at
`LuaNameReference.resolveByText`'s queries, and at the prototype's own `getContainingFiles` /
`processValues` fingerprint queries (`StubIndex.getContainingFilesIterator` is not counted by the
platform). Cold pass, platform count = site + `resolveByText` + fingerprint:

| Index | luals | opensmce | factoryplanner | druid |
|---|---|---|---|---|
| `lunar.global.assignment` | 192 = 96 + 0 + 96 | 224 = 112 + 0 + 112 | 246 = 123 + 0 + 123 | 250 = 178 + 0 + 72 |
| `lunar.luacats.typename` | 228 = 114 + 0 + 114 | 182 = 91 + 0 + 91 | 950 = 475 + 0 + 475 | 266 = 133 + 0 + 133 |
| `lunar.member.field` | 150 = 0 + 121 + 29 | 2 = 0 + 1 + 1 | 4 = 0 + 2 + 2 | 45 = 0 + 37 + 8 |
| `lunar.receiver.member` | 36 = 22 + 0 + 14 | 315 = 170 + 0 + 145 | 254 = 128 + 0 + 126 | 146 = 87 + 0 + 59 |
| stub `lunar.global.decl` | 310 = 189 + 121 | 1594 = 1593 + 1 | 248 = 246 + 2 | 791 = 754 + 37 |
| stub `lunar.luacats.alias` | 109 = 109 | 89 = 89 | 369 = 369 | 103 = 103 |
| stub `lunar.luacats.class` | 123 = 123 | 234 = 234 | 495 = 495 | 162 = 162 |

Edit pass: the same equation holds on 315 of 316 edits. The exception
(`factoryplanner` `LUDecomposition.lua`, a timed-out read) has one *more* site call than platform
lookups for `lunar.luacats.alias` (222 against 221): a query cancelled by the timeout. No build made
a lookup in those indexes outside the sites.

`MEMBER_FIELD` is queried only by `resolveByText`, so its row is the check on design §2.4's last
bypass row. `MEMBER_FIELD` keys recorded through `recordNameKeys` against `resolveByText`'s
`MEMBER_FIELD` queries, counted on the earlier prototype at `5b21ce5c` per sweep row (each member's
cold pass, and each edit): 320 rows, 0 rows where they differ; cold passes 161 = 161, edits
126 = 126, 287 = 287 in all.

Indexes read and not measured here:
`FilenameIndex` (`LuaModuleFileResolver.kt:44`), whose answers change only when a file is created,
deleted or renamed, PSI events that name no file and so tick the structure epoch
(`LuaSourceChangePreprocessor`); and `LuaFileBindingsIndex` (Risk 1.2). Control: the platform counters include the prototype's own fingerprint queries (the last term),
which no site makes, so a query outside the sites shows as a difference.

**DR-02: re-checking is cheap. CONFIRMED.** Per Sweep edit, re-checks are trackers whose epoch
moved (`validate.count`), timed with `System.nanoTime` around the fingerprint compare:

| Member | Edits | Re-checks, total / max per edit | Re-check ms, total / max per edit / median | Drift |
|---|---|---|---|---|
| luals | 21 | 191 / 11 | 214 / 29.3 / 9.1 | 0 |
| opensmce | 126 | 168 / 27 | 139 / 28.5 / 0.0 | 0 |
| factoryplanner | 124 | 3948 / 76 | 799 / 17.6 / 8.0 | 0 |
| druid | 45 | 88 / 7 | 48 / 2.8 / 0.8 | 0 |

The highest per-edit cost is the luals hub `script/vm/compiler.lua` (29.3 ms). Fingerprinting in the
cold pass costs 128 ms over 622 queries (luals), 119 ms over 1953 (opensmce), 78 ms over 1821
(factoryplanner) and 23 ms over 845 (druid). No edit moved any recorded fingerprint, which settles
the premise that a function-body edit changes no looked-up answer.

**DR-03: per-key dependencies remove the stamp fan-out, and recording answering files costs
nothing against base. CONFIRMED.** Sweep, misses as `count.py` counts them (edit or cold status not
`ok`, or 250 ms or more):

| Run | luals | opensmce | factoryplanner | druid | Edit misses | Timeouts | Cold misses |
|---|---|---|---|---|---|---|---|
| Base 1 (`5b21ce5c` + `BODY_EDIT` only) | 21 | 21 | 83 | 24 | 149 | 130 | 29 |
| Base 2 (`dcbadc49`) | 21 | 19 | 83 | 24 | 147 | 136 | 30 |
| Design 1 (`dcbadc49` + prototype of this design) | 21 | 17 | 76 | 23 | 137 | 128 | 30 |
| Design 2 (the same) | 21 | 17 | 76 | 23 | 137 | 123 | 32 |

Earlier prototypes, not the design as written: per-key lookups with no answering-file URLs, 134
edit misses and 33 cold (`5b21ce5c`); with `functionTypeOf` reporting its declaring file only, 140
and 32. Cold misses per member, base 1 / base 2 / design 1 / design 2: luals 1/1/1/1, opensmce
7/7/7/7, factoryplanner 1/2/1/2, druid 20/20/21/22.

The higher design count is 10 edit misses below the lower base count (137 against 147); the two
design runs agree on edit misses, and the base runs differ by 2. The higher design cold count is 3
above the lower base cold count (32 against 29). MAINT-69-03's margin of 5 sits between the base
spread and the measured gap; MAINT-69-04's allowance of 6 is 3 above the measured increase. The
remaining edit misses are the per-source fan-out ([[MAINT-67]]): every one timed out or ran long
with drift 0 (DR-02).
These sweeps ran before design §3.5's re-take. Where a re-taken fingerprint equals the recorded one,
the re-take adds no URL beyond those the frame already recorded; where it differs (a lookup replayed
from a pinned frame whose answer has grown, as in TC 12's `s1`, which gains `shared.lua`) it adds the
new answer's URLs. Phase 3's sweeps, at the implementation commit with the re-take, measured edit
misses 137 and 141 and cold misses 28 and 31, against a fresh base at `f03d764e` of 146 and 29
(base 2 above is the other base).

**DR-04: the stamps cover late declarations, and nothing else does. CONFIRMED.**
`test --rerun --tests *LuaSourceChangeTracker* --tests *TypeEleven* --tests *LuaTypeSourceRecorder* --tests *LuaTypeManagerRecording* --tests *LuaTypesSnapshotCache* --tests *StubGlobalSeed*`:
`keys` 98 tests, 0 failures (the control). `none`: 8 failures, MAINT-63
`testALateGlobalAssignmentRetypesTheReader_MAINT63_TC3`, `testALateBareClassRetypesTheReader_MAINT63_TC4`,
TC 14 `gtab`, `lclass0`, `gfunc`, `method`, `mfield2`, and
`TypeElevenDr15LateLibraryAnswerTest.testAProjectDeclarationWrittenAfterALibraryAnsweredStillOutranksIt`.

**DR-05: each recorded site and each count term is load-bearing. CONFIRMED.** One mutant at a time
on the prototype of this design at `dcbadc49`, restored after each, with DR-07's 107-test filter;
DR-07's unmutated run is the control (0 failures). Rows 2 and 10 were re-run on the prototype with
design §3.5's re-take and §3.4's check order (no index query under `LuaLookupState`'s monitor), with
the same failures. Row 11 ran with the filter plus `*LuaIndexLookupPinnedTest*`; its control is the
same prototype unmutated, 108 tests, 0 failures. Rows marked † ran on an earlier prototype that
recorded no answering-file URLs (row 1 at `dcbadc49` with `*LuaIndexLookupTest*`; row 7 at
`5b21ce5c` with `--tests *LuaSourceChangeTracker* --tests *LuaIndexLookupTest*`; row 8 at
`dcbadc49` with DR-07's filter less `*TypeEleven*`, `*LuaTypeSourceRecorder*` and
`*LuaTypeManagerRecording*`); the code each mutates is unchanged by this design.

| Requirements mutation | Failed |
|---|---|
| 1 † `stamps` count term | TC 1, TC 2 |
| 2 no fingerprint compare | TC 3, TC 4; MAINT-63 TC 3, TC 4, TC 14 `gtab`, `lclass0`, `gfunc`, `method`, `mfield2`; `TypeElevenDr15LateLibraryAnswerTest.testAProjectDeclarationWrittenAfterALibraryAnsweredStillOutranksIt` |
| 3 both `GLOBAL_ASSIGNMENT` records removed | TC 1, TC 3; MAINT-63 TC 3, `gtab`, `gfunc`; `TypeElevenDr15…StillOutranksIt` |
| 4 `CATS_TYPE_NAME` record removed | MAINT-63 TC 4, `lclass0` |
| 5 `RECEIVER_MEMBER` record removed | TC 4, TC 10; MAINT-63 `method` |
| 6 `recordNameKeys` removed | TC 9, TC 11; MAINT-63 `mfield2` |
| 7 † `checked` without `epoch > validatedEpoch`; `checked` increments `drift` without `moved` (two runs) | TC 6 in each |
| 8 † `currentEpoch`'s catches removed | `LuaTypesSnapshotCacheTest.testTargetSwitchInvalidatesSnapshot`, `StubGlobalSeedTypeTest.testTargetSwitchInvalidatesSeededSnapshot_DR_03b` |
| 9 `report(answer.urls)` removed | TC 9, TC 10, TC 11 (DR-07) |
| 10 `lookupTerm` step 1 without `DUMB_OFFSET` | TC 5 |
| 11 `trackerFor` keeps `frame.lookups` as recorded | TC 12 only |

Row 10 fails only on TC 5's dumb-mode count assertion: leaving dumb mode moves the count by one
through another term, so the rebuild assertion alone stays green under it. A probe read the count
inside dumb mode as 10 under the mutant and as `DUMB_OFFSET` (4611686018427387904) without it.

Row 11, as printed by TC 12: `alpha`'s dependency is `ProjectRootModificationTrackerImpl` (pinned)
and its frame holds `CLASS_NAME`/`K12` and `RECEIVER_MEMBER`/`K12`; the reader holds both through
the replay. Unmutated: rebuilt after `shared.lua` declares `K12`, then kept across both `other.lua`
edits. Mutant: rebuilt after `shared.lua`, then rebuilt again at each `other.lua` edit. `alpha` stays
pinned in both. The prototype printed `alpha`'s dependency class rather than asserting it.

**DR-07: recording every answering file's URL closes content changes in files a consumer did
not report. CONFIRMED.** `test --rerun --no-build-cache` over `*LuaIndexLookupTest*`,
`*LuaSourceChangeTracker*`, `*LuaTypesSnapshotCacheTest*`, `*StubGlobalSeedTypeTest*`, `*TypeEleven*`,
`*LuaTypeSourceRecorder*` and `*LuaTypeManagerRecording*` (107 tests) at `dcbadc49` with the
prototype, printing the type of `x` before the edit, after it, and after `forceFullRebuild`:

| Fixture | Build | `ob`'s `urls` | before | after | rebuilt |
|---|---|---|---|---|---|
| TC 9 (`---@param` edit) | today's count term (`stamps`) | `builtin.lua` | `string` | `number` | `number` |
| TC 9 | lookups, no answering-file URLs | `builtin.lua` | `string` | `string` | `number` |
| TC 9 | this design | `od.lua`, `builtin.lua` | `string` | `number` | `number` |
| TC 9 | this design, `report(answer.urls)` removed | `builtin.lua` | `string` | `string` | `number` |
| TC 11 (two declarations, one deleted) | lookups, no answering-file URLs | `builtin.lua` | `undefined` | `undefined` | `string` |
| TC 11 | this design | `od.lua`, `builtin.lua` | `undefined` | `string` | `string` |
| TC 11 | this design, `report(answer.urls)` removed | `builtin.lua` | `undefined` | `undefined` | `string` |

This design: 107 tests, 0 failures. With `report(answer.urls)` removed (requirements mutation 9):
exactly TC 9, TC 10 and TC 11 fail. In TC 9 and TC 11 the answering file's set membership does not
change (`od.lua` answers `GLOBAL_DECLARATION`/`O69.f` before and after), so the fingerprint cannot
see either edit; in TC 10 `other.lua` already answers `RECEIVER_MEMBER`/`C69` and gains a method.
`resolve()` returns null unless exactly one declaration survives (TC 11's `before`), which is why
no consumer reads `od.lua` there.

The rows above ran without design §3.5's re-take. With it, `trackerFor` adds every re-taken
lookup's answering URLs to the tracker's sources, so the tracker holds `od.lua` even when
`report(answer.urls)` is removed. Measured on the implementation with mutation 9 applied: TC 9, TC 10
and TC 11 fail only on their asserted premise that the answering file is in the frame's `urls`. With
those premises disabled, all three type assertions pass. The frame's `urls` still matter: they
decide `isPinnable`, and a pending frame's answering URLs reach its reader only through them:
`collectPending` adds that frame's lookups but takes their URLs from the frame's `urls`, not from a
re-take.

**DR-06: the design passes the existing suite. CONFIRMED.** `test --rerun --no-build-cache` at
`dcbadc49` with the prototype of this design, design §3.5's re-take and `LuaIndexLookupPinnedTest`
included: `BUILD SUCCESSFUL in 14m 53s` in the build log, and 3930 tests, 4 skipped, 0 failures,
0 errors summed over the run's `build/test-results/test/TEST-*.xml`. TC 1 printed `keys=[GA/ALL/print, GA/PROJECT/print, GA/PROJECT/G69]`
and `urls=[builtin.lua, g.lua]`, and the `Stubs` stamp moved across the edit; TC 4's keys hold
`RECEIVER_MEMBER/ALL/C69` and `CLASS_NAME/ALL/C69`.

**DR-08: recording answering-file URLs and library pins on luals. NO PIN LOST.** Sweep of luals
only (`--tests *LuaSnapshotCostSweepTest.testM00aLuals`) at `dcbadc49` with the prototype and a
probe counting, at `LuaTypesSnapshot.churnDependencyFor`, the builds of provisioned library files and
how many of those `isPinnable` accepted:

| Build | Library builds, cold pass | Pinned, cold pass | Library builds, edit pass |
|---|---|---|---|
| Answering-file URLs not recorded (`report(answer.urls)` off; `isPinnable` sees base's URLs) | 10 | 10 | 0 |
| This design | 10 | 10 | 0 |

No luals library snapshot loses its pin; no library file is rebuilt in the edit pass in either run.
luals has no `definitionLibraries` (`type-corpus.json:429-440`), so its library builds are the
bundled runtime stubs, which `LuaLibraryProvenance.computeRootUrls` counts as provisioned
(`LuaLibraryProvenance.kt:73-78`). opensmce (`love2d`, `type-corpus.json:171-173`) is the only swept
member with a definition library, and its pin count was not measured; DR-03's design sweeps cover
its overall cost.

## See Also
- Requirements: [requirements.md](requirements.md)
- Design: [design.md](design.md)
