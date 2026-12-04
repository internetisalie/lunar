---
id: "MAINT-68-RISKS"
title: "Risks & Gaps"
type: "risk"
parent_id: "MAINT-68"
folders:
  - "[[features/maint/68-visitor-own-build-cost/requirements|requirements]]"
---

# MAINT-68: Risks & Gaps

## Critical Risks

### Risk 1.1: The memo keeps ASTs loaded
- **Impact**: the memo holds PSI of its file, so that file's AST cannot be collected while the
  `PsiFile` lives. A file's snapshot (`LuaTypesVisitor.KEY`) already does the same for every file it
  is built for. The new cost is the files that have a memo and no snapshot.
- **Likelihood**: certain, bounded. DR-06 measures it.
- **Mitigation**: MAINT-68-06's ceiling.

### Risk 1.2: The gain is close to the sweep's noise
- **Impact**: a gate on misses passes or fails on the luck of the sweeps, not on the change.
- **Likelihood**: medium. DR-03's gain in misses is no larger than the spread between same-code
  sweeps, and MAINT-63 DR-25 found that spread on clean sweeps too, so sampling does not remove it.
- **Mitigation**: the gain is accepted on a count that timing cannot move (MAINT-68-04, DR-07).
  Misses are only a non-regression gate (MAINT-68-05), whose margins are the largest same-code
  spread measured, with a rerun branch for a clean failure (implementation plan Phase 2).

## Design Gaps

### Gap 2.1: Cold builds spend their visit parsing other files
- **Question**: how to cut the cold visit cost. In DR-01, parsing is the largest cold visit
  bucket, mostly the ASTs and lazy LuaCATS comments of definition-library and project files met for
  the first time. The memo does not touch it, and cold misses do not move (DR-03). The cold
  reach misses whose dependency is a definition file (neovim `uv/_meta.lua` and `vim/lsp.lua`,
  openresty `ngx.lua`) are this shape.
- **Resolved by**: a separate item (proposed below), not this one.

### Gap 2.2: Rockspec discovery reruns after every edit
- **Question**: `RockspecSourcePathProvider.resolvePatterns` reaches
  `LuaRockspecDiscoveryService.discoverRockspecPaths`, whose cache depends on
  `PsiModificationTracker`, so every edit re-enumerates the project's rockspecs through
  `FilenameIndex.getAllFilesByExt` (DR-01's rockspec bucket).
- **Resolved by**: a separate item (proposed below). It is independent of this design.

### Gap 2.3: Check-dominated passes filed under MAINT-68
In DR-01, 11 of the 69 passes the verdict files under MAINT-68 spend more of their responsible build
in the checker than in the visitor (6 edit cascade, 4 own build, 1 reach). The verdict's heuristic
(`SnapshotCostVerdict.attribute`) cannot tell the two apart. This item does not claim them.

### Gap 2.4: Remaining edit visit cost
After the walks, the largest edit buckets of DR-01 are index work (the edited document's re-index on
the first stamp query, MAINT-69) and type resolution and conversion, both paid
because the type manager's caches drop on every edit. No change is proposed here.

## Proposed Split
- **This item**: the per-file declaration scan. Ships alone.
- **New item, "Rockspec discovery reruns on every edit"** (Gap 2.2): independently shippable, not
  prototyped.
- **New item, "Cold parse of definition-library files"** (Gap 2.1): needs its own profile and
  prototype first.

## Pre-Implementation De-risking Tasks

### Premises
| Premise | Kind | Settled by |
|---|---|---|
| The visitor, not the checker, holds most MAINT-68 misses | runtime | DR-01: 58 of 69 |
| Visitor cost is first-touch | runtime | DR-01: **cold yes, edit no**. The edit visit re-does work that every edit invalidates |
| The two whole-file walks are the largest removable bucket after an edit | runtime | DR-01 |
| A per-file memo removes most whole-file walks | runtime | DR-07 |
| It makes no bound worse | runtime | DR-02, DR-03 |
| The memo survives another file's edit and drops on its own | runtime | DR-04 |
| Findings are unchanged | runtime | DR-03 (digests), DR-05 (corpus) |
| The memo's extra retention is bounded | runtime | DR-06 |
| `typeCache` depends on `PsiModificationTracker` | read | design §1 |

### Results
Every sweep is `test -PwithSnapshotSweep --rerun --no-build-cache --tests *SnapshotCostSweep*` on
the libvirt builder from the worktree at `cec16679`, with the named change applied as an uncommitted
edit. The two base sweeps are MAINT-71's DR-01 sweeps, run at `7ea2620f`, whose `src/`,
`tooling/` and `build.gradle.kts` are identical to `cec16679`'s (`git diff --stat` is empty); they
are copied to `runs/base1` and `runs/base2`. No
sweep was sampled for other workloads. Every run's `sweep.jsonl`, `ranked.tsv`, `verdict.txt`,
`run.log` and `tree.diff` are under `~/.cache/claude-scratch/maint-68/runs/<run>/` (local, not
committed), with the probe and prototype diffs beside them. A complete sweep has 2 026 rows. A miss
is counted by `SnapshotCostVerdict`'s rule.

| ID | Action | Resolves | Status |
|----|--------|----------|--------|
| DR-01 | Profile sweep (`prof1`) | where visit time goes | done |
| DR-02 | Prototype v1a, one sweep | the approach | done |
| DR-03 | Prototype v1b, two sweeps | MAINT-68-03, -05 | done |
| DR-04 | Unit probes and mutants | MAINT-68-01, -02 | done |
| DR-05 | Corpus control | MAINT-68-03 | done |
| DR-06 | Retention probe, one sweep | MAINT-68-06, Risk 1.1 | done |
| DR-07 | Walk counter, one base and one v1b sweep | MAINT-68-04 | done |

### DR-01: profile
A throwaway probe in `LuaTypesVisitor.buildSnapshot` timed each build's self time by phase (seed,
visit = `file.accept`, check = `checkTypes`, snapshot), pausing a build's clock while a nested build
ran. A daemon thread sampled the reading thread's stack every 4 ms and charged it to the innermost
build. Builds with 150 ms or more of self time kept their samples by file. The sweep set the read
kind (cold or edit) before each read. 7 041 builds; misses 168 (edit 129, cold 39) with the sampler on.

Self time of builds with 250 ms or more, in ms:

| Builds | Count | Visit | Check |
|---|---|---|---|
| cold, the file's first build | 33 | 10 174 | 6 760 |
| cold, a later build | 2 | 1 082 | 96 |
| edit (every one a later build) | 52 | 11 466 | 5 987 |

Of the 69 passes the verdict filed under MAINT-68, the responsible build (the read's own build for
`own build`, else its slowest dependency build) spends more in the visit than the check in 58: 47
own build, 9 reach, 2 edit cascade.

Visit samples by the innermost Lunar frame, kept builds:

| Bucket | Cold (3 407 samples) | Edit (4 954) |
|---|---|---|
| Parse (Lua and LuaCATS lexer and parser) | 37.3 % | 9.3 % |
| Visitor and graph | 12.5 % | 10.9 % |
| Walk in `LuaImplicitFields.collect` | 9.3 % | 16.8 % |
| Walk in `LuaTypeManagerImpl.catsClassTags` | 8.2 % | 13.5 % |
| Index (stamps, lookups, re-index of the edited document) | 8.2 % | 13.0 % |
| Type resolution and conversion | 5.8 % | 11.5 % |
| Stubs | 2.7 % | 2.4 % |
| Source recording | 1.8 % | 5.4 % |
| Rockspec discovery | 1.1 % | 7.3 % |

Inclusive, over all kept visit samples: `resolveModule` 55 %, `resolveType` 43 %,
`PsiTreeUtil.findChildrenOfType` 43 %, `resolveGlobal` 25 %, `LazyParseableElement.ensureParsed`
21 %, `LuaSourceChangeTracker.indexStamps` 13 %.

### DR-02: v1a, one memo for both walks
`LuaFileDeclarationScan.of(file)` walked class tags and assignments together. One sweep (`proto1a`):
misses 140 (edit 100, cold 40). Cold and edit digests equal to both bases on every comparable row
(cold 1 519, edit 1 950 and 1 951).

### DR-03: v1b, the design
Two memos (design §2.1). Sweeps `proto1b`, `proto1c` against `base1`, `base2`; `retain1` (DR-06) is a
third v1b sweep, its probe outside every timed read.

| Run | Misses | Edit | Cold | Timeouts (`factoryplanner`) | Own-build cause | Filed MAINT-68 | Cold ms | Edit ms |
|---|---|---|---|---|---|---|---|---|
| base1 | 167 | 129 | 38 | 75 (69) | 44 | 60 | 68 705 | 169 895 |
| base2 | 158 | 117 | 41 | 75 (68) | 33 | 54 | 67 473 | 163 962 |
| proto1b | 150 | 112 | 38 | 81 (74) | 26 | 45 | 64 280 | 154 375 |
| proto1c | 141 | 105 | 36 | 76 (70) | 24 | 38 | 66 377 | 150 840 |
| retain1 | 146 | 110 | 36 | 70 (63) | 32 | 45 | 68 203 | 154 773 |

Every timeout is an edit read. Same-code spreads: base pair edit 12, cold 3, timeouts 0; the three
v1b sweeps edit 7, cold 2, timeouts 11. The higher v1b count is within the lower base count plus
MAINT-68-05's margins on every bound. Its gain in misses is not larger than these spreads, which is
why MAINT-68-04 judges the gain by walks (DR-07).

Digests, `digests.py`: no row differs in any pair. Rows compared (cold / edit; then with `luals` left
out):

| Pair | All rows | Without `luals` |
|---|---|---|
| base1, base2 | 1 519 / 1 950 | 1 514 / 1 932 |
| base1, proto1b | 1 519 / 1 945 | 1 514 / 1 927 |
| base1, proto1c | 1 529 / 1 947 | 1 524 / 1 929 |
| base1, retain1 | 1 519 / 1 949 | 1 514 / 1 931 |
| base2, proto1b | 1 519 / 1 945 | 1 514 / 1 927 |
| base2, proto1c | 1 519 / 1 946 | 1 514 / 1 928 |
| base2, retain1 | 1 519 / 1 950 | 1 514 / 1 932 |

Per member (`base1` / `base2` / `proto1b` / `proto1c` / `retain1`). Two members leave the base range
by more than one, both in `retain1` and both edit misses: `luals` (9, bases 6 and 7) and `opensmce`
(13, bases 9 and 9). Neither does in `proto1b` or `proto1c`. pokisample's one edit miss in `proto1c`
is `game/modules/mission/combat_runtime.lua` at 345 ms, against 70 to 110 ms in the other runs.

| Member | Cold misses | Edit misses | Timeouts | Cold ms |
|---|---|---|---|---|
| luals | 1 / 1 / 1 / 1 / 1 | 6 / 7 / 4 / 5 / 9 | 3 / 3 / 3 / 3 / 3 | 9 841 / 10 154 / 10 062 / 12 081 / 12 083 |
| fallo | 1 / 1 / 1 / 1 / 1 | 1 / 1 / 1 / 1 / 1 | 0 / 1 / 1 / 0 / 1 | 1 340 / 1 377 / 1 666 / 1 498 / 1 422 |
| telescope | 5 / 6 / 5 / 6 / 5 | 1 / 0 / 0 / 0 / 1 | 0 / 0 / 0 / 0 / 0 | 5 144 / 5 249 / 4 965 / 5 367 / 5 444 |
| gitsigns | 2 / 2 / 2 / 2 / 2 | 3 / 2 / 2 / 3 / 3 | 0 / 0 / 0 / 0 / 0 | 4 991 / 5 016 / 4 590 / 4 408 / 4 895 |
| blinkcmp | 2 / 2 / 2 / 2 / 2 | 4 / 3 / 2 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 3 865 / 3 670 / 3 265 / 2 835 / 3 045 |
| differ | 2 / 3 / 2 / 2 / 2 | 4 / 1 / 2 / 0 / 3 | 0 / 0 / 0 / 0 / 0 | 4 640 / 3 977 / 3 579 / 3 420 / 4 914 |
| weakauras | 1 / 1 / 1 / 1 / 1 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 648 / 680 / 541 / 573 / 480 |
| ouf | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 310 / 341 / 379 / 295 / 239 |
| omniinv | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 728 / 709 / 595 / 521 / 534 |
| kristal | 2 / 2 / 3 / 1 / 1 | 2 / 2 / 1 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 2 283 / 2 418 / 2 810 / 2 059 / 1 974 |
| prism | 1 / 1 / 2 / 1 / 1 | 1 / 3 / 3 / 2 / 1 | 0 / 0 / 0 / 0 / 0 | 2 513 / 2 935 / 3 315 / 2 449 / 2 585 |
| opensmce | 6 / 7 / 5 / 5 / 5 | 9 / 9 / 8 / 7 / 13 | 1 / 1 / 1 / 1 / 1 | 4 611 / 5 095 / 4 546 / 3 928 / 4 501 |
| factoryplanner | 1 / 1 / 1 / 1 / 1 | 76 / 74 / 76 / 73 / 67 | 69 / 68 / 74 / 70 / 63 | 7 118 / 5 854 / 5 155 / 6 810 / 4 919 |
| rampant | 1 / 1 / 1 / 1 / 1 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 1 031 / 912 / 915 / 1 249 / 1 157 |
| facc | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 722 / 639 / 655 / 666 / 759 |
| awesome | 3 / 3 / 3 / 3 / 3 | 1 / 1 / 1 / 1 / 2 | 0 / 0 / 0 / 0 / 0 | 2 284 / 2 351 / 2 406 / 2 562 / 3 058 |
| lain | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 423 / 356 / 352 / 483 / 560 |
| somewm | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 452 / 582 / 473 / 648 / 545 |
| bullmq | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 228 / 311 / 232 / 436 / 328 |
| inngest | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 244 / 251 / 250 / 346 / 288 |
| beequeue | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 60 / 64 / 37 / 53 / 50 |
| kong | 0 / 1 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 1 853 / 1 727 / 1 770 / 2 096 / 1 874 |
| apisix | 1 / 1 / 1 / 1 / 1 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 1 115 / 1 036 / 795 / 921 / 1 013 |
| restyhttp | 1 / 1 / 1 / 1 / 1 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 332 / 358 / 348 / 309 / 265 |
| tntmetrics | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 222 / 225 / 222 / 305 / 250 |
| tntcrud | 1 / 1 / 1 / 1 / 1 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 564 / 560 / 620 / 623 / 588 |
| tntqueue | 1 / 1 / 1 / 1 / 1 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 380 / 360 / 369 / 384 / 513 |
| pokisample | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 1 / 0 | 0 / 0 / 0 / 0 / 0 | 658 / 629 / 637 / 643 / 562 |
| druid | 2 / 2 / 2 / 2 / 2 | 14 / 7 / 6 / 6 / 5 | 2 / 2 / 2 / 2 / 2 | 4 595 / 4 688 / 4 110 / 3 783 / 4 189 |
| monarch | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 259 / 204 / 253 / 211 / 230 |
| ldoc | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 398 / 419 / 513 / 418 / 499 |
| lnko | 1 / 0 / 0 / 0 / 1 | 0 / 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 308 / 221 / 232 / 261 / 314 |
| lde | 1 / 1 / 1 / 1 / 1 | 2 / 1 / 1 / 1 / 0 | 0 / 0 / 0 / 0 / 0 | 1 473 / 1 138 / 959 / 1 249 / 1 143 |
| snabb | 1 / 1 / 1 / 1 / 1 | 5 / 5 / 5 / 5 / 5 | 0 / 0 / 0 / 0 / 0 | 2 213 / 2 202 / 1 895 / 1 859 / 2 322 |
| ljtk | 1 / 1 / 1 / 1 / 1 | 0 / 1 / 0 / 0 / 0 | 0 / 0 / 0 / 0 / 0 | 859 / 765 / 769 / 628 / 661 |

### DR-04: unit probes and mutants
A throwaway `Probe68MemoTest` held TC 1, TC 2 and TC 4 of the requirements, run with
`test --rerun --tests '*Probe68MemoTest*'` on v1b. All pass. Mutations, each run alone except 1 and 4, which ran
together and failed in different tests:
- 1 (`MODIFICATION_COUNT` dependency): TC 1 red at the `assertSame` after the other-file edit.
- 4 (no sort): TC 2 red, `number`. Every `LuaImplicitFieldsTest` test stayed green under it.
- 5 (`associateBy`): TC 4 red.
- 6 (key on the arg-type text): TC 4 red.
Mutations 2 and 3 were not run. Controls on v1b, unmodified and green (test counts as of `cec16679`): `LuaImplicitFieldsTest` (5),
`LuaUnhostedClassResolutionTest` (6), `MemberEnumerationDestubTest` (3).

### DR-05: corpus control
`test -PwithCorpus --rerun --no-build-cache` on v1b: BUILD SUCCESSFUL in 27m 8s
(`corpus-proto1b.log`).

### DR-06: retention
One sweep (`retain1`) on v1b with a throwaway probe: both memo computes registered their file in a
weak map, and after each member's edit pass the sweep appended to `retain.tsv` the files whose memo
was live, those of them with no snapshot, and those of these whose AST was loaded (requirements
MAINT-68-06). Weakly held files of earlier members still count, so lines carry over between members.
Every memo-only file had its AST loaded. Largest lines, `memoOnlyLoaded` files and chars:
blinkcmp 17 / 547 540; differ, weakauras, ouf, omniinv 13 / 403 180; gitsigns 11 / 370 079;
opensmce 11 / 359 155; prism 11 / 328 929; kristal 8 / 286 251; telescope 5 / 285 899;
factoryplanner and rampant 4 / 93 892. At most 16 270 chars for kong to pokisample. Zero for luals,
fallo, facc to beequeue, and druid to ljtk. This probe ran no `System.gc()` before counting, so a
weakly held file not yet collected was counted. Within this run, each value is therefore at least
what a probe calling `System.gc()` first would have read at the same point. Another run, with its own
GC timing, can read differently. It is one run. Its misses are in DR-03.

### DR-07: walk count
One sweep at base with the walk counter of implementation plan Phase 0 (`walks-base`), one on v1b with
its change-side increments (`walks-change`); diffs `walks-base-probe.diff` and
`walks-change-probe.diff`. Assignment and class-tag walks, summed over all members:

| Run | Assignment | Class tag | Total |
|---|---|---|---|
| walks-base | 17 002 | 14 791 | 31 793 |
| walks-change | 1 177 | 617 | 1 794 |

The change total is 5.6 % of the base. No member's count of either kind is higher at change; the
members with no walk at base have none at change, and ouf and omniinv stay at one of each. Largest
per member: factoryplanner 6 265 / 8 696 → 107 / 119; prism 1 771 / 481 → 157 / 36; opensmce
1 605 / 286 → 245 / 13; blinkcmp 1 451 / 1 596 → 140 / 132.

These two sweeps are not timing samples. They ran while the builder was shared with another
session's runs, and their summed cold ms (81 722 and 75 021) are above every sweep of DR-03
(64 280 to 68 705). The walk count does not depend on timing; their misses and timeouts are not
used. Digests of `walks-change` equal `base1`'s on every compared row (cold 1 519, edit 1 949).

### DR-08: acceptance runs
Libvirt builder, worktree at the base commit (`1b3d2dc1` plus the plan) and at the change commit. Two
base sweeps, two change sweeps, no probe; summed cold ms 66 149, 69 188 (base), 70 674, 67 063 (change).

| Run | Cold misses | Edit misses | Timeouts | Timeouts outside factoryplanner |
|---|---|---|---|---|
| base 1 | 41 | 116 | 72 | 7 |
| base 2 | 41 | 124 | 75 | 6 |
| change 1 | 41 | 103 | 67 | 7 |
| change 2 | 42 | 113 | 78 | 6 |

MAINT-68-05: cold 42 <= 41 + 4; edit 113 <= 116 + 12; timeouts 78 <= 72 + 11; non-factoryplanner
timeouts <= 9. No rerun was needed. MAINT-68-03 (TC 5, base 1 against change 1, `luals` left out):
cold 1 514 rows compared, edit 1 933, none differ. TC 6: `test -PwithCorpus --rerun --no-build-cache`
BUILD SUCCESSFUL, with the corpus, torture and inspection-parity results of that run. MAINT-68-04
(TC 7, walk counter): base 17 249 assignment and 15 278 class-tag walks (32 527); change 1 202 and
649 (1 851), 5.7 % of base; no member and kind higher at change, all 53 pairs above 0 at base above 0
at change. MAINT-68-06 (TC 9): the largest `memoOnlyLoadedChars` is 488 823 (blinkcmp), under 700 000.
The full unit suite is green at the change commit (3 998 tests, 0 failures). Mutations 1 to 8b each
turn `LuaFileDeclarationScanTest` red for the reason named. The first run of mutation 6 keyed on
`LuaCatsClassTag.argType.text`, which is already the head name, so it was not the mutation the table
describes; it was rerun keying on the `LuaCatsArgType` child's text, and then fails with key `Box<T>`.

## See Also
- Requirements: [requirements.md](requirements.md)
- Design: [design.md](design.md)
