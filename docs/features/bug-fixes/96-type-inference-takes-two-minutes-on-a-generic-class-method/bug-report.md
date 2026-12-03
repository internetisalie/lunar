---
id: "BUG-96"
title: "fallo's `init.lua` has an own snapshot build that does not finish within 60 seconds"
type: "bug"
parent_id: "BUG"
status: "in_progress"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-96: fallo's `init.lua` has an own snapshot build that does not finish within 60 seconds

## Scope (MAINT-60 Phase 3)
MAINT-60's sweep (design 3.3, `attribute`) files this bug for one cause: **the own build of fallo
`lua/fallo/init.lua`** is the only build that takes 250 ms or more because of that file alone and is not
shared with other files. Its cold read hit the 60 s deadline with 60 016 ms of its own self time and 7
builds (DR-06, DR-08: 970 215 checked pairs in one pass, cancelled in pass 1), so its after-edit pass is
`not-run` and is filed here as unmeasured. Any other file whose dominant dependency is this one is
filed here too; the sweep found none. The profile in section 4 locates the time in `checkNodePairs`,
`VariableElement.resolveRead`/`resolveWrite` and `LuaGraphType$Table.hashCode`. Fixing it must keep
MAINT-60-03: audit, conformance and sweep digests unchanged or each difference recorded. MAINT-60-04's
workload on `init.lua` is added by this fix.

### Files over target
Generated from the union of three MAINT-60 Phase 3 sweeps (libvirt builder, commit `9fb91435`). A pass
is here when it missed in at least one run and the item most of those runs filed it under is this
one (on a tie, the second run's). *Value* is the largest time measured, or the status when a run did
not complete the pass.

| Member | File | Bound | Value | Runs missed | Cause |
|---|---|---|---|---|---|
| fallo | `lua/fallo/init.lua` | cold-250 | timeout | 3/3 | own build |
| fallo | `lua/fallo/init.lua` | edit-250 | not-run | 3/3 | unmeasured |

Found by MAINT-56's representative run. Its `fallo` member is one 514-line file and took 6 821 s to
measure (`[type-corpus:fallo] files=1 population=149 sites=53 elapsedMs=6821246`). MAINT-54's harness
reads the file's type snapshot up to three times per site.

## 1. Reproduction
Confirmed reproduction: the whole of `lua/fallo/init.lua` (§4: 120 459 ms). The 40-line cut below was
measured at 128 648 ms once and at 364 ms in §4's setup, so it is not a confirmed reproduction.

The corpus member `fallo` (`tooling/corpus/type-corpus.json`): `NTBBloodbath/fallo` at commit
`b95e4996477e4f023bf1b86190c946476cca210e`, file `lua/fallo/init.lua`, target Standard Lua 5.4. The
file below is its lines 1–10 followed by lines 430–459, unchanged:

```lua
---Rust-like Result type for structured error handling

---@alias Error { message: string?, source: string?, stack: string? }
---
---@generic T, E: string|Error
---@class Result<T, E>
---@field ok boolean|function True for success (Ok), false for error (Err)
---@field value T Contained value when ok=true
---@field error E Contained error when ok=false
local Result = {}
---Add context message to an error
---The context is prepended to the existing error message, creating a chain of contexts
---For success Results, returns self unchanged
---@generic T, E
---@param self Result<T, E>
---@param message string Context message to attach
---@return Result<T, E> New Result with enriched error message or self if Ok
function Result:with_context(message)
   if self.ok then return self end

   local err = self.error
   if type(err) == "table" then
      -- Shallow-copy the error to keep immutability
      local copy = {}
      for k, v in pairs(err) do
         copy[k] = v
      end

      -- Prepend context to the existing message
      local original_message = err.message or tostring(err)
      copy.message = message .. ": " .. original_message

      return Result.err(copy)
   else
      -- For string errors, structure and add context
      local structured = Result.structure_error(err, 2)
      structured.message = message .. ": " .. (structured.message or tostring(err))
      return Result.err(structured)
   end
end
```

In a `BasePlatformTestCase` (light fixture, builder `libvirt`, GoLand 2026.2.3 test platform), pin the
target to Standard Lua 5.4. Add the file with `myFixture.addFileToProject("v.lua", text)`, then time
`LuaTypesSnapshot.forFile(file).getErrors()`.

## 2. Expected vs Actual Behavior
- **Expected**: a 514-line file is analysed in well under a second.
- **Actual**: 128 648 ms, 13 errors. Measurements on the whole file and on its parts (one run each):

| input | ms | errors |
|---|---|---|
| whole `init.lua` (514 lines), first read | 130 286 | 246 |
| whole `init.lua` after appending a newline, three times | 124 904, 123 663, 128 421 | 246 |
| `init.lua` cut after line 436, before `with_context` | 1 906 | 70 |
| `init.lua` cut after line 459, after `with_context` | 111 205 | 234 |
| the 40-line file above | 128 648 | 13 |
| lines 1–429, then `with_context` without its doc comment | 72 616 | 137 |
| lines 1–436, then `with_context` keeping only the `then` branch | 99 373 | 168 |
| lines 1–436, then `with_context` keeping only the `else` branch | 108 498 | 168 |
| lines 1–436, then `with_context` without the `for k, v in pairs(err)` loop | 120 197 | 176 |
| whole `init.lua` with every `---@generic` line removed and `Result<…>` written `Result` | > 900 000, stopped | — |

- EDT stack 25 s into the whole-file read: `VariableElement.resolveWrite` → `writeWith` → `resolveWrite`
  repeated (`LuaTypeNodes.kt:215`, `:148`), deepest frame `VariableElement.resolveWrite$flatten`
  (`LuaTypeNodes.kt:206`) adding to a `HashSet`, which calls `LuaGraphType$Table.hashCode` →
  `AbstractMap.hashCode`.

## 3. Related
[[BUG-97]]: the same frames in a whole-directory slowdown. MAINT-56's `results.md` records `fallo` as
timed out, so its rule weights are to be re-measured after this bug is fixed.

## 4. Profile
Measured 2026-11-10 on `d64890df`, builder `libvirt`, GoLand 2026.2.3 test platform, test JVM JBR
25.0.4. A throwaway light-fixture test, not committed, pinned Standard Lua 5.4 with
`CorpusTarget.pin(project, LuaLanguageLevel.LUA54)`, added each input with
`myFixture.addFileToProject`, and timed one `LuaTypesSnapshot.forFile(file).getErrors()` on the EDT.
Each input ran in its own test method. Run:
`builder-run libvirt "test --rerun --no-build-cache --tests '*ProbeBug96*' -PjfrProfile"`.
`-PjfrProfile` is the build's Java Flight Recorder switch: `settings=profile`, `stackdepth=1024`,
`DebugNonSafepoints`.

| input | ms | errors |
|---|---|---|
| the 40-line file of §1 | 364 | 21 |
| the 40-line file of §1, with the representative audit's `setUp` (settings subscriber, no definition libraries) | 86 | 21 |
| whole `init.lua` (514 lines) | 120 459 | 881 |

**In this setup the 40-line file of §1 does not reproduce the slowdown**: 364 ms, compared with
128 648 ms in §2, and 21 errors, compared with 13. The whole file reproduces it (120 459 ms), but with
881 errors, compared with 246 in §2. What made the 40-line file slow in §2's measurement has not been
found. The profile below is of the whole file.

**Samples.** The analysis counts JFR execution samples taken between the probe's BEGIN and END
timestamps, on any thread whose stack has a `net.internetisalie` frame. All 11 288 samples are on
`AWT-EventQueue-0` (about 94 per second, consistent with the 10 ms period). Mean stack depth is 199.
Two stacks reached the 1 024-frame cap. In 99.9 % of samples, one `LuaTypesVisitor.buildSnapshot`
frame is on the stack, so the cost is within this file's own snapshot and not in other files.

Top frames by self time (the frame on top of the stack):

| samples | % | frame |
|---|---|---|
| 2 419 | 21.4 | `java.util.HashMap.putVal` |
| 1 473 | 13.0 | `java.util.Objects.hashCode` (all at line 97) |
| 815 | 7.2 | `java.util.LinkedHashMap$LinkedHashIterator.nextNode` |
| 730 | 6.5 | `VariableElement.mergeTableDemands` (693 at line 395) |
| 512 | 4.5 | `java.lang.String.hashCode` |
| 449 | 4.0 | `kotlin.jvm.internal.Intrinsics.areEqual` |
| 364 | 3.2 | `VariableElement.resolveWrite` |
| 251 | 2.2 | `java.util.LinkedHashMap.afterNodeAccess` |
| 236 | 2.1 | `java.util.HashMap.hash` |
| 233 | 2.1 | `kotlin.sequences.FilteringSequence$iterator$1.calcNext` |
| 207 | 1.8 | `java.util.AbstractMap.hashCode` |
| 202 | 1.8 | `java.util.HashSet.add` |
| 196 | 1.7 | `VariableElement.resolveWrite$flatten` |
| 161 | 1.4 | a `VariableElement` lambda (`invoke`) |
| 152 | 1.3 | `java.util.HashMap$Node.getKey` |

Self time attributed to the topmost `net.internetisalie` frame (the Lunar frame that made the
library call):

| samples | % | frame |
|---|---|---|
| 2 546 | 22.6 | `LuaGraphType$Table.hashCode` |
| 2 154 | 19.1 | `VariableElement.mergeTableDemands` |
| 1 171 | 10.4 | `VariableElement.resolveRead` |
| 1 146 | 10.2 | `VariableElement.resolveWrite` |
| 863 | 7.6 | `LuaTypeGraph.checkNodePairs` |
| 841 | 7.5 | `VariableElement.resolveWrite$flatten` |
| 286 | 2.5 | `OrderedSet.add` |
| 190 | 1.7 | `LuaGraphType.getMembers` |
| 165 | 1.5 | `VariableElement.writeWith` |
| 162 | 1.4 | a `VariableElement` lambda (`invoke`) |
| 154 | 1.4 | `LuaGraphType.displayName` |
| 145 | 1.3 | `LuaGraphType$Table.equals` |
| 135 | 1.2 | `LuaGraphType$Undefined.equals` |
| 117 | 1.0 | `LuaGraphType$Function.hashCode` |
| 114 | 1.0 | `VariableElement.resolveRead$lambda$1` |

Inclusive time (samples with the method anywhere on the stack, counted once per sample). The list
excludes the probe, `forFile`, the recorder, PSI `accept` and visitor dispatch, and lambdas:

| samples | % | method |
|---|---|---|
| 11 236 | 99.5 | `LuaTypeGraph.checkTypes` → `runFixedPointPass` |
| 11 232 | 99.5 | `LuaTypeGraph.checkNodePairs` |
| 8 551 | 75.8 | `LuaTypeGraph.checkAdmittedPair` |
| 6 835 | 60.6 | `LuaTypeGraph.checkCompatibility` |
| 5 419 | 48.0 | `LuaTypeGraph.isCompatible` |
| 5 142 | 45.6 | `LuaTypeGraph.isFunctionCompatible` |
| 5 079 | 45.0 | `VariableElement.getWrite` |
| 5 078 | 45.0 | `VariableElement.resolveWrite` |
| 4 993 | 44.2 | `VariableElement.writeWith` |
| 3 868 | 34.3 | `VariableElement.getRead` |
| 3 865 | 34.2 | `VariableElement.resolveRead` |
| 3 682 | 32.6 | `VariableElement.resolveWrite$flatten` |
| 2 546 | 22.6 | `LuaGraphType$Table.hashCode` |
| 2 159 | 19.1 | `VariableElement.mergeTableDemands` |
| 729 | 6.5 | `LazyValueElement.writeWith` |

`LuaGenericInstantiation$BindingReader.resolvedOnce` is at 6.4 %, and `checkTableCompatibility` is at
6.0 %.

**Allocation**: `jdk.ObjectAllocationSample`, 28 510 samples in the window, whose weights sum to an
estimated 19 286 MB.

| class | % of weight | | topmost Lunar frame | % of weight |
|---|---|---|---|---|
| `LinkedHashMap$LinkedKeyIterator` | 19.1 | | `LuaGraphType$Table.hashCode` | 15.8 |
| `LinkedHashMap$Entry` | 17.7 | | `VariableElement.resolveRead:245` | 12.4 |
| `Object[]` | 16.2 | | `VariableElement.resolveWrite$flatten:206` | 11.1 |
| `HashMap$Node[]` | 8.4 | | `VariableElement.mergeTableDemands:395` | 6.2 |
| `LinkedHashMap$LinkedEntryIterator` | 6.8 | | `LuaTypeGraph.checkNodePairs:406` | 6.0 |

Over the whole recording, which also covers platform start-up and the two fast inputs, `jfr view
hot-methods` ranks `HashMap.putVal` (17.8 %), `Objects.hashCode` (10.8 %),
`LinkedHashIterator.nextNode` (6.0 %) and `VariableElement.mergeTableDemands` (5.4 %) first. `jfr
view allocation-by-class` ranks `LinkedHashMap$LinkedKeyIterator` (14.8 %),
`LinkedHashMap$Entry` (13.8 %), `Object[]` (13.5 %) and `byte[]` (12.1 %) first.

Not established: call counts, because sampling does not give them. Also not established: why the
error counts differ from §2's.

## 5. Root cause
Measured on `51dc06bb`, builder `libvirt`, GoLand 2026.2.3 test platform, with temporary counters in
the engine and the light-fixture probe of §4 (Standard Lua 5.4, one `getErrors()` on the whole file).
On this commit the build takes 862–874 s and reports 1 537 errors, not §4's 120 s and 881.

**The graph is 74 290 nodes for a 514-line file, and every node is built before checking starts.**
25 500 of them are variables. 71 000 come from `LuaGraphType.fromLuaType` on the file's 32
`Result<…>` annotations (`---@param self Result<T, E>`, `---@return Result<U, E>` and the rest).
Each conversion builds every member of every `Result` instantiation the class's own signatures
name (`Result`, `Result<>`, `Result<T>`, `Result<T, E>`, `Result<T, F>`, `Result<U, E>`,
`Result<T[], E>`), which is about 2 300 nodes per annotation. The `visited` map that shares an
instantiation is per conversion, so the 32 annotations make 32 independent copies.

**Checking wires the copies into clusters, and the pairs grow with the cluster.**
`checkTableCompatibility` joins a value's member to the matching demand member in both directions,
so the copies of one member merge into one cluster. By the end of pass 1 the largest up-set holds
973 nodes and the largest down-set 1 923. Pass 1 admits 3 641 293 pairs and adds 4 216 181 edges.
It takes the whole build, and the 5 s limit in `checkTypes` then stops the fixed point after that
one pass, so the findings are the product of a single pass.

**Every resolution walks the cluster's closure, and every edge invalidates the memo.** Up-sets are
transitively closed, so a `write` walk iterates the up-set of each variable it reaches: O(k²) for a
cluster of k. Pass 1 opens 237 509 `write` and 188 126 `read` walks that miss the root memo, because
one of the 4.2 million edge additions has moved the revision since the last one. Those walks make
2 856 793 225 `resolveWrite` calls, iterate 5 405 672 896 up-set entries and make 1 124 185 189
`resolveRead` calls.

**What the profile's leads were.** `LuaGraphType$Table.hashCode` is the `write` walk building a set
per visited variable: each frame hashed every value of its up-set into its own set, and each caller
flattened the returned union into its set again. That is 2 592 036 866 insertions in pass 1, and a
`Table`'s hash walks its member map each time. `mergeTableDemands` is the `read` walk's equivalent:
each frame merges every table demand of its down-set, 367 617 106 tables in 4 339 916 merges. Both
are costs of the walk, not causes; caching `Table.hashCode` is unsafe in any case, because a
`Table`'s member map is filled after construction (`classTable`, `visitTableConstructor`).

## 6. Fix
The `write` walk keeps one result set for the whole walk instead of one per visited variable, and
skips a `ValueElement` it has already met (`WriteWalk` in `LuaTypeNodes.kt`). A frame's set held
its subtree's values in first-encounter order, so the single set holds the same types in the same
order. Variables are visited in the same order, so every lazy node sees the same guard. A
differential that ran the old walk beside the new one at every entry found no difference over 29 115
comparisons on the first 200 000 pairs of this file. Pass 1's insertions fall from 2 592 036 866 to
26 139 798.

| | run 1 | run 2 | run 3 | errors |
|---|---|---|---|---|
| before (`51dc06bb`) | 873 841 ms | 869 954 ms | 862 483 ms | 1 537 |
| after | 495 573 ms | 485 773 ms | 484 034 ms | 1 537 |

The sorted finding lists (offsets, severity and message) are identical in all six runs.
`LuaTypeGraphWriteWalkTest` asserts that a walk over a 40-variable cluster offers each of its three
values once, and that the walk matches the old nested walk, union order included, at every root.

**A table check builds the value's member map once.** `checkTableCompatibility` and
`isStructurallyCompatible` called `value.getMembers()` once per member of the use, and each call
copies every supertype's members into a new map. In a JFR profile of this file taken with an
experimental cluster collapse, 41 % of check samples were in `LuaGraphType.getMembers`. Both now
build the map once per check. These are the only two places in `src/main` that rebuild it per member.
The map is a function of the table's `localMembers` and `superTypes`, which are filled only while
`fromLuaType` or `visitTableConstructor` builds the table. Nothing in a check builds into an existing
table: it adds edges and resolves nodes, and a lazy value that converts a type builds a new table.
So the map cannot change between the hoist and its uses.

Measured on `ee04d88c`, builder `libvirt`, the light-fixture probe of §4, one cold read per run
(luals `script/parser/compile.lua` is [[BUG-97]]'s file, read with its source path):

| | run 1 | run 2 | run 3 | errors |
|---|---|---|---|---|
| fallo `init.lua`, before | 518 575 ms | 508 776 ms | 512 227 ms | 1 537 |
| fallo `init.lua`, after | 483 683 ms | 471 090 ms | 473 549 ms | 1 537 |
| luals `compile.lua`, before | 28 006 ms | 27 769 ms | 29 750 ms | 716 |
| luals `compile.lua`, after | 23 760 ms | 22 733 ms | 22 966 ms | 716 |

The sorted finding lists are byte-identical in all twelve runs. Without the collapse the gain on this
file is about 7 %, not the prototype's 43 %, because the walks of §7 dominate.
`LuaTableCheckMemberMapTest` counts how often the value's member map is copied during one check, and
asserts the count is the same for a use of 1 member and of 8. With either hoist removed, the count rises
by 7.

## 7. Residual
The build is still about 475 s against a 250 ms target, so this bug stays open. What remained after the
walk fix, in the same instrumented run (553 s of check):

- **`read` walks, 313 s.** The `read` walk has the same O(k²) shape, but its fold (first demand wins,
  table demands merge, a trait outranks tables) is not a set union, so a single accumulator would
  not give the same result.
- **`write` walks, 128 s**, now iterating entries rather than hashing them.
- **Edge propagation, 29 s, and the rest of checking, about 83 s.**
- **A dependency memo would remove about 40 % of the walks.** A walk's result depends only on the
  up- or down-sets of the variables it visited. Recording those and their sizes would let a root
  reuse a result whose sets have not grown since. 89 338 of 237 509 `write` misses and 79 243 of
  188 126 `read` misses would have hit, with no mismatch. It is not shipped: it holds about 74
  variables per memo while checking runs, and it leaves the time in minutes.

**Sharing one conversion per class per graph is fast but not sound as it stands.** A per-graph
cache in `fromLuaType`, keyed on the `LuaClassType` instance (the type manager interns a declaration,
and `LuaGenericSubstitution.instantiate` interns an instantiation per argument list), takes this file's
graph to 5 284 nodes. Checking then reaches a fixed point in 3 passes, well inside `checkTypes`'s 5 s
limit, and the whole read takes 0.86–1.9 s (three runs, `libvirt`). Its findings fall from 1 537 to
503, and on this file every removed finding is an artefact of the copies or a wrong ERROR. But the
full suite has 11 failures with it, and three of them are regressions on correct code:

- `ChainedCallResultTypeTest`: four tests gain *`fun() | fun()` is not assignable to `fun()`* on
  correct code, and `getGeneric(h):resolve():owner()` loses its type `Holder`.
- `TargetTenDrSpikeTest.testDr02ConstructorInfersItsClass`: `f:` after
  `local f = wx.wxFileName("x")` no longer offers `GetFullPath`.

The cause is that a per-annotation copy carried meaning. Checking joins a value table's members to a
demand table's members in both directions (`checkTableCompatibility`). In the declaring file (inferred
from per-instance member dumps; the join site was not traced), the
`@class` local's own table, holding the method body's function, is joined to the class conversion.
With copies, that join reached only the conversion at that site, and a `---@return wxFileName`
elsewhere kept a member holding only the declared `fun(): string`. With one shared table, every
annotation of the class sees the joined body function too, so the member becomes
`fun(): string | fun(): string`. `graphTypeToLuaType` then carries that union into the class types
other files read. Colon completion skips a member whose type is not a `Function`, and a call-shape
demand fails against the body's arm. Sharing needs a design that keeps an annotation's declared
members separate from values joined into the class elsewhere; that is not a change to `fromLuaType`
alone.

## 8. Part 3: one class conversion per graph, read through per-annotation overlays

### 8.1 Probes
Executed 2026-11-29 on main `d36a1f7b` (BUG-97 Part 4 included), builder `libvirt` (load < 1.00, no
other build), GoLand 2026.2.3 test platform. Each prototype is a throwaway patch over `src/main`; none
is committed. The probe is one light-fixture test class per run, one cold read per method:

- **fallo**: `lua/fallo/init.lua` added with `myFixture.addFileToProject`, Standard Lua 5.4 pinned with
  `CorpusTarget.pin`, as in §4.
- **druid**: the BUG-126 setup: the `druid` root copied in, `CorpusTarget.memberTarget` pinned, the
  manifest's definition libraries provisioned, `druid/system/druid_instance.lua` read.
- **lazynvim `lua/lazy/manage/runner.lua`, kristal `src/engine/game/battle/solid.lua`**: the same member
  setup. Each prints its findings and the `getValueType` of the expression under the finding, along
  with that type's table members (`read` and `write`).
- **Error dump**: `LuaSnapshotCostSweepTest.readTimed` temporarily patched to append every cold read's
  sorted `offset:severity:message` list to `build/snapshot-cost/errors.jsonl`.

Each read prints `ms` (the whole `getErrors()`), the file's own build self time from
`LuaSnapshotBuildMeter`, the finding count, and the graph's meters: `nodes` (`graph.nodes.size`, a
test-only accessor the probe adds), `closureSize()` and `pairAttemptCount()`. Every meter and finding
count was identical on every read of one variant; the times are per read.

### 8.2 DR-1: the unsound share on current main
DR-1 re-applies the per-graph cache of §7 (every annotation receives the one table converted for its
`LuaClassType`).

| | fallo own build | fallo nodes | fallo closure | fallo pairs | fallo findings | druid own build | druid nodes | druid closure | druid pairs | druid findings |
|---|---|---|---|---|---|---|---|---|---|---|
| base `d36a1f7b` | 80 997 ms | 74 290 | 176 959 | 9 451 672 | 312 | 6 799–7 940 ms | 1 770 234 | 1 185 540 | 614 240 | 140 |
| DR-1 shared table | 637–725 ms | 5 284 | 21 913 | 299 684 | 1 113 | 687–783 ms | 228 723 | 155 992 | 85 409 | 134 |

**BUG-126 has this bug's cause.** One conversion per class takes druid's graph from 1.77 million nodes
to 229 000 and its closure from 1 185 540 to 155 992; its own build falls by a factor of ten. The
guard set of §7 fails exactly as it did on `51dc06bb`: the same 11 tests
(`ChainedCallResultTypeTest` ×5, `TargetTenDrSpikeTest.testDr02ConstructorInfersItsClass`,
`LuaAnnotatedClassDiagnosticsTest.declaredParamViolationKeepsItsFiveErrorTierDiagnostics`,
`LuaMemberDemandHubTest` case04 and case06, `LuaTypeGoldenShapesTest`, `LuaTypeGoldenMemberFilesTest`).

The base fallo read finds 312 findings where §6 found 1 537: on this commit the build is cut short by
`checkTypes`'s pass budget, so the base findings are not a fixed point and are not an oracle for this
file. The finding comparisons below are therefore made by location (§8.6), and on druid, whose base
does converge.

### 8.3 Root cause
Per-annotation copies are the cost: each `fromLuaType` of a class annotation builds every member of
every instantiation the class's signatures reach (§5), so fallo's 32 `Result<…>` annotations and
druid's 150 annotation lines build most of their graphs' nodes, and checking then joins the copies into
clusters whose closure the walks pay for.

The copies are also load-bearing. The prototypes below separate three roles a copy played, each
proven by a variant that removed it and the tests or findings that then changed:

1. **A top-level conversion is a per-annotation meeting point.** Every site that reaches one annotated
   variable is joined to the same copy's member nodes, so a write at one site meets a declared demand
   another site attached there. Without it (DR-5) `m.x = true` after `---@type integer m.x = 1` on a
   `---@class` local drops from ERROR to HYPOTHESIS, and conformance cases
   `assign-type-mismatch-006/-007/-016` go from `agree` to `missed`.
2. **A nested conversion is private to its annotation.** A class table reached through a member's type
   or a signature slot (`Holder.gen : Gen`, the return of `Gen:resolve()`) belonged to one copy, so a
   join into it reached only that annotation's readers. Shared (DR-1, DR-3, DR-5), the joins from the
   declaring file's `@class` local and method bodies reach every reader: `getGeneric(h):resolve()`
   gains *`Gen | Gen is not assignable to { ... }`* and loses its type `Node`.
3. **A declared parameter node aggregates what reaches it within one annotation.** Its demand reports
   at ERROR tier only when the value is certain. Cloned per edge (DR-6), each clone sees one reaching
   value, so lazynvim `lua/lazy/manage/process.lua` lines 92, 165 and 172 rise from HYPOTHESIS to ERROR
   on a pre-existing misreading, and `declaredParamViolationKeepsItsFiveErrorTierDiagnostics` loses its
   *`string | number is not assignable to string`*. Shared by every annotation of its class (DR-8),
   the arguments of different classes meet in it, and factoryplanner `Factory.lua` rises from 17 to 69
   ERRORs (§8.9).

The design therefore shares the conversion's structure, keeps role 1 and role 3 per top-level
annotation, and keeps role 2 per join. Each overlay's member functions get their own declared
parameter nodes, and no declared parameter node is cloned per edge.

### 8.4 Designs measured
Every variant was run on fallo (three reads), druid (two reads) and the guard set. DR-6, DR-8 and DR-9
were also run on the full suite with `-PwithCorpus`, and DR-8 and DR-9 on the type-corpus sweep with
§8.1's error dump.

| DR | Mechanism | fallo own | druid own | druid closure | Fails (guard set or full suite) | Verdict |
|---|---|---|---|---|---|---|
| DR-1 | one table per class, given to every annotation | 637–725 ms | 687–783 ms | 155 992 | the 11 of §8.2 | unsound: roles 1, 2 |
| DR-2 | DR-1's structure, and each top-level conversion an overlay table with its own member nodes | 1 117–1 651 ms | 967–1 228 ms | 218 590 | `ChainedCallResultTypeTest` ×5, hub, golden | role 2 missing |
| DR-3 | DR-1, and `checkTableCompatibility` joins one way when either side is the shared table | 123–186 ms | 1 278–1 470 ms | 289 982 | `testChainedMismatchStillReported`, `LuaAnnotatedClassDiagnosticsTest` ×3, hub ×6; fallo 312 → 24 findings | loses real checks |
| DR-4 | DR-2 and DR-3 together | 1 274–1 824 ms | 1 134–1 249 ms | 218 954 | as DR-2 | role 2 missing |
| DR-5 | DR-1, and every edge with an endpoint in the shared structure redirected to a clone per (shared node, partner) | 147–248 ms | 678–824 ms | 154 895 | 23 in the full suite, including `LuaFieldAssignmentReportTest` ×3, `LuaCatsConformanceTest`, `LuaDotCallExplicitSelfTest` ×2, `LuaMemberResolutionTest.aSuffixedColonCallResolvesThroughTheReceiversType`, `MemberEnumerationGoldenTest` | role 1 missing |
| DR-6 | DR-2's overlays and DR-5's clones, declared parameter nodes cloned too | 383–447 ms | 1 195–1 286 ms | 215 478 | 11 in the full suite: meters, golden, `declaredParamViolation…`; lazynvim severity rise (§8.3 role 3); `LuaScheduleIndependenceTest` closure digest | role 3 broken per edge |
| DR-7 | DR-6 with clones numbered by their pair in `closureDigest` | — | — | — | `LuaScheduleIndependenceTest` green | digest fix holds |
| DR-8 | DR-7 without cloning declared parameter nodes | 431–603 ms | 991–1 061 ms | 215 604 | 10 in the full suite, every one a meter, a golden or a pinned finding list; the sweep adds ERRORs in factoryplanner `Factory.lua` (17 → 69) and `District.lua` (5 → 6) and kristal `solid.lua` (3 → 11) | role 3 shared across annotations |
| **DR-9** | **DR-8, and each top-level overlay's declared member functions given their own declared parameter nodes (§8.5)** | **978–1 066 ms** | **1 161–1 687 ms** | **223 993** | **10 in the full suite, every one a meter, a golden or a pinned finding list; the sweep adds ERRORs only under waiver W2, and the `-PwithCorpus` findings only under W1 (§8.6)** | **chosen** |

DR-7 measured the closure under both schedules with each clone, its value and its demand numbered by
its `(creationOrder(shared), creationOrder(partner))` pair instead of creation order: the digests are
equal (`LuaScheduleIndependenceTest` passes). With creation order they differ
(`144/3830353543134216301` against `144/6934187086021792737`) while the finding rows are equal, because
clones are made in the order the schedule meets their pairs. §8.5 keeps the pair as the sort key and
numbers clones by rank.

DR-9's own-build times are from one session on `9e81db28` with §8.5 applied, three fallo reads and two
druid reads. Each read's meters were identical: fallo 18 283 nodes, closure 25 492, 270 836 pair
attempts, 212 findings; druid 328 467 nodes, 137 findings. The whole `getErrors()` took 1 040–1 131 ms
on fallo and 4 200–5 927 ms on druid, against base's 81 060 ms and 21 350–21 900 ms (§8.2).

### 8.5 Fix
Files: `LuaGraphType.kt` and `LuaTypeGraph.kt` in `src/main/kotlin/net/internetisalie/lunar/lang/psi/types/`
(package `net.internetisalie.lunar.lang.psi.types`). Line numbers are at `9e81db28`; neither file differs
from `d36a1f7b`. The prototype that §8.6 measures is this section plus test-only instrumentation
that is not part of the fix: a `cloneCount` counter in `cloneFor` (the `addEdge` mutant of §8.7 step 1
disables the redirect through it), an unused `sharedTables` set with `isSharedTable`, and
`LuaTypesSnapshot.nodeCount()` over the production `LuaTypeGraph.nodes` (`LuaTypeGraph.kt:133`) for
§8.1's probe.

**State on the graph (`LuaTypeGraph`).** Added beside `rootResolutions` (`LuaTypeGraph.kt:129`), all
`private` unless marked:
- `internal class SharedClass(val table: LuaGraphType.Table, val memberTypes: MutableMap<String, LuaGraphType>)`.
  `memberTypes` is mutable because `convertCanonicalMembers` fills it after registration; the class is
  `internal` to the types package and nothing else writes it.
- `sharedClasses = java.util.IdentityHashMap<LuaClassType, SharedClass>()`, read by
  `internal fun sharedClass(type: LuaClassType): SharedClass?` and written by
  `internal fun putSharedClass(type: LuaClassType, shared: SharedClass)`. Identity is the key: the type
  manager interns a declaration and `LuaGenericSubstitution.instantiate` an instantiation (§7).
- `internal var sharedBuildDepth: Int = 0`, raised for the duration of a canonical build.
- `declaredParamTypes = java.util.IdentityHashMap<VariableNode, LuaGraphType>()`, written by
  `internal fun recordDeclaredParam(node: VariableNode, type: LuaGraphType)` and read by
  `internal fun declaredParamType(node: VariableNode): LuaGraphType?`.
- `sharedNodes = java.util.IdentityHashMap<TypeNode, (VariableNode) -> LuaGraphType>()`, written by
  `internal fun markShared(node: VariableNode, cloneSetup: (VariableNode) -> LuaGraphType)`. The setup
  gives a clone the shared node's demand and returns the declared type its value carries.
- `sharedClones = java.util.IdentityHashMap<TypeNode, java.util.IdentityHashMap<TypeNode, VariableNode>>()`,
  one clone per (shared node, partner).
- `class CloneRecord(val pair: Long, val nodes: List<TypeNode>)` and `cloneRecords = ArrayList<CloneRecord>()`;
  `digestOrders = java.util.IdentityHashMap<TypeNode, Int>()`.

**Conversion (`LuaGraphType.Companion`).** `fromLuaType`'s class arm (`LuaGraphType.kt:370`) becomes
`is LuaClassType -> if (graph.sharedBuildDepth > 0) canonicalClass(type, graph).table else overlayClass(type, graph, visited)`.
`classTable` (`:446`) is deleted and replaced by these functions:

- `internal fun canonicalClass(type: LuaClassType, graph: LuaTypeGraph): LuaTypeGraph.SharedClass` returns
  `graph.sharedClass(type)` when present. Otherwise it builds `classTable`'s table (same `className`,
  `isExact = true`, `metamethods` filter over `type.getMembers().keys`), wraps it in a `SharedClass` with
  an empty `LinkedHashMap`, registers it with `putSharedClass` **before** converting any member, and
  calls `convertCanonicalMembers`. It returns the `SharedClass`.
- `private fun convertCanonicalMembers(type: LuaClassType, shared: LuaTypeGraph.SharedClass, graph: LuaTypeGraph)`
  raises `graph.sharedBuildDepth`, then, under a fresh `visited` map seeded with `type → shared.table`:
  for each `type.getMembers()` entry it calls `convertedNodeFor(member.type, graph, visited)` (`:511`),
  adds `graph.convertedMemberUse(node, graphType)` to the node's down-set, calls
  `graph.markShared(node) { clone -> clone.downSet.add(graph.convertedMemberUse(clone, graphType)); graphType }`,
  and stores the node in the table's member map and `graphType` in `shared.memberTypes`. It then
  converts each of `type.superTypes` with `fromLuaType` into the table's supertype list, and lowers
  `sharedBuildDepth` in a `finally`.
- `internal fun overlayClass(type: LuaClassType, graph: LuaTypeGraph, visited: MutableMap<LuaType, LuaGraphType>): Table`
  takes `canonicalClass(type, graph)` and returns a new `Table` with the same `className`,
  `isExact = true` and the canonical `metamethods`, put in `visited` before it is filled. For each
  `shared.memberTypes` entry `(name, canonicalType)` it computes
  `graphType = overlayMemberType(canonicalType, graph)` and adds one member node:
  `graph.variable(anchor)` with `graph.value(node.element, graphType)` in its up-set and
  `graph.convertedMemberUse(node, graphType)` in its down-set, `anchor` being
  `graph.firstNodeElement()` as in `convertedNodeFor`. Its supertypes are `type.superTypes` through
  `fromLuaType` at the caller's depth, so they are overlays too.
- `private fun overlayMemberType(type: LuaGraphType, graph: LuaTypeGraph): LuaGraphType`:
  a `Function` with `declaredSignature` → `overlayFunction(type, graph)`; a `Union` →
  `Union.create(type.types.map { overlayMemberType(it, graph) })`; anything else → `type` unchanged.
- `private fun overlayFunction(fn: Function, graph: LuaTypeGraph): Function` returns
  `fn.copy(params = fn.params.map { overlayParameter(it, graph) })`. The return nodes stay canonical.
- `private fun overlayParameter(param: Function.Parameter, graph: LuaTypeGraph): Function.Parameter`
  reads `graph.declaredParamType(param.node)`; when it is null it returns `param` unchanged. Otherwise it
  creates `graph.variable(anchor)` with `graph.value(node.element, declared)` in its up-set and
  `graph.convertedSlotUse(node, LuaTypeAlgebra.parameterDemand(declared, param.isOptional), declaredDemand = true)`
  in its down-set, and returns `param.copy(node = node)`.
- `declaredParamNodeFor` (`:477`) adds one line before its `return`:
  `if (graph.sharedBuildDepth > 0) graph.recordDeclaredParam(paramNode, graphType)`. `graphType` is the
  declared type it already converted, before `parameterDemand`. It marks nothing shared, so a canonical
  declared parameter is never cloned per edge (role 3, DR-6).
- `slotNodeFor` (`:489`) and `memberNodeFor` (`:500`) add, when `graph.sharedBuildDepth > 0`,
  `graph.markShared(node) { clone -> clone.downSet.add(<the same demand they added>); graphType }`.

The reading rule is a recorded type, not a read of the canonical parameter node. That node is wired
like any other and can be clustered before an overlay is built: in the §8.9 trace its cluster has 5
members and an up-set of 6 values. The rule is observable: DR-9 run with
`p.node.upSet.firstOrNull()`'s `write` instead changes factoryplanner `ui/components/item_views.lua`
from base's 44 findings (14 ERRORs) to 1, while this rule leaves it at base's 44 (one sweep each,
§8.6). Every declared `Function` in `memberTypes` was converted inside `convertCanonicalMembers`, so its
parameters are recorded; the null branch keeps a parameter the rule cannot read rather than inventing
a type.

So every top-level conversion (depth 0) has its own member nodes (role 1) and its own declared
parameter nodes for its member functions (role 3). Everything beneath them is converted once per graph
and stays shared: member types, function returns, and the parameters of a function reached through
a nested path. A `---@field m ObjectMethods` of an annotated class reads the canonical `ObjectMethods`
table, so `m._insert`'s parameters are the canonical ones. Only a member function of the annotated
class itself gets per-overlay parameters.

**Clones at the edge (`LuaTypeGraph.addEdge`, `:251`).**
- `private fun cloneFor(shared: TypeNode, partner: TypeNode): TypeNode` returns `shared` when it is not
  in `sharedNodes`. Otherwise it returns the memoised clone for the pair, or makes one:
  `variable(shared.element)`, the setup's demand, then `value(shared.element, declaredType)` in its
  up-set. A new clone is appended to `cloneRecords` as `CloneRecord(pair, listOf(clone, value, demand))`,
  `pair = (creationOrder(shared).toLong() shl 32) or creationOrder(partner).toLong()`.
- `addEdge(from, to)`, after its `from === to` check and before `demandRanks.noteEdge`: when
  `sharedNodes` is not empty and either endpoint is in it, compute `cloneFor(from, to)` and
  `cloneFor(to, from)`, and if either differs from its endpoint, return `addEdge` on the redirected
  pair. A marked node therefore never gains an edge, never joins a cluster, and keeps only its declared
  value and demand.

Every edge into the shared structure meets a node private to that pair: a table join in
`checkTableCompatibility` (`:1301`), a `wireFunction` return or parameter edge (`:1179`), and the
visitor's own wiring. That is the isolation of role 2. The memo makes the clone set a function of the
edges, so a later pass adds no clone for a pair it has met.

**The closure digest (`closureDigest`, `:1480`).** A clone's creation order depends on the schedule,
so the digest numbers clone nodes by their pair instead.
- `private fun rankClones()` clears `digestOrders`, sorts `cloneRecords` by `pair`, and gives the
  `role`-th node (0 clone, 1 value, 2 demand) of the record at `rank` the order
  `_nodes.size + 3 * rank + role`.
- `closureDigest` calls `rankClones()` first. It and `expandedOrders` (`:1496`) map each node through
  `private fun digestOrder(node: TypeNode): Int = digestOrders[node] ?: creationOrder(node)` instead of
  `creationOrder` (`LuaTypeNodes.kt:101`).

The encoding is collision-free and stays an `Int`:
- `creationOrder` is `_nodes.size` at creation (`value`, `variable`, `use`), so every other node's order
  lies in `[0, _nodes.size)` and every clone node's order in `[_nodes.size, 2 * _nodes.size)`.
- A pair is unique per clone, because the memo makes one clone per (shared, partner), so ranks are
  distinct.
- Every order is a non-negative `Int` below `2^31` while the graph has fewer than `2^30` nodes. druid's
  graph has 328 467. `closureDigest` packs two orders as `(up.toLong() shl 32) or it.toLong()`
  (`LuaTypeGraph.kt:1485`, `:1489`), which is injective for non-negative `Int`s, and `expandedOrders`
  keeps its `List<Int>` type.

`closureDigest` is `@TestOnly`. `cloneRecords` costs one record per clone in production too, and it
holds only nodes the graph owns.

**Contract.** Everything is owned by one `LuaTypeGraph`, built on the snapshot build's thread inside its
read action, and lives exactly as long as the snapshot. Nothing holds PSI beyond what the graph already
holds. Each new function stays within 30 logic lines and three parameters, and `canonicalClass` is split
from `convertCanonicalMembers` to meet that.

**Prior art.** `LuaSignatureCopier` (`LuaSignatureCopier.kt:13`) builds a fresh demand per call for a
declared callee's parameters at a direct call. It stays as it is. It does not cover an inherited
method reached through a class table, which is the §8.9 case. Per-overlay parameters cover that case,
and clones cover every other edge into the shared structure. `LuaMemberDemandHubs`
(`LuaMemberDemandHubs.kt:18`) is unchanged: a hub is a visitor node, so a hub's edge to a shared member
meets a clone like any other edge.

### 8.6 Finding changes
Executed 2026-12-03 on `9e81db28` with §8.5 and the step-1 tests applied, builder `libvirt`. Base is
`d36a1f7b`, whose `lang/psi/types` sources are identical to `9e81db28`'s: full suite with
`-PwithCorpus` 3 971 tests, 0 failed. Under §8.5 the full suite with `-PwithCorpus` ran 3 981 tests
with 10 failed, every one a meter, a golden or a pinned finding list. Each failure and each changed
finding, classified:

| Test or output | Change under DR-9 | Class |
|---|---|---|
| `LuaCatsConformanceTest` `results.json` | byte-identical | none |
| `-PwithCorpus` findings, `luacheck`, `luarocks`, `penlight`, `zerobrane` | identical apart from the run's `jvmToken` | none |
| `-PwithCorpus` findings, `lazynvim` | one added: `lua/lazy/manage/runner.lua:173`, *`{ ... } is not assignable to LazyTask \| nil; closest match 'LazyTask': incompatible fields`*; base reports it at HYPOTHESIS | waiver W1 |
| fallo, by location and severity (the §8.1 probe; base's cold read times out in the sweep, so it has no sweep list) | no new location at any severity, no location rises to ERROR; 13 ERROR locations drop to HYPOTHESIS and 2 HYPOTHESIS locations are gone; the rest re-worded with fewer union arms | correction: every ERROR dropped is a `Result.err(...)` or `Result.and_then` returning a `Result` into a declared `Result` return (*`Result<T, E> \| { ... } is not assignable to Result<T, E>`*), which is correct code |
| druid, by location and severity | no new location, no location rises to ERROR; one HYPOTHESIS location gone (`druid.component \| … is not assignable to { ... }` at offset 6508); of the locations kept, 3 messages have fewer union arms and 4 have one more `fun(…)` arm | correction: copy arms; display (§8.8) |
| `LuaMemberDemandHubTest.case04ReplicatedHypothesesKeepTheChainList` | same locations and severities; `fun(n) \| fun(n) \| fun(n)` arms become 4, and duplicate HYPOTHESIS messages at one location fold into one (38 → 32 rows) | display: one function arm per overlay (§8.8) |
| `LuaMemberDemandHubTest.case06ChainTypesAreUnchanged` | `Bd \| Bd \| { ... }` and `Bd \| { ... } \| Bd` become `Bd \| Bd \| { ... } \| Bd` | display: an overlay and the canonical table of one class are distinct arms (§8.8) |
| `LuaMemberDemandHubTest.case01` / `case07` | closure 900 / 1 780 / 3 540 → 984 / 1 944 / 3 864, and 42 → 48 | meter: still linear (ratios 1.98, 1.99) and under case01's 5 000 cap |
| `LuaPairScanTest` | `everyPairOfEveryVisitIsExamined`: the `method` fixture's full-scan pairs 394 → 577; `callback` 46, `callback2` 232, `fwd` 520, `chain` 506 and `hof` 670 unchanged; unexamined pairs 0 for every fixture. `aRevisitTriesOnlyUnseenPairs`: 206 → 210. Edge adds equal the closure for every fixture | meter |
| `LuaColonCallCrossFileFanOutTest` | at K = 2, 4, 8 and 16 the summed `WRITE` fan-out is 22, 44, 88 and 176 against 20, 40, 80 and 160 sites, i.e. sites + K; the post-resolution totals 144, 288, 576 and 1 152 are base's; `READ` is one per site at every K; every site resolves | meter: one root resolution per file moves from the build to resolution |
| `LuaTypeGraphRootResolutionBudgetTest` | `annotatedClassFixture…`: `WRITE` 650 (budget 600), `READ` 645 (budget 1 000), `DECLARED_DEMAND` 163 (budget 500). `conversionPath…`: `WRITE` 652 (budget 620), `READ` 645 (budget 700). `colonCallSite…` passes: `WRITE` 167, `READ` 83 | meter; only the two `WRITE` budgets fail (§8.7 step 4) |
| `LuaTypeGoldenShapesTest`, type lines | fingerprints change in `annotated-builder`, `annotated-shapes`, `builderFixture`, `chain`, `generic`, `param` and `paramN20`. Display names change only by one more class arm, e.g. `LB \| LB \| { ... }` → `LB \| LB \| { ... } \| LB`; in `chain`, `Bd \| { ... } \| Bd` also becomes `Bd \| Bd \| { ... } \| Bd`. The member-file goldens are unchanged | display: an overlay and the canonical table of one class are distinct arms (§8.8) |
| `LuaTypeGoldenShapesTest`, `chain.golden` errors | as `case04`: same locations and severities, `fun(n)` ×3 arms become ×4, and duplicate HYPOTHESIS `Bd` messages at (114,115), (118,128), (138,155) and (148,152) fold into one; at (130,134) the existing `Bd \| Bd \| { ... }` message gains one more arm | display (§8.8) |
| `LuaTypeGoldenShapesTest`, `annotated-shapes.golden` errors | `LunarFixtureShape.of(1, "px")` in `local defaultShape = …` (`corpus/annotated/shapes.lua`): the call (877,906) loses its ERROR *`LunarFixtureShape \| { ... }` is not assignable to `LunarFixtureShape`* and keeps its HYPOTHESIS; of the two ERROR messages at the name (862,874), the one with a duplicated class arm goes. The declaration (856,906) keeps both its ERRORs and the name keeps one, so the statement is still reported at ERROR | correction: duplicate copy-arm reports of one value |

**Waivers.** The gate (§8.7 step 0) admits these ERROR rises and no others:
- **W1, lazynvim `runner.lua:173`, HYPOTHESIS → ERROR.** It is BUG-130: correct code, misread by an
  existing defect that base hides by accident (§8.10). BUG-130's own fix removes it.
- **W2, factoryplanner `backend/data/District.lua`, 5 → 6 ERRORs.** The one added message is *Missing
  required field 'archived'* at offset 2469, beside the four ERRORs base already reports at that offset
  (`Object.init(...)` returns `Object` where `Factory | nil` is declared). The location was an ERROR in
  base and stays one; no location is added.

**MAINT-60-03.** The type-corpus sweep (`-PwithSnapshotSweep --tests '*SnapshotCostSweep*'`) was run
with the error dump of §8.1. Two base runs give 0 digest differences against each other, so the comparison
is stable and every difference below is the change. It is not sensitive to every change, though. A
run of §8.5 against a run of DR-9 with the first-up-set reading rule also gives 0, although the two
rules differ: the only list that differs between those runs is `item_views.lua`'s (§8.5), and that file
is `prebuilt` in every sweep, so the digest comparison skips it. Step 5 therefore checks that file
directly, and step 1 has a test for the rule. Base against §8.5, the Phase 1 comparison prints 74 files. Comparing their sorted
`offset:severity:message` lists classifies them:

| Class | Files | Example |
|---|---|---|
| message only: same offsets and severities, a different number of copy arms | 60 | 47 opensmce files; almost all have fewer arms. druid `druid.lua` has one more: *`fun(context, style?)` ×4 is not assignable to …* becomes ×5 (§8.8) |
| HYPOTHESIS locations gone | 11 | luals `script/vm/compiler.lua`, 295 → 277 findings; prism `levelbuilder.lua`, 52 → 38 |
| ERROR to HYPOTHESIS, same offsets | 2 | gitsigns `git/diff.lua` (6 locations) and `git/repo.lua` (3): *`string[] \| { ... }` is not assignable to `string[]`* (or `table<any, any>`), BUG-127's shape |
| HYPOTHESIS locations added | 1 | gitsigns `sign_renderer.lua`: copy-arm hypotheses such as *`fun(bufnr, signs, filter?)` ×4 is not assignable to `fun(p, p, …)`* |

The comparison skips files built inside another file's build (`prebuilt`), and those reads change too.
Over all 2 026 cold reads, 98 lists change. By ERROR count:
- **ERRORs fall in 7 files, by 24 in total:** gitsigns `diff.lua` 23 → 16, `repo.lua` 3 → 0,
  `sign_renderer.lua` 19 → 15 and `async.lua` 8 → 7; luals `vm/node.lua` 26 → 23; factoryplanner
  `Machine.lua` 39 → 38 and `ModuleSet.lua` 20 → 15.
- **ERRORs rise in one file:** `District.lua`, waiver W2. `Factory.lua` stays at 17 and kristal
  `battle/solid.lua` at 3. fallo has no base list.

### 8.7 Plan
0. **The DR-9 gate, as run** (evidence in §8.6):

   | Condition | DR-9 | Verdict |
   |---|---|---|
   | No file gains ERRORs over all type-corpus cold reads | `Factory.lua` 17 (base 17), `solid.lua` 3 (base 3); `District.lua` 5 → 6; fallo 55 ERRORs, excluded because base's cold read times out and leaves no list (fallo is compared by location in §8.6) | pass under waiver W2 |
   | lazynvim `runner.lua:173` stays HYPOTHESIS | ERROR | waived, W1 |
   | `declaredParamViolationKeepsItsFiveErrorTierDiagnostics` keeps its five ERRORs | green | pass |
   | fallo inside its 60 s deadline | own build within it (§8.4); sweep cold read `ok` | pass |

   Steps 1–5 implement DR-9.
1. **Tests first:** `net.internetisalie.lunar.lang.types.LuaSharedClassConversionTest`, a
   `BaseDocumentTest` (JUnit 5, as `LuaMemberDemandHubTest`). Each test builds its own graph:
   - `withClass(text: String, className: String, body: (LuaTypeGraph, LuaClassType, PsiFile) -> Unit)`
     runs inside `runInEdtAndWait { … }`. It first calls
     `val file = myFixture.configureByText("classes.lua", text)` outside any read action, since that is a
     write. Then, inside `runReadAction { … }`, it calls
     `val type = LuaTypeManager.getInstance(myFixture.project).resolveType(className, file) as LuaClassType`,
     `val graph = LuaTypeGraph()`, `graph.variable(file)`, and `body(graph, type, file)`. The seed node
     is the anchor `fromLuaType` needs, as in `LuaGraphType.materialize` (`LuaGraphType.kt:293`).
   - `table(t: LuaGraphType) = t as LuaGraphType.Table`;
     `member(table, name) = checkNotNull(table.localMembers[name])`;
     `declaredWrite(node: VariableNode) = (node.upSet.first() as ValueNode).write`, the value a member or
     parameter node is created with; `insertParameter(table)` is `declaredWrite(member(table, "_insert"))`
     cast to `LuaGraphType.Function`, then `params[0].node`.
   - Fixture `CLASSES`: `---@class Inner`, sixty lines `---@field fN integer` (N = 1…60), `local Inner = {}`,
     then `---@class Box`, `---@field inner Inner`, `local Box = {}`.
   - Fixture `OBJECT_METHODS`: `---@class Object`, `---@field id integer`; `---@class ObjectMethods`,
     `local methods = {}`; `---@param new_object Object`, `---@param relative_object Object?`,
     `function methods:_insert(new_object, relative_object) end`; `---@class Holder`,
     `---@field methods ObjectMethods`, `local Holder = {}`. This is factoryplanner's `Object.lua` reduced
     to the inherited method of §8.9, plus a class that reaches it through a nested path.

   | Test | Fixture, class | Assertion | Base | Executed mutant (red) |
   |---|---|---|---|---|
   | `aClassIsConvertedOncePerGraph` | `CLASSES`, `Box` | after one `fromLuaType(box, graph)`, a second adds fewer than 60 nodes (`graph.nodes.size` before and after) | red, 183 | `canonicalClass` ignores `sharedClass`: 186. Fix: 3 |
   | `eachAnnotationOwnsItsMemberNodes` | `CLASSES`, `Box` | two depth-0 conversions: `assertNotSame` on the tables and on their `inner` member nodes; `assertSame` on the two `declaredWrite(inner)`, the canonical `Inner` table | red (`assertSame`) | class arm returns `canonicalClass(type, graph).table` at depth 0 (`assertNotSame`); `canonicalClass` ignores `sharedClass` (`assertSame`) |
   | `anEdgeIntoTheSharedStructureMeetsAClone` | `CLASSES`, `Box` | `shared = member(table(declaredWrite(member(overlay, "inner"))), "f1")`; after `graph.addEdge(graph.value(file, LuaGraphType.String), shared)`, `shared.upSet.toList()` equals its list before the edge | red | `addEdge` does not redirect |
   | `eachOverlayOwnsItsDeclaredParameters` | `OBJECT_METHODS`, `ObjectMethods` | three depth-0 conversions give three `insertParameter` nodes, pairwise not identical (an identity set of size 3), and each node's `declaredWrite` is a `Table` named `Object` | green (copies) | DR-8, i.e. `overlayClass` without `overlayMemberType`: size 1. The class-arm mutant above: size 1 |
   | `anOverlayParameterKeepsItsDeclaredTypeWhenTheCanonicalOneIsClustered` | `OBJECT_METHODS`, `Holder` | `early = graph.variable(file)` with `graph.value(file, LuaGraphType.String)` in its up-set, created before any conversion. Convert `Holder`; `canonical = insertParameter(table(declaredWrite(member(holder, "methods"))))`, the canonical `_insert` parameter reached through the nested path. `graph.addEdge(early, canonical)` and `graph.addEdge(canonical, early)` merge them into one cluster whose representative is `early`, the older node (`collapseCycle`, `LuaTypeGraph.kt:302`), and the test asserts the precondition that `canonical.upSet.first().write` is now `LuaGraphType.String`. Then convert `ObjectMethods` (resolved from `file`): its overlay's `insertParameter` has a `declaredWrite` that is a `Table` named `Object` | green | the first-up-set rule of §8.5 (`param.node.upSet.firstOrNull()`'s `write` in `overlayParameter`): the overlay parameter reads `string`, so the class name is null |

   `aClassIsConvertedOncePerGraph`, `eachAnnotationOwnsItsMemberNodes` and
   `anEdgeIntoTheSharedStructureMeetsAClone` are red on `9e81db28` by assertion, not by compile failure:
   they use only API that exists there. The other two are green on base and guard DR-9's per-overlay
   parameters and their reading rule. `eachAnnotationOwnsItsMemberNodes` and `anEdgeIntoTheSharedStructureMeetsAClone`
   use the field members `inner` and `f1`. A field's overlay value is the canonical type itself, whereas
   a function member's overlay value is a new `Function` under §8.5, so neither asserts identity on a
   function member. A one-file behavioural reduction, three classes calling `self:_insert` as
   `Factory.lua` does, types `Factory:insert`'s `relative_object` as `FactoryItem | FactoryItem` on base,
   DR-8 and DR-9 alike, so it cannot tell them apart and is not a test. Executed on `9e81db28`
   (`libvirt`): every test green under §8.5; base and DR-8 as tabled; each mutant over §8.5 red as tabled.
2. **The fix**, §8.5, in one change.
3. **Guards that must stay green**, each red under the variant named:
   - every method of `ChainedCallResultTypeTest` (DR-2/DR-4);
   - `TargetTenDrSpikeTest.testDr02ConstructorInfersItsClass` (DR-1);
   - `LuaFieldAssignmentReportTest`, `LuaDotCallExplicitSelfTest`,
     `LuaMemberResolutionTest.aSuffixedColonCallResolvesThroughTheReceiversType`,
     `MemberEnumerationGoldenTest` and `LuaCatsConformanceTest` (DR-5);
   - `LuaAnnotatedClassDiagnosticsTest` (DR-6 for `declaredParamViolation…`, DR-3 for the call-site cases);
   - `LuaScheduleIndependenceTest` (DR-6 without the digest numbering).
4. **Re-record, with §8.6's class in the commit message:**
   - `LuaMemberDemandHubTest` case01, case04, case06 and case07, and both `LuaPairScanTest` methods, to
     the values §8.6 lists;
   - `LuaTypeGoldenShapesTest`'s goldens (`-PrecordTypeGolden`), whose type and error lines change only
     as §8.6's rows for that test list;
   - `LuaColonCallCrossFileFanOutTest`, whose summed `WRITE` assertion becomes "rose by sites + K" at
     every K, with `READ` still one per site;
   - `LuaTypeGraphRootResolutionBudgetTest`: each `WRITE` budget becomes the value measured under the
     fix plus that method's current margin over base. `WRITE_BUDGET` becomes 650 + 28 = 678 (base 572
     against 600), and `CONVERSION_WRITE_BUDGET` 652 + 46 = 698 (base 574 against 620). Then re-run that
     class with the BUG-473 root memo removed: both methods must fail. If either passes, stop, because
     the budget no longer falsifies the guard. The `READ` and `DECLARED_DEMAND` budgets stay: §8.6's
     values are inside them.
5. **Exit:**
   - full suite with `-PwithCorpus`, 0 failures;
   - conformance `results.json` byte-identical to base;
   - the `-PwithCorpus` findings files differ from base only as §8.6 lists;
   - the §8.1 probe: fallo's own build within its 60 s deadline, and druid measured;
   - MAINT-60-03's sweep comparison and the error-dump comparison over all cold reads: no file gains an
     ERROR finding except under waivers W1 and W2 (§8.6), fallo excepted because base has no list for it;
     and every digest difference falls in a class §8.6 lists;
   - factoryplanner `ui/components/item_views.lua`'s cold-read error list in that dump equals base's
     (44 findings, not 1). This file is `prebuilt`, so the digest comparison does not cover it, and it
     is the one place the corpus distinguishes the parameter-reading rules of §8.5.

   BUG-96 stays `in_progress` after Part 3: fallo's own build stays above the 250 ms goal (§8.4).

### 8.8 Risks
- **Fewer copy arms can raise certainty.** With the copies removed, some values become certain, and a
  pre-existing misreading can rise from HYPOTHESIS to ERROR. lazynvim `runner.lua:173` does (W1, §8.10).
  Fixing such misreadings is not this bug's work. The gate admits no other rise beyond W2.
- **Duplicate class and function arms.** An overlay and the canonical table of one class are distinct
  values, so a union holding both shows the class twice (`Bd | Bd | { ... } | Bd`). Each overlay's
  member function is also its own value, so a union of them shows one arm per overlay: four druid
  messages have one more `fun(…)` arm than base (§8.6). Findings keep their locations; folding
  same-shape arms is a display change outside this fix.
- **Residual cost.** fallo's and druid's own builds stay above the 250 ms goal (§8.4). Per-overlay parameters cost against DR-8: fallo's pair attempts are
  270 836 against 139 151, and its own build is about twice DR-8's. What remains is BUG-97's checker
  cost and MAINT-70's rebuilds, not conversions.

### 8.9 Why declared parameters are per overlay (traced)
Executed 2026-12-03 on `b9951acb` (`libvirt`), with DR-9 reading parameters by the first-up-set rule
(§8.5); §8.6's sweep under §8.5's rule gives `Factory.lua` the same 17. The probe reads factoryplanner `Factory.lua` alone and
gets the sweep's counts: base 17 ERRORs, DR-8 69, DR-9 17. It then prints the `_insert` member reached
through `self` in `Factory:insert`, and the up-set of its `relative_object` parameter with each node's
cluster representative.

| | `_insert`'s `relative_object` node | values in its up-set | `Factory:insert`'s `relative_object` (offset 1691) types as |
|---|---|---|---|
| base | its own node, cluster size 1 | `Object`, `FactoryItem`, and the arguments at 1691 and 1771 | `FactoryItem \| FactoryItem` |
| DR-8 | the canonical node, cluster size 4 | `Object`, `Factory`, `FactoryItem`, `District`, both arguments, and a 3-node cluster holding `Factory \| FactoryItem \| District` | `FactoryItem \| Factory \| FactoryItem \| District` |
| DR-9 | the canonical node, cluster size 5 | `Object` only | `FactoryItem \| FactoryItem` |

How DR-8 produces the extra ERRORs:

1. Every data class inherits `ObjectMethods`, so under DR-8 every class's `self:_insert(...)` reaches
   one canonical `_insert`.
2. Its declared parameter is neither copied nor cloned, so District's, Factory's and FactoryItem's
   arguments meet in that node.
3. The cluster that joins them then feeds back into each caller's own `relative_object`.

Under DR-9, the call reaches the Factory overlay's own `_insert` parameter, and the canonical node holds
only `Object`.

### 8.10 `runner.lua:173` (W1)
The cause is BUG-130 (§3 there): a method's arguments in its own file come back to importing files as
its parameter demand, and are checked against its declared `---@param`. This section records only why
base shows that finding as HYPOTHESIS and DR-9 as ERROR. Executed 2026-12-03 on `59fa7518` (`libvirt`),
the §8.1 lazynvim probe with temporary tracing at the closest-match report in
`LuaTypeGraph.checkCompatibility` and in `LuaSeverityClaims.resolve`. DR-9 there reads parameters by the
first-up-set rule; §8.6's `-PwithCorpus` run under §8.5 reports the same ERROR. On both commits the
incompatible field is `LazyTask.log`, parameter 0.

| | `log` in the value | in the use | demand failing |
|---|---|---|---|
| base | `fun(msg, level?)` ×4 (copy arms), every arm fails | `fun(msg, level?)` ×2 | the same |
| DR-9 | `fun(msg, level?)` ×2 | `fun(msg, level?)` | parameter 0: `string \| string[] \| LazyMsg` against `string \| string[]` |

The mismatch is a declared-demand claim, so `LuaSeverityClaims` demotes it only if a variable holding
the pair also holds an unknown write (BUG-441).

- **Base:** the diagnostic at 173 is claimed by 13 pairs, one per copy, and all 13 are demoted. The
  variables that demote them hold two `undefined` values anchored at the file's first node. These are
  converted, undeclared class members such as `_fn` and `_on`.
- **DR-9:** the same diagnostic is claimed by 1 pair, which no such variable holds, so it settles to
  ERROR.

Keeping it at HYPOTHESIS inside BUG-96 would mean adding unknown provenance back on purpose, which would
also hide real errors.
