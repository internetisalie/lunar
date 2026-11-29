---
id: "MAINT-67-RISKS"
title: "Risks & Gaps"
type: "risk"
parent_id: "MAINT-67"
folders:
  - "[[features/maint/67-edit-fan-out/requirements|requirements]]"
---

# MAINT-67: Risks & Gaps

## Critical Risks

### Risk 1.1: A door answer depends on something its fingerprint does not see
- **Impact**: a reader is kept with a stale type.
- **Likelihood**: low.
- **Mitigation**: the encoding writes every field of every `LuaType` implementation in
  `lang/psi/types/` except `LuaTypeMember.sourceElement` and `LuaTypeMember.name` (design §3.3); an
  implementation it does not know encodes a fresh serial, which never matches. A `LuaTypeReference`
  encodes its name, and reading it is a door read of its own (TC 8). Every encoded component has a
  mutation that drops it, and TC 15 turns red under each (DR-05).
- **End to end**, a fixture edits a real door answer and turns red when the component is dropped,
  for: member key, member type, `localMembers`, reference name, `returnType`, `superTypes`, alias
  target, parameter name and type, `isOptional`, the array, union, `table<K, V>` and table-literal
  shapes, primitive name, `typeParameters` and the generic names in them, `methodTemplates` and a
  generic's bound (requirements *Mutation checks*, the rows naming a TC other than TC 15).
- **Components only TC 15 guards**, each with why no edit isolates it:
  - class name and alias name: the door name itself, so they cannot change while it stays the same;
  - `typeArguments`: set only by `LuaGenericSubstitution.instantiate`, from the arguments the door
    name spells (`resolveParameterized`, `LuaTypeManagerImpl.kt:370`);
  - member visibility and description: no construction in `src/main` passes either (every
    `LuaTypeMember(` call passes only `name`, `type` and at most `sourceElement`), so every door answer has
    `PUBLIC` and `null`;
  - method-template key: the method's name, which is also the member key, so a rename changes both;
  - a function's `typeParameters`: a method's `---@generic` names are both the member's and its
    template's, and an edit to a used one also changes the template's parameter or return types;
  - `declaredSignature`: `params.isNotEmpty()` for a method (`LuaTypeManagerImpl.kt:810`) and always
    `true` from `TypeParser.kt:226`, so it changes only with the parameter list;
  - `countsArguments`: set only by graph-to-type conversion (`LuaTypes.kt:272`) and the visitor
    (`LuaTypesVisitor.kt:1683`), neither of which builds a door answer, so it is always `false` there;
  - `isVararg`: `argName == "..."` (`TypeParser.kt:245`), and a method member never sets it
    (`methodType`), so it changes only with the parameter name; TC 18's last edit rebuilds the
    reader through the name;
  - `capture`: the backtick is in the parameter's annotation text, which is also the member's
    `LuaTypeReference` name; TC 21 rebuilds the reader through the member;
  - `implicitSelf`: `:` → `.` also changes the method's `GLOBAL_DECLARATION` key (`D67:put` →
    `D67.put`), whose covered lookup's answer set moves `lookupTerm`; TC 22's second edit rebuilds
    the reader through that lookup;
  - parameterized base: reachable (`table<string, T>` → `Other<string, T>`), but no fixture was
    written for it.

### Risk 1.2: Re-verification runs `resolveType` inside `getModificationCount`
- **Impact**: a cached-value check can materialize a class, on whatever thread asked, including the
  EDT; and anything `resolveType` reaches that checks another cached value nests a tracker check.
- **Likelihood**: medium for the cost, low for nesting.
- **Mitigation**: the re-check runs only after a door read's source counter moved, once per name per
  PSI modification (`typeCache`), and replaces the snapshot rebuild the same check triggers today,
  which costs more on the same thread (design §3.4 *Cost*). `resolveType` reaches no
  `LuaTypesSnapshot.forFile`, so it builds no snapshot (design §3.2). `isolated` empties the frame
  stack so nothing is recorded into a build in flight. Cold misses are gated by MAINT-67-08.

### Risk 1.3: A kept reader retains another file's PSI
- **Impact**: memory and stale-PSI access across an edit.
- **Likelihood**: low.
- **Mitigation**: a reflective walk of 342 snapshots (factoryplanner, telescope, luals) found 0 PSI
  elements outside the snapshot's own file (DR-06). A door answer's `sourceElement` stays in `typeCache`,
  which every PSI modification clears.

### Risk 1.4: Two different answers share a digest
- **Impact**: a changed answer compares equal and the reader is kept.
- **Likelihood**: negligible. The encoding is injective (every value tagged, every string and
  collection length-prefixed, design §3.3), so a shared digest needs a SHA-256 collision in its
  first 128 bits, about 2⁻¹²⁸ per comparison for inputs nobody chose. A composition of Java
  `hashCode()`s collides on ordinary identifiers (`id`/`jE`, `Aa`/`BB`);
  TC 15 and TC 16 hold those pairs, and mutation 11 restores that composition and turns them red.
- **Mitigation**: the digest width and the canonical encoding.

### Risk 1.5: A newly answering file of a replayed lookup is checked against the wrong door read
- **Impact**: a reader is kept when it should be rebuilt. DR-07 shows the routing; no fixture of
  this shape produced a stale type, because the replayed answer reaches the reader only through the
  pinned frame.
- **Likelihood**: low. It needs all of: a covered lookup replayed from a frame recorded at an earlier
  epoch (a pinned library frame); a file that answers it now and did not then; that file listed as a
  source by a different door read of the same reader; and a later edit to it that changes the first
  door's answer but not the second's (design §3.5).
- **Mitigation**: closed by design §3.5 step 5's `newlyAnswering` rule: such a file is a raw source
  whatever door read lists it. DR-07 reached the case (TC 23): without the rule the reader is kept
  after the edit, with it the reader is rebuilt. In that fixture the kept reader's types equal the
  rebuilt one's, because the newly answering file reaches the reader only through the pinned frame,
  which does not change; the rule closes the routing, not an observed wrong type.

## Design Gaps
None. The routing, verification and lookup rules were settled by the prototype (DR-01 to DR-07).

## Technical Debt & Future Work
- **Cycle reads** ([[MAINT-70]]). factoryplanner's remaining misses are reads of a file whose
  build is in progress on the thread when the reader is built (a `require` cycle through the edited
  file). The reader holds that build's frame as pending and must
  follow everything it consumes. Upper bound: DR-02 *ubAll* minus *ubBoth*. Depends on [[MAINT-66]],
  which makes such answers root-independent.
- **Inferred reads** ([[MAINT-71]]). A settled read of another file's inferred snapshot
  (`getModuleType`, `typeOfGlobalIn`) stays raw. Verifying it needs the dependency's snapshot built
  inside a tracker check. Upper bound: DR-02 *ubBoth* minus *ubS1*.
- **Own-build cost**: druid's misses do not move under any probe ([[MAINT-68]]).

## Pre-Implementation De-risking Tasks
Every sweep is implementation plan *Sweep*, run on the libvirt builder with the worktree at
`63755f02` (V6a: `e07d3825`, on top of `4a791d5b`) and the named change applied as an uncommitted
edit; counts use the plan's row rules.
BUG-125 (`4a791d5b`), the plan's base, replaces the lookup answers' hashed comparison with an exact
one. That it keeps the same snapshots on the sweep is argued, not measured: the two forms differ
only on a hash collision between answer sets. Implementation plan Phase 0 re-measures the base at
the plan's base commit, and TC 13 compares against those sweeps, not against the counts below.
The prototype diff is kept at `~/.cache/claude-scratch/maint-67/prototype.diff` (local, not
committed).

| ID | Action | Resolves | Status |
|----|--------|----------|--------|
| DR-01 | Base sweeps and sweeps of the prototype | MAINT-67-06 to -09 margins | done |
| DR-02 | Upper bounds: freeze the counters of a class of sources and sweep | Scope, Debt | done |
| DR-03 | Rejected mechanisms, swept | design §9 | done |
| DR-04 | Full unit suite on the final prototype | MAINT-67-05 | done |
| DR-05 | Soundness tests and their mutations | MAINT-67-01 to -04 | done |
| DR-06 | A walk of kept snapshots for other files' PSI | Risk 1.3 | done |
| DR-07 | Close Risk 1.5 by recorded answer sets, prototyped at `4a791d5b` | Risk 1.5 | done |
| DR-08 | Mutation 10 against the DR-07 rule | requirements TC 14 | done |

### DR-01: base and change sweeps
Counts over 316 files (luals 21, opensmce 126, factoryplanner 124, druid 45). The per-member columns
are edit misses. *Final* is the design as written; *V6* is it with the DR-07 rule, rebased onto `4a791d5b`
(the prototype diff); *V3* is it with an `Int` composed of
`hashCode()`s (mutation 11's form) in place of the digest; *A* also lacks design §3.2 step 2 and §3.5 step 5
and re-verifies with a four-parameter tracker; *B* is V3 without §3.5 step 5's `removeAll` form (it
subtracts the door reads' sources). Their counts overlap, so the nine change runs are read as one
mechanism's spread. Every run is complete (implementation plan *Sweep*). Each run directory under
`~/.cache/claude-scratch/maint-67/runs/` keeps `tree.diff`, the tracked-file `git diff` at the run;
it omits untracked files. V4a's three untracked prototype files were checked identical (`cmp`) to
`~/.cache/claude-scratch/maint-67/proto/v4/` before the run, and that copy is the new-file content
of `prototype-v4.diff` beside it (SHA-256 prefixes: `LuaTypeFingerprint.kt` `ddd220c5f88da984`,
`LuaTypeDoorReadTest.kt` `fcf4dd14cfad6f9a`, `LuaTypeFingerprintTest.kt` `0ab209af996d6f0f`). V6a's
untracked files are `~/.cache/claude-scratch/maint-67/proto/v6/` and the new-file content of
`prototype.diff`. The earlier runs' untracked files were not recorded.

| Run | Code | Edit | Cold | Timeouts | luals | opensmce | factoryplanner | druid |
|---|---|---|---|---|---|---|---|---|
| base1 | `63755f02` | 143 | 33 | 125 | 21 | 21 | 78 | 23 |
| base2 | `63755f02` | 138 | 30 | 128 | 21 | 17 | 77 | 23 |
| base3 | `63755f02` | 136 | 31 | 123 | 21 | 16 | 76 | 23 |
| V4a | final | 128 | 31 | 94 | 9 | 18 | 78 | 23 |
| V6a | V6 | 129 | 31 | 83 | 14 | 19 | 73 | 23 |
| V3a | V3 | 120 | 32 | 86 | 8 | 16 | 73 | 23 |
| V3b | V3 | 128 | 32 | 89 | 12 | 16 | 76 | 24 |
| L1, L2 | A | 124, 127 | 32, 28 | 93, 87 | 8, 9 | 13, 17 | 80, 78 | 23, 23 |
| F1 | A | 124 | 31 | 81 | 7 | 21 | 72 | 24 |
| V2a, V2b | B | 131, 129 | 31, 30 | 86, 89 | 13, 12 | 18, 18 | 76, 76 | 24, 23 |

Spread (highest minus lowest): base edit 7, change edit 11; base timeouts 5, change timeouts 13;
base cold 3, change cold 4. The highest change edit count (131) is 5 below the lowest base count
(136): fewer than either spread, so MAINT-67-06 asks only that the two ranges not overlap, which
every one of the 27 base-change pairs above satisfies. Timeouts separate by 29 at the extremes
(94 against 123); MAINT-67-07's margin is the larger timeout spread, 13. MAINT-67-08's allowance is
the larger cold spread. luals, the member whose fan-out is through declared types, goes from every file (21 in
each base run) to between 7 and 14; MAINT-67-09 asks for at most 14, the base count less the
change runs' luals spread of 7, which the highest change count (14, V6a) meets with none to spare.
V6a's five more luals misses than V4a's are not rebuilds. The load-independent evidence is the
per-file edit-build count (`editBuilds` in `sweep.jsonl`), which load does not change in a row that
does not time out: 19 of V6a's 21 luals rows made the same number of edit builds as V4a's (46
builds in all against 50; the two that differ are timeouts in both runs, cut off at 1000 ms). That
is why the sweeps are started on an idle builder (implementation plan Phase 0 and Phase 2): the bar
of 14 holds no allowance for load. Six rows crossed 250 ms, at 257 to 325 ms, and one
(`generic.lua`, 278 to 217 ms) fell below it. Its luals
cold total, 15.2 s against V4a's 11.4 s, puts it in the loaded group of the next paragraph.

The sweep times are wall-clock on a shared builder: the luals cold total was 11.8 s to 12.4 s in
base1, base2, L1, L2 and F1, and 13.2 s to 15.4 s in base3, V2a, V2b, V3a and V3b. base3 runs the
base code, so the slower group is builder load, which moves counts near the 250 ms line with no
change in what is rebuilt. V6a (15.2 s) is in the slower group. V4a, the first sweep with the
digest, has the lowest luals cold total of any run (11.4 s) and 31 cold misses, inside the base
range: the digest's cost does not show in cold misses. Its druid cold total, 60.7 s against 49.5 s to 56.2 s, is the highest of any run;
druid's cold rows are own-build timeouts ([[MAINT-68]]) and its cold-miss count did not move (22,
against 21 to 23), so one run cannot separate that from load.

### DR-02: upper bounds
Each probe sets a class of sources' counters to the value they had when the tracker was made, so a
change to them never invalidates. Unsound by construction: each bounds what a sound mechanism on
that class can recover.

| Probe | Frozen | Edit | Cold | Timeouts | factoryplanner |
|---|---|---|---|---|---|
| ubS1 | sources consumed only inside `resolveType` | 121 | 31 | 82 | 68 |
| ubSettled | sources not in progress on the thread | 126 | 31 | 98 | 67 |
| ubBoth | either | 113 | 29 | 60 | 66 |
| ubAll | every source but the file's own | 67 | 33 | 6 | 21 |

*Attribution* (probe0: the base with each foreign rebuild of an edit pass logged with the reason its
tracker moved; 142 edit misses, 30 cold, 132 timeouts, so the logging does not move the counts):
2309 rebuilds of a snapshot other than the edited file's over the 316 edits. By the source whose
counter moved: 1081 were a read of another file's inferred snapshot while that file's build was
in progress, 795 a read of a settled one, 386 a read only inside `resolveType` or an
index lookup, 47 other. 1138 of the 2309 were reached only through a pending frame.

### DR-03: rejected mechanisms

| Run | Mechanism | Edit | Cold | Timeouts |
|---|---|---|---|---|
| freeze1 | pending frames stop being followed once their build ends | 135 | 31 | 112 |
| ubCallee | `LuaExpectedCallbackResolver.functionTypeOf` reads frozen | 144 | 31 | 127 |
| door1, door2 | doors, but covered lookups re-taken with their URLs as sources | 138, 140 | 32, 31 | 119, 126 |

### DR-04: full unit suite
`test --rerun --no-build-cache` ends `BUILD SUCCESSFUL` with version B, with V3 and with V4, the
digest version before TC 21 to TC 23 (`~/.cache/claude-scratch/maint-67/runs/proto-full2.log`,
`proto-full3.log`, `proto-full4.log`). A passing Gradle log prints no test count, so the counts are the sum of the
`TEST-*.xml` `testsuite` attributes under `build/test-results/test` on the builder after each run:
3942 tests, 0 failures, 0 errors, 4 skipped for B and V3; 3954, 0, 0, 4 for V4
(607 result files; summary kept in `runs/proto-full4-xml-sum.txt`). The difference is the 12 new
test methods of TC 15 to TC 20.

The final prototype with the DR-07 rule, rebased onto `4a791d5b` (`proto-full5.log`,
`proto-full5-xml-sum.txt`): `BUILD SUCCESSFUL`, 3957 tests, 0 failures, 0 errors, 4 skipped in 608
result files; the three added methods are TC 21, TC 22 and TC 23, and the added file is
`LuaTypeDoorReadPinnedTest`.

### DR-05: soundness tests and mutations
The tests of requirements TC 1 to TC 12 and TC 14 to TC 22 pass on the prototype before the DR-07
rule (72 tests in the seven classes of implementation plan Phase 1's exit criteria, 0 failures; log
`~/.cache/claude-scratch/maint-67/runs/mut-v5control2.log`), and TC 1 to TC 12 and TC 14 to TC 23
on the final prototype, in its full-suite run (DR-04). Each mutation of requirements
*Mutation checks* was applied alone, run with those classes, restored, and turned the tests listed
there red:

- Mutations 3, 4 and 11 to 41, on the final prototype; logs `runs/mut-v4-<name>.log` and the
  driver's summaries `mutv4/run-all.log` (3, 4, 11 to 22) and `mutv4/run-all-v5.log` and
  `run-all-v5b.log` (23 to 41), all under `~/.cache/claude-scratch/maint-67/`. In the first run of
  mutations 30 and 31, TC 15's `isOptional` and `isVararg` pairs differed in parameter count as well
  as the flag, so 30 turned only TC 22 red and 31 nothing; with both sides given the same parameter
  (requirements TC 15) each turns TC 15 red.
- Mutations 21, 23, 26 to 28, 31 to 36, 38 and 39 turn only TC 15 red; risks Risk 1.1 lists why no
  end-to-end edit isolates each. Under 31, 34 and 38, TC 18's vararg edit, TC 22's `:` → `.` edit
  and TC 21 still pass, because the same edit also changes the parameter name, a covered lookup's
  answer set, and the member's reference name respectively.
- Mutations 1, 2, 5, 7 and 8 on version A, whose code at each mutated site is the design's except
  that its fingerprint was an `Int`, which none of these sites touch; mutation 6 on A and B;
  mutation 9 on B; mutation 10 on B and on the final version before the digest. Version A's runs
  omitted `LuaTypeSourceRecorderTest` and `LuaTypeFingerprintTest` (the latter did not exist yet);
  the mutations run on A have no test in either class.
- Mutation 42 on the final prototype with the DR-07 rule: TC 23 red (DR-07's run without the rule).

### DR-06: other files' PSI in kept snapshots
Two sweeps of an earlier door-read probe, each walking every snapshot reflectively after its edit
pass and counting `PsiElement`s by the file they belong to. Outputs, one line per snapshot with
`objects`, `own`, `foreign` and `invalid` counts: `~/.cache/claude-scratch/sweep/m67-dr1/foreign-psi.txt`
(telescope 73, factoryplanner 124) and `~/.cache/claude-scratch/sweep/m67-dr2/foreign-psi.txt`
(luals 21, factoryplanner 124). 342 snapshots, none capped, `foreign=0` and `invalid=0` on every
line. The walk's code was a throwaway probe and is not in the prototype diff.

### DR-07: newly answering files of a replayed lookup
Run on the prototype rebased onto `4a791d5b`, with `LuaIndexLookup.fileIds` and
`LuaLookupAnswer.fileIds` in place of the fingerprints, and design §3.5 step 5's `newlyAnswering`
rule. TC 14 alone cannot reach the case: no door read of its frame lists `b67.lua`, so the original
subtraction already left it raw. TC 23 is the reachable shape, a lookup replayed from a pinned library
frame; its premises (one recorded file id, `Z23`'s read listing `shared.lua`, `shared.lua` not in
`frame.urls`) all held. The logs record pass and fail only; the printed values below were read from
that run's `TEST-*.xml` output, which is no longer kept. Its printed line, `before` / `after` / after
`forceFullRebuild()` / kept:

- without the rule (mutation 42): `[number, number]` / `[number, number]` / `[boolean, number]` /
  `true`; red at `assertNotSame`. Log `~/.cache/claude-scratch/maint-67/runs/dr07-nofix.log`.
- with the rule: `[number, number]` / `[number, number]` / `[boolean, number]` / `false`; green. Log
  `runs/dr07-fix.log`.

`forceFullRebuild()` gives `v` as `boolean` in both runs: it bumps the target tracker and so unpins
`alpha` (TYPE-11), which then reads the project's `K12`. That is pinning policy, not this rule, so TC 23
asserts the rebuild and the unchanged types and does not compare with `forceFullRebuild()`.

### DR-08: mutation 10 against the DR-07 rule
Mutation 10 was last run before design §3.5 step 5 gained `newlyAnswering` (DR-05). Run on the
implementation with TC 14 as first written, whose covered lookup recorded no file ids, it stayed
green: `b67.lua` answers the lookup and was not recorded, so `newlyAnswering` made it a source and
covered for the dropped `addAll(coveredAnswerUrls)`. TC 14 then reached the second rule, which TC 23
already isolates, and not the first. TC 14's lookup now records the current answer's file ids, with
a premise that both files are among them, so only the first rule makes `b67.lua` a source: mutation
10 turns TC 14 red and mutation 42 turns only TC 23 red.

## Test Case Gaps
- design §3.4 steps 3 and 5's catch (dumb mode, `IndexNotReadyException`): why no fixture reaches
  them is recorded there.
- design §3.4 step 4's three null arms. *File not found* and *PSI not found*: `contextUrl` is the
  reader's own file, and a reader whose file is gone or renamed already has a moved
  `structureCount` (design §6), so the arm cannot change the count a test reads. *Manager not a
  `LuaTypeManagerImpl`*: `plugin.xml:587-588` registers `LuaTypeManagerImpl` as the only
  implementation of the `LuaTypeManager` service, so the arm is reached only by replacing the
  service, which no fixture does.
- Components no end-to-end fixture isolates: listed by name, with the reason, in Risk 1.1.

## See Also
- Requirements: [requirements.md](requirements.md)
- Design: [design.md](design.md)
