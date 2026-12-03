---
id: "BUG-126"
title: "druid's 818-line `druid_instance.lua` builds a type graph whose closure holds 1.19 million entries, so its own build takes 5–10 s"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-126: druid's `druid_instance.lua` has a type-graph closure of 1.19 million entries

## 1. Reproduction
The corpus member `druid` (`tooling/corpus/type-corpus.json`): `Insality/druid` at commit
`3eeb5c7ab701bd99503cc83ff5aa49cbeffbea24`, root `druid`, target LuaJIT 2.1, definition libraries as
the manifest provisions them. Copy the root into a light fixture as `LuaSnapshotCostSweepTest` does and
read `LuaTypesSnapshot.forFile(file).getErrors()` on `druid/system/druid_instance.lua` (818 lines), with
`LuaSnapshotBuildMeter` recording the file's own build.

## 2. Expected vs Actual Behavior
**Expected.** The file's own build is under 250 ms cold and after an edit (the v0.21.22 goal), and the
graph's closure is in proportion to the file. luals `script/parser/compile.lua`, 5 164 lines, has a
closure of 158 840 entries (BUG-97 §9).

**Actual.** Measured on main `cd78d93c`:

| Measure | Value | Where |
|---|---|---|
| closure (`closureSize`, the sum of every variable's up- and down-set) | 1 185 540 | GCE builder, one cold read |
| pair attempts (`pairAttemptCount`) | 614 240 | same read |
| own build, cold | 5 670 ms | full sweep, libvirt builder |
| own build, cold | 8 608–10 043 ms over 4 reads | GCE builder with JFR on |
| own build, each of 6 reads after appending `"\n"` | 8 548–9 994 ms | GCE builder with JFR on |
| whole read after each of those edits | 26 725–28 480 ms, 36–46 builds | same |
| errors reported | 140, on every read | same |

The closure is 7.5 times compile.lua's for a file one sixth its length, while its pair attempts are
under a third of compile.lua's 2 064 383. The cost tracks the closure, not the pairs.

A JFR profile of the GCE run (26 631 execution samples, all five probe reads) puts the checker frames
first: `checkNodePairs` 10.6 % of samples with a Lunar frame on top, `MemberLog.append` 9.1 %,
`LuaCheckedPairs.forEachInCreationOrder` 6.9 %, `LuaCheckedPairs.forUse` 6.6 %, `OrderedSet.iterator`
4.8 %, `MemberLog.extendedBy` 4.3 %. The top JDK frames are `IdentityHashMap.get`/`put`/`resize`
(20.6 % together). 62.9 % of samples fall inside dependency builds (`resolveModule`).

After an edit to `druid_instance.lua`, 36–46 dependency snapshots are rebuilt although none of those
files changed and none of them requires `druid_instance.lua` (only `druid/druid.lua` does). They are
built inside `druid_instance.lua`'s own build, which is the case MAINT-70 describes; that this is the
mechanism is not established.

`druid/druid.lua` (249 lines) is slow on its first build only (4 322 ms cold, 22 ms after an edit in
the sweep) and is MAINT-68's.

## 3. Not established
- Which variables hold the large up- and down-sets, and whether one value fans out to most of the
  file's variables. A histogram of set sizes by variable is the next measurement.
- Whether the closure is correct for this code or an artefact of how a construct is modelled.
- How much of the own build BUG-97's remaining work removes: it targets the same checker frames.

## 4. Related
- [[BUG-96]] §8: this file shares that bug's cause, per-annotation class copies (BUG-96 §8.2, DR-1,
  measures this file with and without a shared conversion per class).
- BUG-97: the same checker frames on compile.lua, where the cost tracks the pair count.
- MAINT-61: lists this file among the own builds over target (`files-over-target.md`). Its
  `risks-and-gaps.md` Gap 2.1 attributes the remaining cost to walks and pair volume.
- MAINT-70: rebuilds of readers built inside another file's in-progress build.
- MAINT-68: `druid/druid.lua`'s first build.
