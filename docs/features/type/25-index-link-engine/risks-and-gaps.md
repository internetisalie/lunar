---
id: "TYPE-25-RISKS"
title: "Risks & Gaps"
type: "risk"
parent_id: "TYPE-25"
folders:
  - "[[features/type/25-index-link-engine/requirements|requirements]]"
---

# TYPE-25: Risks & Gaps

## Premises
Each premise the design treats as fixed, and whether it is fixed.

| Premise | Fixed? | Why |
|---|---|---|
| Lua modules form `require` cycles, and globals and class names cross files | yes | The language and the corpus. factoryplanner's largest SCC is 65 files (DR-01) |
| A file's checker (`LuaTypesVisitor`) stays per file | chosen | The checker's within-file inference is not what fails. Only its cross-file reads do (MAINT-65 DR-02, MAINT-71) |
| Summaries live in a `FileBasedIndex` | chosen | Design §9 compares this with stubs and `CachedValue` |
| Each SCC is linked from scratch in one canonical order | chosen | The link's rules are monotone (design §3.3: a plain-union join, monotone instantiation, an unbound generic empty; below `MAX_COMBINATIONS`, and a relink whose re-derivation crosses it drops (design §3.5)), but the in-cell cuts depend on evaluation order, so the order fixes them and makes every answer deterministic. The engine's first-wins choices become unions; a value with a known atom loses its `Unknown`s only at read-out (design §3.3, Read-out absorption), and DR-14's Gate 0 premises addendum measured that read-out at value level |
| A name's owners and a patch's readers are found by key, project-wide | chosen | This makes the file graph independent of which file is queried first (design §3.4). It costs index lookups per wanted key, which DR-04 and DR-08 report |
| A summary's digest covers no source offset | chosen | Offsets move on every edit above them; the digest must move only when a summary's structure does (design §3.1). DR-07 checks the consequence |
| The engine is the parity oracle | chosen, with a known error rate | DR-02 estimates the engine's error rate among mismatches. Parity is therefore measured where the engine is right, by sample (design §4.2) |
| The MAINT-60 sweep is the speed gate | fixed | It is the v0.21.23 release gate |
| Parity of findings counts user-visible findings only | chosen | A `HYPOTHESIS` is not a diagnostic (`LuaTypeGraph.kt:1615`): no inspection reports it and the annotator is silent. DR-20 counts the differing files whose findings differ in hypotheses only (its Results: the 654 differing files); counting them would gate on what no user sees |

## Critical Risks

### Risk 1.1: Parity needs engine-level fidelity in the summarizer
- **Impact**: the linker is only as good as its summaries. The buckets the engine gets right and the
  prototype did not are generics, library classes and outside globals (DR-02).
- **Likelihood**: certain. Closing them is the work of TYPE-25-01, TYPE-25-02 and TYPE-25-03.
- **Mitigation**: the cutover gate (requirements TYPE-25-R-05) holds the switch off until parity is
  measured. The design gives each bucket a rule (design §3.6).

### Risk 1.2: Recursive class graphs make linking expensive
- **Impact**: in the prototype, druid's link took about half to three-quarters of its cold build (DR-02).
- **Likelihood**: the prototype's cost came from expanding types to a fixed depth with memoised
  recursion cuts. The design does not expand: class tables are named nodes, and a link value is a set
  of atoms (design §3.3). Whether that removes the cost is a runtime question.
- **Mitigation**: DR-04 measures it before TYPE-25-02 is planned.

### Risk 1.3: Writes through declared types attach spurious members
- **Impact**: one write, `object.wave = self` into a parameter typed `Object` (kristal `wave.lua:228`),
  spread to every `Object` subclass. That accounts for 4 of the 5 spurious paths in DR-02's sample.
- **Likelihood**: likely wherever a method writes a field onto a typed parameter.
- **Mitigation**: the summarizer attaches a write through a declared type only when the written value
  is a function definition, or when the receiver is `self` inside a method of that class (design §3.2
  rule I7). DR-06 measures the coverage this costs.

### Risk 1.4: The relink after an edit costs more than it saves
- **Impact**: DRed wipes and re-derives the whole reader closure of an edit's seeds, ignoring values (design
  §3.5), so an edit read by many cells costs a relink of all of them, even where nothing they compute changes.
- **Likelihood**: moderate where one entry has many readers. A per-file STRUCT or PATCHES entry put relink p99
  in differ and gitsigns far above the gate, driven by `pg:vim` patch keys (DR-14, Coarse entries); fine
  entries brought it inside the gate (DR-14, setting (i)).
- **Mitigation**: canonical, offset-free summaries and cutoff 1 (design §3.1, §3.5 step 2), so a body edit that
  moves no digest seeds nothing; fine STRUCT, PATCH_KEY and DECL entries, so an edit seeds only the readers of
  what it changed. Gated by TYPE-25-04's relink sweep: p99 at most 25 ms pooled, in differ and in gitsigns, in
  two runs; and by the closure tests that turn red on a coarse entry (`testPatchKeySeedsOnlyItsReaders`,
  `testStructItemSeedsOnlyItsReaders`).

### Risk 1.5: An index answer lags the editor
- **Impact**: a reader would check against a summary older than the PSI it checks, and the relink would seed
  from the wrong digest.
- **Likelihood**: low. `getFileData` answers for the committed document, saved or not, and PSI is built
  from the same committed document (DR-03). Measured for one index on a light fixture.
- **Mitigation**: design §3.5 steps 2 and 3 read summaries only through `LuaSummaries.of` (`getFileData`), and
  every link query and `refresh()` run inside a read action, after the caller's commit. A summary that goes
  missing is a SUMMARY entry change (design §3.5 step 3), not a stale read.

### Risk 1.6: SCCs of about 200 files in Neovim projects
- **Impact**: DR-04 found largest SCCs of 190 to 233 files in telescope, gitsigns, blinkcmp and differ, whose
  fresh link takes 1.2 to 2.2 s (25% to 42% of their cold build). An edit that drops the state relinks such an
  SCC from scratch on the next query.
- **Likelihood**: low per edit. DRed's closure is the edit's reader closure, not its SCC: under fine entries the
  closure stayed well below these SCCs' cell counts, with no drop (DR-14, setting (i)). A drop (design
  §3.5 Drop) still costs the SCC's cold link, which Gate 1 bounds; the relink sweep allows REBUILT on at most 1%
  of edits.
- **Mitigation**: TYPE-25-04's relink sweep times differ and gitsigns each on their own, rebuilt edits included
  with their first query. **If it fails on those members**, design §3.4's wants are revisited before TYPE-25-05
  starts: narrowing the `pg:` wants of definition-library files (DR-04: telescope has 2242 library-to-library,
  790 member-to-library and 532 library-to-member `pg:` edges), and replacing the universal `c:string` want.
- **Owner**: TYPE-25-04 (Phase 5), with design §3.4 reopened by the supervisor on a fail.
- **`pg:` wants of BUG-163.** Every summary wants `pg:string`, and every class reference `pg:<class>`, so each file
  that declares `function string.f()` (or `function C.f()` without `@class C`) is an edge target of every reader.
  Its SCC then absorbs every file of its own require closure that reads strings. Measured with
  `LuaLinkExportSweepTest` (`-PwithLinkSweep`), one run per side, `372e5b3a` against the fix; the sweep reports
  SCCs and linked files, not edges, so the edge count is not measured:

  | Member | String patchers | Largest SCC | SCCs | Linked files | Link ms (URL / reverse order) |
  |---|---|---|---|---|---|
  | snabb | `core/lib.lua` (`string:split`) | 26 → 44 | 30 → 14 | 60 → 60 | 238 → 239 / 89 → 122 |
  | ldoc | `ldoc/builtin/string.lua` | 3 → 6 | 36 → 33 | 38 → 38 | 29 → 30 / 30 → 31 |
  | luals, awesome, kong | 3, 2, 1 files | unchanged (20, 8, 68) | unchanged | unchanged | 300 → 345, 78 → 82, 914 → 764 / 177 → 271, 63 → 93, 715 → 570 |
  | telescope, gitsigns, blinkcmp, differ (this risk's) | none | unchanged (190, 194, 233, 193) | unchanged | unchanged | 4278 → 5096, 2822 → 3007, 2669 → 3588, 2707 → 2908 / 3121 → 3344, 2513 → 2750, 2539 → 3702, 2481 → 2634 |

  The four members of this risk have no string patcher and their SCCs do not move, yet all eight of their link times
  rose (7% to 46%). One run per side does not separate that from noise, nor from the per-member `pg:<class>` owner
  lookups that R3 now makes. Narrowing is open: `pg:string` wanted only where a string method is read, and the
  class-function lookups cached per class.
- **Resolved by BUG-164 (DR-21).** The merging was not `pg:string`: in snabb's and ldoc's SCCs no member edge is a
  `pg:string` edge. They were closed by `pg:table`, `pg:_G` and `pg:package`, which the stdlib stubs wanted because
  they declare `---@class table`, `_G` and `package` on their own tables. A file now wants a class it declares by `c:`
  and `pc:` only. A member read wants `pf:<member>`, and a class query links the `pg:` owners itself (design §3.4).
  The SCCs are back to snabb 26 and ldoc 3. telescope and blinkcmp link times do not move with the fix. Their 5% to
  15% rise since BUG-163 is real and remains: it is the closure walk's owner lookups over twice the want keys, not
  the class-function scans (DR-21).

### Risk 1.7: What DR-14 did not measure
TYPE-25-04 ships the monotone link, the settled link and the DRed relink on DR-14's evidence. The first four
rows are DR-14's Not measured list and its Gate 0 premises addendum, which hold the evidence; this table names
what covers each:

| Open item | Covered by |
|---|---|
| The read-out half of the generic fallback, and the bare-class emission | Gate 0 lists every `generic-lost` export path, with no bar, and allows no `known-lost` one (TYPE-25-04 Phase 0); whether a lost `Unknown("generic")` is worse for a user is judged by TYPE-25-06's parity gate (DR-11). The `type.link` tests fix the read-out of `linkedClass` and `declaration` |
| Hole-text keys in place of fix C | the relink sweep's timing gate, pooled and for differ and gitsigns |
| Whether the fuzzer generates generics or patches | Phase 4's generic mode (`item`, `run`, `wrap` and the generic class `Box<T>` through `box`) and the field writes into globals and required modules; the union-env and `Unknown("generic")` mutants go red on its seeds (implementation plan, Phase 4 result) |
| The full corpus, the unit tests and the link sweep with these changes | Gate 0; the relink sweep over every member (Phase 5), twice |
| Whether the settle is still needed under monotone rules (DR-14 ran it on throughout) | Yes. The relink sweep's `-PnoSettle` runs fail in differ, and `testSettleFalsifier` is that case reduced. It goes red with the SCC link's settle off (design §3.3 Settling an SCC); with only the relink's step 3 off it stays green, so step 3 has no falsifier of its own (implementation plan, Phase 5 result) |
| A read a stored watch depends on that no hook records (no DR compared a stored watch with a fresh answer) | the watch-freshness check in the fuzzer and the relink sweep (TYPE-25-04 Phases 4 and 5); the fuzzer reads 0 stale watches over seeds 1 to 9853 in both orders, and goes red without the DECL hook |
| The cost of the settle, the read recording, the fine entries and the history-free order on a cold link | Gate 1, over export, global, class and declaration queries |
| Edits accumulating in one state, and rank maintenance | the relink sweep keeps one live service per member across every edit and its revert |
| Taking a module answer again when the SUMMARY of a candidate it examined changes (design §3.5 step 3, through the suspect reads), which DR-14's prototype did not do | `testSummaryLost` and `testSummaryMovesModule` fix the rule, and the relink sweep's timing gate bounds its cost |
| A relink whose re-derivation crosses `MAX_COMBINATIONS` drops (COMBINATION_CAP), costing one cold link of the closure's SCCs | DR-12: the corpus never reaches the cap; the relink sweep's REBUILT bar (at most 1% of edits) and Gate 1 bound it; `testCombinationCapDrops` fixes the rule |
| Ranks over the whole read graph, up to 87 ms per state on the corpus, outside Gate 1's query times | Closed by TYPE-25-04 Phase 5. Whole-graph ranks cost each differ relink 26 ms. Carrying them forward still left an 18 to 39 ms re-rank whenever the recompute condition held, which kept pooled relink p99 at 28.2 and 35.8 ms. A relink now ranks its closure alone (design §3.5 Ranks), and the state holds no ranks. Two relink sweep runs then pass, at pooled p99 9.1 and 10.2 ms (implementation plan, Phase 5 result) |
| Lookups carried across queries and relinks (design §3.5 Lookups; no DR prototyped them) | `testLookupHitReplays`, `testLookupsCarryForward`, `testGainedSummaryRemovesModulesEntry`, `testStructureMoveThenGain`, `testChangedFileLeavesNoSummary` and `testStructureMoveEmptiesNoSummary`; the fuzzer and the relink sweep compare every answer and stored watch with a fresh session, which starts with no lookups |
| One session per rewatched watch | the relink sweep's timing gate, which includes the rewatch; the lookups are shared, so only cell-level memos restart per watch |
| A relink under a changed URL order | not attempted: a reordering rename drops (design §3.5 step 2); case 10b(e) |
| Cached-read `refresh` cost and a snapshot stored after a bump made during its build | the relink sweep's cached-read p99 under 2 ms; `testBumpDuringBuild` |
| Memory of the state, its recorded reads, its lookups and `LuaLinkNames`, which grow with hole texts, patch keys and resolved names between drops | reported by the relink sweep; no gate |
| Not generated by the fuzzer: `---@class` other than `Box<T>`, methods and `:` calls, `t[k]`, aliases, varargs, multiple returns, parameters, control flow, library owners, string-keyed tables. Files added, removed and renamed, lost and gained summaries, a `require` target created with its want, files never queried and generic parameter edits are the structure mode's, but a case that brings a wanted file into the state drops (`OWNER_OUTSIDE`) and is checked by its answers only | the relink sweep's corpus edits; requirements cases 9, 10 and 10b; Phase 3's lookup rows; the structure mode makes the `matchTable`, `matchFunction` and `module` memo mutants red (implementation plan, Phase 4 result) |

## Design Gaps

### Gap 2.1: lde's `const` declarations are read as globals
lde writes `const ffi = require("ffi")`, which in its LuaJIT dialect declares a local. The engine and
the prototype both read it as an assignment to a global `ffi`, which gives 256 engine-known `G:ffi.*`
paths that should not exist (DR-02). It is an engine defect shared by both engines, so parity is
unaffected. It is not filed. TARGET-13 adds LuaJIT `const` to the grammar.

### Gap 2.2: A linked member's source element
`LuaTypeMember.sourceElement` is a `PsiElement`. `LuaOverrideLineMarkerProvider` navigates to it. A
summary holds offsets in its `locations` side table, outside the digest (design §3.1), not PSI.
- **Resolved**: a member whose value has a function node gets the `LuaFuncDecl` at that node's `locations`
  offset, found through `PsiManager.findFile` and `findElementAt`: through a class door the declaration, and through
  a value (a global, a module, a declaration) the declaration's name inside its `LuaFuncName`, as the recursive
  engine anchors each (BUG-150). A `@field` member gets its `LuaCatsFieldTag`, at the offset `locations.fields`
  records for it (BUG-150); any other member gets null (design §3.7, `sourceOf` and `fieldTag`). That loads the
  declaring file's AST when a member is converted, not when the class is linked. A function assigned to a field
  (`M.f = function() end`) and a table-valued member get null, so member navigation to them falls back to text
  resolution. The recursive engine gives a `@field` member its host declaration when it reads the class from a
  stub; the linked engine has no stub path and gives the tag. The cost is DR-19, before the `@field` lookups.

### Gap 2.3: Engine defects inflate the parity denominator
[[BUG-131]] (fields assigned after construction) and [[BUG-136]] (classes merged by host-local name)
are engine errors that the linked engine does not make (DR-01, DR-02). Parity measurement excludes
them by sample (requirements TYPE-25-R-05). Fixing them in the engine before cutover is not required.

### Gap 2.4: Keys read after a snapshot is built
A snapshot records the `LuaExportKey`s its build read (design §3.7). A `LuaTypeReference` in a
converted type resolves its class lazily, possibly after the build, so that read would not be recorded.
- **Resolved**: no key needs recording at conversion, because every class read reaches the snapshot through one
  route, and that route records. A `LuaTypeReference` resolves through `resolved` (`LuaTypeReference.kt:53`) →
  `LuaTypeManagerImpl.resolveType` → its linked branch → `LuaLinkedTypes.classType` →
  `LuaTypeSourceRecorder.reportLinkKey`, which adds `Class(n)` to every open source frame, the reference's own
  included; the reference replays that frame on every later read (design §3.7 Snapshot dependencies). When that happens while a build's frame is open, the build's
  snapshot depends on the key (design §3.7 Snapshot dependencies). A reference is resolved during a build whenever
  the build reads through it: `LuaGraphType.fromLuaType` resolves each reference it converts
  (`LuaGraphType.kt:354`), and a member lookup on a converted class resolves its bases.
- The conversion cache shares one converted type, and so one memoized reference, among every build over a
  published state (design §3.7, Conversion cache). The replay is what records the key in the second and later
  builds; the reference's first resolution records it only in the frames open then. A reader holding a converted
  type past a bump keeps the older answer until it reads a new snapshot.
- The prototype's two-build fixture recorded `Class(K)` in both builds with and without the replay, because the graph
  resolves `K` by name in each (TYPE-25-05's plan, Executed before this plan). `testMemoizedReferenceReplaysKey`
  therefore tests the replay directly.
- `testClassChangeAfterBuild` (TYPE-25-05 Phase 3) changes a class part in a third file after a reader's build
  and expects a new snapshot; it goes red when the door does not record its key. It runs as part of DR-16.

### Gap 2.5: A method call's receiver and a method's parameters
Design §3.3 evaluates `MethodCall(r, m, args, i)` as `Call(Field(r, m), [r] + args, i)`. A summary of
`function C:m(a)` lists `a` only, because the summarizer binds `self` as a variable, not a parameter.
Prepending `r` would therefore bind every argument one place late. DR-04's probe did not prepend `r`.
- **Resolution**: the summarizer records `implicitSelf`, and R4 aligns the receiver by it (design §3.1,
  §3.3 R4). Neither uniform rule is right: run through the prototype with binding on, not prepending
  binds `C.id(C, "s")` and `C:id2("s")` wrongly, and prepending binds `C:id("s")` and `C.id(C, "s")`
  wrongly (plan probe `P09`, `~/.cache/claude-scratch/type-25-02/out/plan/fixtures.txt`). Arguments are read
  only by R5, so the field, the alignment and requirements case 8b are TYPE-25-03's; TYPE-25-02 evaluates
  no argument. TYPE-25-03's detailed plan specifies them (implementation plan, TYPE-25-03 Phases 1 and 2,
  `testImplicitSelf` and `testCase8bReceiverAlignment`).

### Gap 2.6: A hole read under a non-empty environment
Cells are per term entry (design §3.3, Cells), but `eval(t, env)` takes an environment. §3.3 does not say
whether a hole evaluated under a non-empty `env` (a function body reached through a call that bound a
generic) reads the entry's cell, which was computed under the empty environment, or is evaluated
again. DR-04's probe evaluated it again, with a recursion guard of depth 48.
- **Resolution**: evaluated again, as the prototype did (design §3.3 Cells). In TYPE-25-02 a non-empty
  environment comes only from a class's type arguments. The guard never stops on the corpus (DR-04, rerun
  without R5 binding); plan probe `P08`, a generic class's method that calls itself through a `Box<T>`
  local, stops at it 4 times and links to the empty value. TYPE-25-03's bindings add environments, and
  the guard bounds depth, not work: a generic function that calls itself twice per level re-evaluates
  about 2^48 holes in one cell, and only `LuaSccLinker.pass` checked cancellation. TYPE-25-03 keeps
  re-evaluation and bounds it. A variable evaluated under an env (TYPE-25-03's `VarRef` rule) is a
  re-evaluation too, and both kinds go through one guard: once per `(file, term, env)` within one cell's
  evaluation, at most `HOLE_DEPTH` deep, each one checking cancellation. Every result is recorded, a depth-cut one
  included, so the total stays bounded past `HOLE_DEPTH`; a non-cyclic chain deeper than that loses its
  tail to the empty value, and a key first reached near that depth keeps its cut-short value for later,
  shallower reads in the cell (design §3.3 Cells; implementation
  plan, TYPE-25-03 `testDoubleRecursionIsMemoised` and `testVariableDiamondIsRecorded`, whose probes took
  30 and 1700 re-evaluations with the record and were still running at 20 s and 1 s without it).

### Gap 2.7: A value-carrying atom captures an early empty value
`Class(n, args)` and `Node(ref, env)` carry values. A pass that evaluates them before their argument's
cell is filled stores an atom holding the empty value, and cells only grow, so that atom stays. In DR-05
it made fallo's `lua/fallo/init.lua` depend on cell order (`Class(Result, args)` with an empty argument,
in a single-file SCC), and requirements case 10b's `ga`/`gb` fixture (R5 binding `T` to an empty value)
differ under all 4 cell orders. It is deterministic, as design §3.3 requires.
- **Resolution for `Class(n, args)` (TYPE-25-02)**: no atom can capture an empty value without R5. A
  `ClassRef`'s arguments are type terms (`LuaSummaryTypeReader` emits no hole, `VarRef` or `Require`), and
  each evaluates to a non-empty value: an unbound `Generic` is `Unknown("generic")`, a class environment
  binds only a `Class` atom's non-empty arguments, and an alias cycle, which the prototype evaluated to the
  empty value (`C:Box<{}>`, plan probe `P07`), is `Unknown("alias-cycle")` (design §3.3 R6). fallo's
  empty argument is `E` of `Result.err(err)` (`lua/fallo/init.lua:116-120`), bound by the prototype's R5.
- **Owner of the rest**: TYPE-25-03, whose binder is the only source left. Its plan keeps empty values out
  of atoms at rule level (design §3.3 R5, Empty values, Pending and projection): an empty binding is not a
  binding; a call whose return mentions a name with an empty argument is pending
  (`testEmptyBindingIsPending`); a name the return does not mention is projected out of the env, so an
  argument filled late changes no key (`testUnmentionedArgumentIsProjected`); and an empty value derived
  from a non-empty argument leaves the name unbound (`testNonEmptyArgumentWithEmptyBinding`). A binding
  that is non-empty but not yet complete is still captured (implementation plan, TYPE-25-03, Where R5
  stops, fixture `Q04`) during the union fixpoint. Monotone instantiation (design §3.3, DR-12) evaluates the return once per
  argument atom, so a late atom adds its own node instead of widening a captured one; TYPE-25-04's
  `testSettleFalsifier` runs `Q04` in both file orders as one of its candidates. Under these rules case
  10b's `ga`/`gb` fixture does not depend on cell order either († `Q03`, the same value in both orders), and
  case 10b keeps it as a cycle to rename and edit.

### Gap 2.8: Summary gaps in TYPE-25-01
DR-09's samples traced two misses to how LuaCATS comments are read, not to the linker. Both are
reproduced by `testS01SummaryGapRepro` in DR-09 round 2's probe (output:
`~/.cache/claude-scratch/type-25-02/out/round2/controls/summary-gaps.txt`). Both readers share the
defects, and each needs a bug filed against the LuaCATS reading the summarizer and the engine share.
- **`@field package` names a field `package`.** `LuaCatsDeclarations.fieldMember` treats `private`,
  `protected` and `public` as scope keywords, but not `package`. So `package` is read as the field name,
  and the real name as its type. Reproduction, one file `pkg.lua`:
  ```lua
  ---@class Inst
  ---@field package _f number
  ---@field g number
  local M = {}
  return M
  ```
  `fieldMembers` gives `[package:_f, g:number]`; `LuaSummaries.of(pkg.lua)` gives class part `Inst` with
  fields `{g, package}`; the linked export has `R.g = number` and `R.package = class:_f`, and the engine
  `R.package = ?`. Expected: fields `{_f, g}` and `R._f = number`. Every druid `@field package` member
  (`druid_instance.lua:17-27`) is missing this way, including the 11 sampled `R.druid._input_filter`
  paths.
- **A `---` block right after a `--` line is not a LuaCATS comment.** Reproduction, one file `al3.lua`:
  ```lua
  -- a plain comment
  --- @class CTrig
  --- @field id integer

  --- @type CTrig
  local trigger = { id = -1 }
  function trigger.go() end
  return trigger
  ```
  No `LuaCatsComment` is found at offset 0, so `CTrig`'s only class part is the method part holding
  `go`. The linked export is `class:CTrig` with no `R.id`, and the engine gives `table` with
  `R.id = number`. Expected: class part `CTrig` with field `id`, and `R.id = number`. Without the
  `--` line (`trig3.lua`, `al2.lua`) the class part is read. In the corpus this drops every `@field`
  of blink's `blink.cmp.CompletionTrigger` (`completion/trigger/init.lua:3-21`), whose `@class` follows
  plain `--` lines. Its 7 class parts are all method parts.
- **Resolved by**: BUG-137 (`@field package`) and BUG-138 (block after a `--` line), filed from these reproductions. TYPE-25-01 has shipped, and the defects
  are not in its code alone. They must be fixed before TYPE-25-06's parity gate (DR-11), because they
  change both engines' answers.

### Gap 2.9: A declaration path added to a file outside the state bumps nothing
- **Blocked**: TYPE-25-04 Phase 3, `testDeclarationAdded`.
- **The case**: `d.lua` = `local a = 1` / `return 1`; `declaration(d.lua, "local:c#0")` queried (null);
  `t0 = readTracker({Declaration(d.lua, "local:c#0")}, refresh())`; then `local c = true` is inserted after
  the first line and `refresh()` runs. The plan expects `t0` to read -1. Run on the Phase 3 branch, it
  reads 577 (the structure count plus the dumb count). The watch is never bumped.
- **Why the design cannot deliver it**: the query records DECL(`d.lua`, `local:c#0`) and SUMMARY(`d.lua`),
  as design §3.5 Recorded reads says ("recorded before the path is looked up, so an absent path is a read
  too"). But `LuaLinkSession.declaration` links the file only after it finds the path, and `linkFor` does
  the same (Phase 2's `holds` check). So `d.lua` is not a state file. In step 2 a changed file outside the
  state bumps a watch only through `wanted` (wants of state files) or `named` (a watch's OWNERS reads). It
  also makes SUMMARY dirty when the summary was gained or lost. None of these applies: `d.lua` owns no key,
  and its summary exists before and after. Step 3 makes DECL entries dirty only for changed *state* files.
  So nothing dirties the watch's DECL read, and step 2 records the file's count only.
- **What the plan's mutation assumes**: "recording DECL only after the path is found: `t0` keeps its count".
  This implies a DECL entry of `d.lua` can be dirty, which needs `d.lua` in the state.
- **Resolved by**: design §3.5 step 2's `filed` rule. A reader of a changed read is invalidated whether or not
  its file is in the state: every watch with a read keyed to a changed file outside the state is bumped. On
  a structure move, every watch with a SUMMARY read of a file outside the state is bumped too, which also
  covers a rename that gains a summary without moving a count. `testDeclarationAdded` and
  `testRenameGainsSummary` fix the rule.

### Gap 2.10: An edit to a file whose PSI is unloaded is a structure move
- **The case**: `y.lua` = `n = 1` and `h.lua` = `local _ = 0`, with `global("n")` queried, and then `h.lua`'s
  document set to `n = "s"` and committed. Whether `h.lua`'s PSI is still loaded at the commit depends on the
  garbage collector. When it is not, `PsiDocumentManagerBase.handleCommitWithoutPsi` fires a file-less
  `PROPERTY_CHANGED` (`propUnloadedPsi`) instead of a tree event of `h.lua`. `LuaSourceChangePreprocessor` counts
  that as `structureChanged()`, and `h.lua`'s URL count does not move. Run on the Phase 3 branch, the structure
  count rose by one in some runs and not in others. A deletion of such a file fires the same event.
- **Effect**: the relink is correct either way, because a structure move rechecks every state file and retakes
  every lookup. What depends on the collector is the path taken and its cost. On a structure move the edit
  reran step 2's URL-order and content checks for every state file, retook every lookup, and dropped
  (OWNER_OUTSIDE). Otherwise it was a NONE relink. Every tracker's count also moves, since a count includes the
  structure count. In tests this flips mutation results and moved requirements case 10's unchanged count.
  `LuaRelinkTestCase` now holds every file it adds until tearDown, and so does the fuzzer, which therefore never
  takes this path.
- **Not decided**: whether the live IDE should map `propUnloadedPsi` to its file's URL. The event carries no
  file, so this would need the document's file from the commit. That belongs to the change tracker, not
  TYPE-25-04. The relink sweep (Phase 5) measures how often an edit takes this path.
- **Status**: open.

### Gap 2.11: What the linked conversion does not carry
`LuaLinkedTypeConverter` (design §3.7) gives a `LuaFunctionType` one return type, the first slot, where the
summary keeps every slot (Technical Debt, multiple returns); it marks no parameter optional, takes `...` as the
only vararg, and leaves `countsArguments` false; the Effect bullet states the arity checks that still run.
A generic class's members are generic where a part's field term is the class's own `Generic`, and where a table's
field or index term is one (`T[]`, `{ k: T }`) or a function's parameter or return mentions one (BUG-151); a member
whose own term is a union mentioning one (`T|number`) converts by value, its `T` as `unknown`. `methodTemplates`
holds a member only when its function has a declared signature and its own generics. A generic base's arguments
(`---@class S : Box<string>`) are kept as a `LuaParameterizedType` supertype, and an inherited member the
flattened answer leaves `unknown` is left to it (BUG-151). A generic's bound (`---@generic T : Base`) is kept in
`LuaSymFunction.bounds` and converted onto the `LuaGenericType` (BUG-151). A `---@param` tag that names no parameter (a stray tag, or
`...`) does not make a declaration's signature declared in the summary, where the recursive engine counts it
(design §3.2).

A cyclic class hierarchy loses, from `superTypes`, the base edges that close its cycles, by design §3.7's Cycle
cut: within an SCC of the class-base graph only edges from a lower to a higher name survive. Members are not cut.
So for `@class A : B` / `@class B : A`, both classes have members `a` and `b`, but `B` is not assignable to `A`.
The recursive engine overflows the stack on such a hierarchy instead.

A table whose metatable has `__call` converts to a table, not to something callable. The linker evaluates `__call`
(`LuaLinkCalls.callTable`), so a call inside a summary links; a consumer that calls the converted table gets the
recursive engine's answer for calling a table, `{ ... } is not assignable to fun(p)` as a `HYPOTHESIS` and an
`unknown` result. This limit is shared by both engines: the recursive engine gives the same answer for a callable
table in one file. It does not block TYPE-25-06's cutover, because both engines miss `__call` the same way. BUG-145
tracks callable tables.

The prototype ran differences in a declared signature and in a `---@param self`-only method against the
switch-off engine; they are listed in TYPE-25-05's plan, Executed before this plan.
- **Effect**: each shows up as a differing finding or export path under the switch. The arity limits do reach the
  user where a function value meets a function type: `LuaTypeGraph.checkFunctionCompatibility` calls `reportArity`
  (`LuaTypeGraph.kt:1242-1308`) for every function-to-function pair at `REPORT`, `WARNING` when the signature is
  declared, `HYPOTHESIS` otherwise. A direct call to a declaration-typed callee is counted only by
  `LuaTypesVisitor.reportDeclaredArity`, which needs `countsArguments`, so with it false a cross-file call to a
  `---@param`-declared function is not counted at all (DR-20: `LuaCrossFileArityTest` fails under the switch).
- **Measured by**: TYPE-25-05's findings agreement (Phase 5) on the corpus, whose traced differences that end at one
  of these limits are recorded here; classified by DR-11.
- **Measured** (TYPE-25-05 Phase 5, at the story's head): `compared=2025 equal=1266 share=0.6252`. These traced sample
  differences end here (evidence `traces.md`).
  - **No parameter optional**, as `Too few arguments` (`WARNING`) or as a union of the converted and in-file forms
    of a method:
    - `ngx.ocsp`'s `max_len?` and `max_err_msg_len?` (kong `clustering/tls.lua`);
    - `ngx.encode_base64`'s `no_padding?` (kong `clustering/utils.lua`);
    - `uv_handle_t:close`'s `callback fun()?` (telescope `async_job.lua:260`);
    - `table.insert`'s `pos?` and `value?` (awesome `gears/table.lua`);
    - `LevelSequenceConfig:new`'s `path?` and the rest (opensmce `Configs/LevelSequence.lua:22`);
    - gitsigns `DiffPanel` methods (`actions/diff.lua`).
  - **A recursive-engine answer that is wrong**, so the switch-on result differs:
    - Modules the recursive engine leaves `any` or `{ }` that the linked engine resolves: factoryplanner
      `backend.data.Object`, and kong `pl.file`. The `pl.file` resolution is the builder's
      `/usr/local/share/lua/5.1/pl/file.lua`, outside the corpus.
    - In-file hypotheses the switch removes: telescope `:close`/`:iter`, and opensmce `self.sequence`'s 71
      `{ } | { }[]` findings.

  Two traced causes were defects, not limits, and are fixed: a function's `...` reaches the summary (BUG-142), and
  `return setmetatable(t, mt)` links as `t` (BUG-143).
- **Resolution**: optional parameters, `countsArguments` and the builtin class names are TYPE-25-06 Phase 1 (S-1,
  S-3, S-4); the generic limits are BUG-151's fix. The first-slot return, the `...`-only vararg, a union member
  term's generic, the cycle cut and callable tables stay, as above.
- **Status**: resolved for TYPE-25-06 Phase 3: Phase 1 and BUG-151 have landed; what stays is listed above.

### Gap 2.12: A converted class's members already hold its bases' members
The cut acts only on `LuaLinkedClass.shape.bases`, which become `superTypes`. `localMembers` come from `LuaLinkedClass.members`, which
`LuaLinkSession.linkedClass` (`LuaLinkSession.kt:84`) fills from `LuaLinkReader.classMembers` (`LuaLinkReader.kt:39`),
and that reaches inherited members over the uncut bases (`LuaLinkMembers.kt:144`, `:155`, `:173`; `classMember`,
`:71`).
- **Executed** (TYPE-25-05 Phase 3, `LuaLinkedDoorsTest`, switch on): `B`'s `superTypes` was empty and nothing
  overflowed, in both resolution orders, but `B.getMembers().keys` was `{a, b}`.
- **Resolved**: the members stay the linker's flattened answer, which TYPE-25-04's fuzzer and sweep validated and
  which terminates on a cycle; changing it would move class digests and watches. The cut keeps `superTypes`
  acyclic, so the `LuaClassType` walks end. Design §3.7, Cycle cut, states the outcome, and Gap 2.11 its loss.
- **Status:** resolved.

### Gap 2.13: A callee found by text resolution is a read no watch covers
- **Found by**: BUG-147, `LuaIndexLookupTest.testLosingOneOfTwoDeclarationsRetypesTheCallback_MAINT69_TC11`
  under `-PlinkedEngine`.
- **The case**: `od.lua` = `---@param cb fun(x: string)` / `function O69.f(cb) end` / `function O69.f(cb) return 1
  end`; `ob.lua` = `O69.f(function(x) print(x) end)`. Deleting `od.lua`'s second declaration leaves `x` in `ob.lua`'s
  settled snapshot `undefined`, and a full rebuild gives `string`.
- **Why the design does not deliver it**: `x`'s type comes from `LuaExpectedCallbackResolver.resolveCalleeDeclaration`,
  which resolves `O69.f` by name (`LuaNameReference`, the GLOBAL_DECLARATION index) because the snapshot's graph
  has nothing for it: `Global(O69)` is `{?global-external}`, since no file declares `O69` and R2 reads no patches.
  Only the declaration it finds is read through a door (`Declaration`, design §3.7). The candidate set itself, an
  index read of every file declaring `O69.f`, reaches no link key: a snapshot depends on its file, its link keys'
  watches and the target tracker only (design §3.7, Snapshot dependencies). Executed: before the edit the name has
  two targets and `resolve()` is null, so no door is asked; the keys are `Global(print)` and `Global(O69)`,
  `od.lua` is not in the state, the edit moves neither watch, and the generation stays 0. With the switch off the
  read is a recorded index lookup (`recordNameKeys`, MAINT-69), which TYPE-25-06 Phase 6 deletes.
- **Options for the decision**:
  - keep the MAINT-69 lookup tracker as a dependency of a linked snapshot for the lookups its frame recorded, and
    keep `recordNameKeys` in Phase 6;
  - an export key for the declarations a name resolves to, whose watch reads the owners and PATCH_KEY entries of
    its declaring files;
  - R2 answering an undeclared global's patches (R7), so the graph types `O69.f` and the resolver's text path is
    not reached; this moves R2 for every patched global.

  A watch that records OWNERS(`pg:O69`) for `Global(O69)` is not enough: it bumps only while the patcher is
  outside the state, and an edit inside it dirties PATCH_KEY entries that `Global(O69)` does not read.
- **Decision (2026-12-19)**: the first option. A linked snapshot whose frame fell back to text resolution depends
  on the MAINT-69 lookup tracker for the lookups it recorded, and Phase 6 keeps `recordNameKeys`. The fallback
  already is a name lookup, and the tracker is the existing record of what such a lookup read. The second option adds
  a new key and watch for a path the linked engine should rarely take. The third moves R2 for every patched global
  and widens the `pg:` wants BUG-164 is already narrowing. Revisit if a parity or sweep run shows the fallback is
  common.
- **Status**: closed by BUG-147. `LuaLinkedSnapshots.result` adds `LuaSourceChangeTracker.lookupTrackerFor(frame)`
  when the build recorded lookups: the files answering them and the MAINT-69 lookup term, and none of the frame's
  other sources. `recordNameKeys` records for a call passing a function literal even when the graph types its callee
  (2 lookups in BUG-147's probe), so the tracker is common; it rebuilds a reader only when a file declaring the
  callee's name as a global changes, or the set of such files does (BUG-147 §5, Cost).

## Pre-Implementation De-risking Tasks
DR-01 and DR-02 are the prototype spikes that motivated this item. DR-03 was run for a design
decision. The others are measurements owned by the story named in each row. Each must be run
before that story is planned in detail, except DR-11, which is TYPE-25-06's own acceptance gate, and DR-15 to
DR-19, which TYPE-25-05 runs in the phases its detailed plan names.

| ID | Action | Resolves | Owner | Status |
|----|--------|----------|-------|--------|
| DR-01 | Summary-link spike: coverage, cost and stability of an indexer with no classes | whether to explore the shape | — | done: do not plan yet |
| DR-02 | Class-coverage spike: the same with class members attached | whether to plan | — | done: plan, gated |
| DR-03 | Probe: does `FileBasedIndex.getFileData` reflect an edited document | Risk 1.5 | TYPE-25 | done: yes, once committed |
| DR-04 | druid link cost with named class nodes | Risk 1.2 | TYPE-25-02 | done: pass |
| DR-05 | Determinism across query orders | TYPE-25-R-02 | TYPE-25-02 | done: pass |
| DR-06 | Coverage and spurious paths with rule I7 | Risk 1.3 | TYPE-25-01 | done: pass |
| DR-07 | Edit stability with classes | Risk 1.4 | TYPE-25-04 | done: pass |
| DR-08 | Incremental relink cost with the cutoffs | Risk 1.4 | TYPE-25-04 | done: file-level fails, cell-level passes on time with a cell-state gap |
| DR-09 | What the unions and root-only patches change against the engine | design §3.3 | TYPE-25-02 | done: pass (round 2) |
| DR-10 | Summary index time and size, corpus plus definition libraries | design §3.1 | TYPE-25-01 | done: pass (round 3) |
| DR-11 | Parity gate: both engines over the type corpus | TYPE-25-R-05, TYPE-25-R-09 | TYPE-25-06 Phase 3 | todo |
| DR-12 | Monotone generic instantiation, and what makes the cell-level relink equal a from-scratch link | DR-08 follow-up | TYPE-25-04 | done: the equality needs a settled link and a settled relink; monotone instantiation is not needed |
| DR-13 | The new-cycle walk: does walking from every new read edge, at any rank, make the relink equal a from-scratch link | DR-12 | TYPE-25-04 | done: the walk is needed and sufficient for the four constructed cases and costs 1.45% of relink time; the new `swap` edit shape fails in every variant, the control reads 0 only with three fixes to DR-12's rule (A, A2, B) and history-free tie order; next step is a fuzzer |
| DR-14 | DRed relink: wipe the reader closure of the changed definitions and entries, re-derive from empty | DR-13 | TYPE-25-04 | done: 0 raw and 0 sound mismatches on the fuzzer and five members once STRUCT and PATCHES entries are fine-grained, R5 is monotone and an unbound generic links as empty; relink p99 19.33 ms |
| DR-15 | The switch in a forked test JVM: does the system property `lunar.types.linkedEngine=true` turn `isLinked()` on | the switch-on suite run | TYPE-25-05 | done: pass; the flip tests run in the switch-off suite only |
| DR-16 | Linked snapshot invalidation: kept across a body edit, dropped on an export or class change and on a flip | TYPE-25-R-04, TYPE-25-R-06 | TYPE-25-05 | done: pass |
| DR-17 | No nested builds on the corpus with the switch on: are the consumers of design §3.7 every cross-file read a build makes | TYPE-25-R-03 | TYPE-25-05 | done: pass |
| DR-18 | Does a deep file overflow `LuaDeclPaths`' walk on a small stack before the parser fails | TYPE-25-05 Phase 1's test | TYPE-25-05 | done |
| DR-19 | The cost of locating member source elements on the MAINT-60 sweep | Gap 2.2 | TYPE-25-05 | done: fail on cold p99 (+50 ms), one run each; the cost is kept and gated by TYPE-25-R-09 |
| DR-20 | Pre-gate triage: which engine differences to fix before DR-11 | TYPE-25-R-05 | TYPE-25-06 | done: four fixes in TYPE-25-06 Phase 1; BUG-146 to BUG-156, all before Phase 3 |
| DR-21 | Which summaries want `pg:<class>`: does a class's declaring file need the functions patched onto it | Risk 1.6, BUG-164 | TYPE-25-06 | done: no; BUG-164 |

### DR-01: summary-link spike (formerly TYPE-23)
- **Question.** Would per-file export summaries, linked with a fixpoint per `require` SCC, match the
  engine's inferred exports, cost far less than nested builds, and stay unchanged under edits?
- **Stop rule.** Plan only if coverage is high, linking is far cheaper, and most edits leave summaries
  unchanged.
- **Method.** A throwaway indexer walked one file's PSI with no cross-file resolution and produced
  symbolic types with named holes (`require(m)`, a global, a field or call of a hole) and patches
  (writes into another file's table). A linker built SCCs over `require`, global-use and patch edges,
  iterated each to a fixpoint (cap 10), and expanded each export to depth 4 under a 100k-step budget.
  Exports were compared with `getModuleType` and global types as kinds at depth 2, paths `R`, `R.f`,
  `R.f()` and `G:name`, with the AST loaded. Run 4 covered 35 members and 2026 files, on the libvirt
  builder at `1b3d2dc1`. The prototype and outputs are at `~/.cache/claude-scratch/type-23/`.
- **Results.**

  | Measure | Result |
  |---|---|
  | Engine-known export paths matched | 12056 / 23040 = 52.3% |
  | Index, whole corpus | 1055 ms |
  | Link, whole corpus | 1717 ms, of which 709 ms resolving module names |
  | Base cold builds, whole corpus (MAINT-71 `base1`, `base2`) | 68705 ms, 67473 ms |
  | factoryplanner's largest SCC | 65 files, 6 iterations, 155 ms. It exists only with global edges; over `require` edges alone its largest SCC is 1 file |
  | Sweep edit (`local _ = 0;` in the last function body) | 2025 of 2026 leave the edited summary unchanged; none changes another file's |
  | Export edit (`<name>.__t23 = 0;` before `return <name>`, 1249 files) | 1151 change the edited summary; 111 change another file's, most in prism 28, opensmce 25, factoryplanner 18 |
  | Relink, whole member per edit | mean 46 ms |
  | Controls | non-cycle require equal on every path; the BUG-102 §1.3 cycle gives `string` in both files whichever is read first, where the engine's answer depends on the order; forward and reverse link order give identical exports |

  Parsing, 15.3 s over the corpus, is in the base cold figures and not in the link figures.
- **Misses.** The largest bucket was class members the indexer never attached (7524 paths). Next came
  parents absent because of that, the expansion budget (1384), complex annotations, dynamic and
  external requires. 9667 paths were present in the linked export and absent from the engine's: fields
  assigned after construction, filed as [[BUG-131]].
- **Verdict.** Do not plan yet: cost and stability held, coverage did not, and the misses were the
  indexer's limits.

### DR-02: class-coverage spike (formerly TYPE-24)
- **Question.** With class members attached, is coverage over 90% where the engine is right, with the
  remaining misses in nameable buckets and cost still far below cold builds?
- **Method.** DR-01's prototype, extended, run at `b67ff713`. Its files and the classified sample are at
  `~/.cache/claude-scratch/type-24/`.
  - The indexer attaches `---@class C: A, B` and its `@field`s to the annotated table, whether hosted or
    bare. It also attaches `function C:m`, `C.f`, `C.x = …` and `self.x = …`, resolves `---@return self`,
    and treats `X:extend()`-style calls, `Class(Base)`-style calls and `setmetatable(t, {__index = B})`
    as inheritance. A write through a `---@param`/`---@type C` value attaches to class C (613 writes).
  - The linker inherits members in base declaration order with own fields winning, merges `@class`
    parts by name, and gives the instance when a class table is called. It memoises results per symbol
    and depth, and raises the budget to 2M steps.
  - The sample: 66 engine-known mismatches and 33 linker-only paths, seed 24, stratified by bucket, each
    traced to source.
- **Results.**

  | Measure | Result |
  |---|---|
  | Engine-known export paths matched | 19898 / 23042 = 86.4% |
  | The same, excluding paths where the engine is wrong | **91.6%** (90.8% to 92.9%) |
  | Engine-wrong among engine-known mismatches | about 1315. 909 are two clusters: a library `love.Object` merged into prism's `Object` (653, [[BUG-136]]) and lde's `const` read as a global (256, Gap 2.1). Outside them, 8 of 44 sampled |
  | Linker-only known paths that are correct | 27 of 33 sampled, 82% (66% to 91%); 5 spurious, 4 from one write (Risk 1.3) |
  | Index, whole corpus | 2.0 to 2.1 s |
  | Link, whole corpus | 4.5 to 5.9 s, about 10% of base cold |
  | druid | link 2.1 to 3.5 s against a 4.6 s cold build. Keeping results with recursion cuts across SCCs gives 349 ms but drops druid's coverage from 0.89 to 0.67 |
  | SCCs at the iteration cap, stack overflows, budget hits | 0, 0, 0 |
  | Controls | DR-01's two still pass. A class fixture (`shape.lua` with `---@class Shape`; `square.lua` with `---@class Square : Shape` on `setmetatable({}, { __index = Shape })`, `---@return self` on `Square:me`) matches the engine on all 4 and all 9 paths |

- **Remaining engine-right misses, after the two clusters.** Complex annotations, meaning generics,
  `fun(...)` and table literals (375 + 263); library class members (224, LÖVE, luv, Neovim); globals
  defined outside the member (216 + 85); recursion cuts (191 + 84); union against a single kind (128);
  class against table (113); others under 90 each.
- **Not established by the spike.** Field, parameter and generic types deeper than kinds at depth 2.
  Context-dependent results inside multi-file cycles. Edit stability and relink cost with class edges.
  The stub path of `getModuleType` (every comparison loaded the AST). Definition libraries: the engine
  saw them and the prototype did not.
- **Verdict.** The stop rule is met by 0.8 points at the low end. Plan the redesign, gated on
  generics, definition-library summaries, and a representation of recursive class types that removes
  druid's cost without the coverage loss.

### DR-03: index freshness of an edited document
- **Question.** Does `FileBasedIndex.getFileData` return the index entry for a document's current
  content, before and after commit and before save? This decides whether the edited file's summary may
  come from the index like every other file's (design §3.5).
- **Method.** A throwaway light-fixture test, `Type25IndexFreshnessProbeTest`, deleted after the run.
  It adds `m.lua` = `---@class Alpha\nlocal A = {}\nreturn A\n`, then replaces `Alpha` with `Beta` in the
  document inside a write command. It records `getFileData(LuaCatsTypeNameIndex.KEY, …).keys` after each
  step, and `getContainingFiles` for both names, and fails with the record as its message (the XML
  report's message is quoted below, one step per line). Run as `test --rerun --no-build-cache --tests
  *Type25IndexFreshnessProbe*` on the libvirt builder at `5786caef`. The output exists only in the
  builder's XML report; it is copied verbatim to `~/.cache/claude-scratch/type-25/dr03-output.txt`.
  `probe1.log` there is an earlier run of the probe that asserted nothing and is not evidence.
- **Output.**
  ```
  PROBE25 initial fileData=[Alpha]
  PROBE25 uncommitted fileData=[Alpha] committed=false
  PROBE25 committed-unsaved fileData=[Beta] unsaved=true
  PROBE25 committed-unsaved containing Beta=1 Alpha=0
  PROBE25 after-containing fileData=[Beta]
  PROBE25 saved fileData=[Beta]
  ```
- **Verdict.** The index answers for the **committed** document, saved or not, and not for an
  uncommitted one. PSI is also built from the committed document, so the linker and the checker see
  the same version of every file. The edited file's summary may come from the index like every other
  file's. A control: the initial read gives `Alpha`, so the probe can tell the two versions apart.

### DR-04: druid link cost with named class nodes
Owner TYPE-25-02. Build the atom-set linker of design §3.3 over DR-02's summaries, on druid and prism.
Measure link time three times each against `base1` cold, and druid's coverage against DR-02's 0.89. Also
report, per corpus member, the largest SCC and closure (files) and the owner lookups per link, since the
`c:string` and `Str` wants can widen both. **Pass:** druid's link is under 20% of its cold build, and
coverage is 0.89 or more. **Fail:** go back to design §3.3 before TYPE-25-02 is planned.

- **Method as run.** A throwaway linker, `Type25LinkProto.kt`, implementing design §3.3 and §3.4 over
  the real TYPE-25-01 summaries: every file's summary is read through `LuaSummaryIndex`, and owners and
  keys through `LuaSummaries`, at `1082603c`. The probe has no summarizer of its own.
  - It has atoms `Prim`, `Node(ref, env)`, `Class(name, args)` and `Unknown`, and per-entry cells that
    only grow. SCCs come from iterative Tarjan over the §3.4 wants, neighbours in URL order. Each SCC is
    linked from scratch in (URL, cell id) order to a fixpoint capped at 64 passes. Rules R1 to R4, R6
    and R7 are as written. R5 binds a generic to the whole argument value; R5 proper is TYPE-25-03's.
  - Three points §3.3 leaves open were decided as follows. A `MethodCall` passes its arguments without
    prepending the receiver, because a `function C:m` summary's parameters exclude `self`. A hole under
    a non-empty environment is evaluated again rather than read from its cell, with a depth guard of 48.
    A read of a cell outside the reader's closure is counted.
  - Exports are compared with the engine as in DR-02: kinds at depth 2 over `R`, `R.f`, `R.f()` and
    `G:name`, with the AST loaded.
  - Link time covers the whole member, graph and fixpoint, with a fresh service on each of three runs.
    In the full test the indexes are already warm, so druid and prism were also timed in test
    invocations of their own, twice each (`isolated-timing.txt`).
  - 35 members, 2026 files, libvirt builder, `1082603c` plus the probe. The full test was run twice
    (`run1`, `run2`) with `builder-run libvirt "test --rerun --no-build-cache --tests
    net.internetisalie.lunar.corpus.Type25LinkProbeTest"`. Raw output, aggregation (`bin/agg.py`) and
    probe source are in `~/.cache/claude-scratch/type-25-02/`, under `out/`, `bin/` and `prototype/`.
    The figures below are from `run2`. `run1` gives the same linked exports.
- **Controls.**
  - DR-02's fixture.
    - `c.lua` and `d.lua` match the engine on every path. `shape.lua` matches on all 4.
    - `square.lua` differs on exactly `R.id` and `R.name`, which are `?` because R3's union over its
      bases takes the stub's `setmetatable` `table` return as a second base (DR-09). With R3 switched to
      first-wins, `square.lua` matches the engine on all 9 paths.
    - No cell is read outside its edges.
  - Requirement cases 3, 4 and 4b give the same exports in every query order, again with no
    off-edge reads.
- **Results.**

  | Measure | Result |
  |---|---|
  | druid link, own invocation | 456 / 357 / 298 ms and 395 / 304 / 234 ms: 5.1% to 9.9% of its 4595 ms cold build |
  | druid link, in the full test | 72 / 62 / 162 ms (run 1: 79 / 73 / 76): 1.4% to 3.5% |
  | druid coverage | 3522 / 3774 = **0.933** |
  | prism link, own invocation | 347 / 299 / 244 ms and 376 / 271 / 223 ms: 8.9% to 15.0% of 2513 ms |
  | prism coverage | 2686 / 6107 = 0.440. The loss is R3's union (DR-09) |
  | Whole corpus link | 9308 / 8339 / 8591 ms: 12.1% to 13.5% of `base1`'s 68705 ms |
  | Whole corpus coverage | 17422 / 23042 = 0.756 (DR-06: 0.864). 3216 engine-known paths change with R3's union; under first-wins, 3210 of them match the engine |
  | Largest SCC and closure (files) | telescope 190 / 200, gitsigns 194 / 195, blinkcmp 233 / 238, differ 193 / 205, opensmce 114 / 168, factoryplanner 100 / 104, kong 68 / 107. Ten members share one 26-file library SCC. Per member in `agg.txt` |
  | Members over 20% of cold | telescope 30% to 42%, gitsigns 36%, blinkcmp 36% to 41%, differ 25% to 27%, kong 25% to 26%, tntmetrics 22% to 28%, tntcrud 19% to 21% |
  | What builds the large SCCs | `pg:` wants. In telescope's: library to library 2242 `pg:` edges, member to library 790, library to member 532. `c:string` adds 241 library to stdlib and 96 member to stdlib |
  | Without the `c:string` want | largest SCC telescope 166, gitsigns 173, blinkcmp 202, differ 169, factoryplanner 73 |
  | Without the `Str` wants | prism 38 to 30, opensmce 114 to 85; at most 3 files elsewhere |
  | Owner lookups per link | 19 (beequeue) to 2815 (blinkcmp) |
  | Passes, capped SCCs, overflows, off-edge reads | at most 9; 0; 0; 0 |

- **Coverage under the revised R3 (round 2).** Rerun with DR-09 round 2's revised join, same run
  command (`testM*`), output `out/round2/dr04/`. Time is not re-gated.

  | Measure | Round 1 | Round 2 |
  |---|---|---|
  | druid coverage | 3522 / 3774 = 0.933 | 3522 / 3774 = **0.933** |
  | prism coverage | 2686 / 6107 = 0.440 | 5311 / 6107 = 0.870 |
  | kristal coverage | 2752 / 3683 = 0.747 | 3297 / 3683 = 0.895 |
  | Whole corpus coverage | 17422 / 23042 = 0.756 | 20633 / 23040 = **0.896** (DR-06: 0.864) |
  | Passes, capped SCCs, overflows, off-edge reads | at most 9; 0; 0; 0 | at most 9; 0; 0; 0 |

- **Rerun without R5 binding.** TYPE-25-02 binds no generic (R5 is TYPE-25-03's), so its plan reran the
  prototype with binding off (`ProbeMode.noBind`) over the same 35 members, at `d2b348e1` on the libvirt
  builder (`test --rerun --no-build-cache --tests ...Type25LinkProbeTest.testM*`, the probe returning before
  the DR-09 counterfactuals). One fresh service linked every file in URL order and another in reverse URL
  order. Output: `out/plan/members.jsonl`; probe source: `planprobe/`.

  | Measure | Binding off |
  |---|---|
  | Most passes in any SCC; capped SCCs; overflows; off-edge reads | 9; 0; 0; 0 |
  | Files whose rendering differs between URL and reverse URL order | 0 of 2026 |
  | Hole-guard stops (design §3.3 Cells), binding off and on | 0 and 0 |
  | Largest link (ms) | telescope 1478, blinkcmp 1440, differ 1231, gitsigns 1176, kong 704 |

- **Verdict.** Pass. druid's link is at most 9.9% of its cold build, and its coverage is 0.933. Two
  results fall outside the gate. Neovim members link SCCs of about 200 files, mostly through `pg:vim`
  wants, at 25% to 42% of their cold build. R3's union lowers corpus coverage, as DR-09 records.

### DR-05: determinism
Owner TYPE-25-02. For every corpus member, query every file's export with a fresh `LuaLinkService` per
order, in URL order, reverse URL order and three seeded shuffles of the query order; repeat each order
after linking another member's files first. Compare every export's digest rendering (design §3.5).
**Pass:** every rendering is identical across all orders. **Fail:** a difference means some rule reads
a cell outside its edges (§3.4) or the link order is not canonical (§3.3); revisit them before
TYPE-25-02 is planned in detail. **Reported, not gated:** for every SCC of two or more files, the
renderings under reverse URL order and three seeded shuffles of the cell order, and the share of exports
that differ from URL order. A difference there means the answer depends on evaluation order inside the
SCC, which value-carrying atoms allow; it is deterministic, and its size decides whether the lattice
redesign of design §9 is filed.

- **Method as run.** DR-04's linker, run, builder and commit. For each member, every file's export is
  queried from a fresh service in five query orders: URL, reverse URL, and three shuffles
  seeded with `java.util.Random(1)`, `(2)` and `(3)`. Each order is run twice: once fresh, and once after the next member's files,
  copied under `zz_other/`, have been linked. That makes 10 runs per member.
  - Each export's §3.5 digest rendering is hashed and compared with the URL-order fresh run. Reads of
    cells outside the reader's edges are counted on every run.
  - For the reported part, the cell order inside each SCC is set to reverse and to three seeded
    shuffles, with the query order left at URL. Renderings are compared file by file.
  - Output: `out/run2/dr05/`, with `members.jsonl`, `cellorder-files.tsv` and `cellorder-diffs.txt`.
- **Controls.**
  - A fixture with two `---@global` owners, where an injected fault makes R2 take whichever owner it
    reads first. URL order gives `number` and reverse order gives `string`. Without the fault both
    orders give `number|string`. So the comparison can detect an order dependence.
  - The same fault over the corpus changed no file, because Tarjan starts every closure in URL order
    whatever the query order. That control is void on real data, so a second fault was injected: the
    class wants (`c:`, `pc:`) were dropped from §3.4. Digests then differ between query orders in
    kristal (2 files), prism (4) and opensmce (4), and off-edge reads are flagged in 15 members (for
    example, opensmce 10565 and blinkcmp 7954). So the harness detects a rule that reads outside its
    edges.
  - Case 10b's `ga`/`gb` fixture renders differently from URL order under all 4 cell orders, as
    TYPE-25-04's scope expects. The in-SCC comparison can therefore see an order dependence.
- **Results.**

  | Measure | Result |
  |---|---|
  | Members, files, runs per member | 35, 2026, 10 |
  | Files whose rendering differs from URL order, any query order, fresh or prelinked | **0** |
  | Off-edge reads | 0 |
  | Reported: files in SCCs of two or more files | 753 |
  | Reported: of those, files that differ under any cell order | 0 of 753, for each of the 4 cell orders |
  | Reported: any file, including single-file SCCs | 1, under all 4: fallo `lua/fallo/init.lua`. A `Class(Result, args)` atom captures an empty argument value from an early pass (`C:Result<{?generic}{}>`), and the empty value is never revisited |

- **Verdict.** Pass. Every rendering is the same across all query orders. Inside SCCs, no corpus file
  of a multi-file SCC depends on cell order. Order dependence remains possible, as the `ga`/`gb`
  fixture and fallo show. In both, an empty value is captured in a value-carrying atom (`Node(ref,
  env)` or `Class(n, args)`) during an early pass.

### DR-06: the write-through-declared-type rule
Owner TYPE-25-01. Run the DR-02 comparison twice, with rule I7 and with DR-02's unrestricted rule.
Report the change in engine-known coverage, and re-classify a seeded sample of 30 linker-only paths
under I7, with the writes I7 does not attach as `pc:` patches. **Pass:** coverage falls by under 0.5 points, and the four kristal `wave` paths are gone.
**Fail:** rule I7 is revisited before TYPE-25-01 is planned in detail.
- **Method as run.** DR-02's prototype with one switch. Under I7, a write through a `---@param`/`---@type`
  class variable attaches to the class only when the value is a function definition or the receiver is
  the method's `self`; any other such write is counted as a `pc:` patch and not attached. The linker
  reads no `pc:` patch: under R7 one is visible only through a `Field` hole rooted at a typed variable,
  and no compared export path has one. The engine's exports are computed once per member and compared
  with both links. 35 members, libvirt builder, `053c0233` plus the probe. The sample is
  Python's `random.Random(25).sample` of 30 from the sorted linker-only known paths of the I7 run, each
  traced to source. Raw output, sample and probe source:
  `~/.cache/claude-scratch/type-25-01/out/dr06/` and `~/.cache/claude-scratch/type-25-01/prototype/`.
- **Results.**

  | Measure | Result |
  |---|---|
  | Engine-known paths matched, unrestricted | 19897 / 23040 = 86.36% |
  | Engine-known paths matched, I7 | 19895 / 23040 = 86.35% |
  | Change | −0.01 points (2 paths, both blinkcmp) |
  | Typed writes | 613 attached unrestricted. Under I7: 228 attached as function definitions, 47 through `self`, 338 made `pc:` patches |
  | Linker-only known paths | 13207 unrestricted, 11973 under I7 |
  | kristal linker-only paths with a `wave` segment | 1207 unrestricted (1191 under `R.wave`, the rest under roots such as `R.battler.wave`), 0 under I7. DR-02's four sampled `wave` paths are present unrestricted and absent under I7 |
  | Sample of 30 linker-only known paths under I7 | 28 correct (95% Wilson interval 79% to 98%). 2 spurious, neither a typed write: lde's `const expectedDists` read as a global (Gap 2.1), and tntmetrics `Shared:new_class('counter')` read by rule I6 as inheriting `Shared`, whose returned class exposes only the listed methods (`metrics/collectors/counter.lua:4`, `metrics/collectors/shared.lua:25-41`) |
  | Controls | the unrestricted run reproduces DR-02's 19898 / 23042 within two paths at this commit; DR-02's class fixture gives the engine's exports under I7 |

- **Verdict.** Pass: coverage falls by 0.01 points, and the `wave` paths are gone.

### DR-07: edit stability with classes
Owner TYPE-25-04. DR-01's edit-stability figure came from a prototype whose summary held no source
offsets, no declarations and no canonical numbering, so it does not transfer. This DR measures the real
summary of design §3.1. Repeat DR-01's sweep edit and export edit with the real summarizer and class
edges in the graph. Add a third sample: for each corpus member, the last 20 commits touching `.lua` files
in its upstream history, applied as before/after summary pairs. Report, per sample, the share of edits
that change the edited summary's digest and the number of other files whose linked exports change.
**Pass:** at least 99% of sweep edits leave the edited summary's digest unchanged, as DR-01's did.
**Fail:** design §3.1's canonical form is revisited before TYPE-25-04 is planned in detail. The other
samples feed DR-08's edit set and are not gated here.

- **Method as run.** The shipped summarizer, summary index and linker at `45cabada` (TYPE-25-01 to 03), with
  a throwaway probe built on `LuaLinkExportSweepTest`'s pattern (`LuaLinkExportSweepDr07ProbeTest`, not
  committed), on the libvirt builder: 35 members, 2026 files, class edges in the graph. Each edit changes the
  file's document in a write command, commits it, runs `FileBasedIndex.ensureUpToDate`, reads the summary
  through `LuaSummaries.of`, compares `LuaFileSummaryExternalizer.digestOf` against the baseline, and then
  reverts and checks the digest returned (0 of 2962 edits did not).
  - **Sweep edit.** `local _ = 0; ` at the start of the last function body (by start offset) of every file
    that has one: 1692 files.
  - **Export edit.** `<name>.__t23 = 0;` before the last top-level `return <name>` when only whitespace
    follows: 1270 files.
  - **Other files.** Where the digest changed, the member's file graph (the design §3.4 wants, as
    `LuaLinkClosure` builds them) before and after the edit gives the member files that can reach the edited
    file. A fresh session then links and renders (`LuaLinkRendering`) each one's export, which is compared
    with its baseline rendering. Where the digest did not change the linker's input is the same apart from
    `locations`, and nothing is relinked. Only the member's selected files are rendered, not library files.
  - **Control relink.** On a stride sample of about 24 edits per member (581 sweep, 259 export) every other
    member file was relinked instead, and the set of changed files compared with the pruned one.
  - **History sample.** No corpus checkout has history: `test/corpus/<member>` holds files and a
    `.corpus-sha`, with no `.git`. The one upstream clone on this host is `~/Documents/src/lua/lua-language-server`,
    which does not contain the corpus pin (`a58fc7b0` is not an object in it); it is an older revision
    (2024-09). So the third sample is digest-only and not from a corpus member: its last 20 commits touching
    `.lua`, of which 15 modify files (22 before/after pairs), 1 only adds three files and 4 are merges with no
    first-parent diff. Each pair is summarized from its text by `LuaSummarizer`. There are no linked exports for
    it: the trees at those revisions are not a corpus member. Nothing was fetched.
  - Raw output, the edit sets (`<member>-edit-set.jsonl`: file, offset and inserted text, which DR-08 reuses)
    and the probe: `~/.cache/claude-scratch/type-25-dr07/out/full2/` and `probe/`.
- **Controls.**
  - Digest: a comment-only edit and `local _ = 0;` in an exported method's body leave the digest unchanged; a
    change of that method's `return 1` to `return 'x'` moves it.
  - Positive edit: `lib.lua` `{ x = 1 }` to `{ x = 'a' }` changes `dep.lua`'s linked export (`number` to
    `string`) and the revert restores it, so the relink-and-render path can see a change.
  - Pruning: all 840 sampled edits (581 sweep, 259 export) give the same changed files under the full
    relink as under the pruned one.
  - Reproducibility: two complete runs gave identical aggregates in every figure below.
  - Attribution of the digest-changing sweep edits (below), by execution.
- **Results.**

  | Sample | Edits | Digest changed | Digest unchanged | Edits changing at least one other file's linked export | Other files changed (total, most in one edit) |
  |---|---|---|---|---|---|
  | Sweep | 1692 | 6 (0.35%) | 1686 (**99.65%**) | 0 | 0, 0 |
  | Export | 1270 | 1240 (97.64%) | 30 (2.36%) | 71 (5.6%) | 82, 4 |
  | History (luals, not the pin) | 22 pairs, 15 commits | 9 (40.9%); 7 of the 15 commits | 13 | n/a | n/a |

  - **Locations.** 506 of the 1692 sweep edits (29.9%) moved a `locations` offset. Their stored entries differ
    (`Summary.equals` compares locations) while the digest is equal, so the index rewrites them and the digest
    is what cuts the relink off.
  - **Digest-changing sweep edits (6).** blinkcmp `keymap/init.lua` and `lib/window/docs.lua`, lain
    `widget/weather.lua`, prism `levelbuilder.lua` and `systems/senses.lua`, and telescope
    `pickers/layout_strategies.lua`. None is a numbering instability; each edit changed what the program
    means. Probe `Dr07SweepAttributionProbeTest` re-summarized the six files with the insertion varied:

    | Cause | Files | Edit as run | Name `__t23`, same offset | `_`, before the annotation comment |
    |---|---|---|---|---|
    | The block starts after a `---@type` comment, so the inserted `local` takes the annotation | blinkcmp 2, prism 2 | changed | changed | unchanged |
    | The function assigns the global `_` (`weather_now, _, err = …`, `height, _ = …`) and `local _` captures it | lain, telescope | changed | unchanged | changed |

    With a name that cannot collide, placed before the comment, none of the six changes, and so none of the
    1692 would. Placing the edit at the block's end is not a usable control for four of the six (the block
    ends in `return`, or its range runs past the `end`).
  - **Export edits.** 30 leave the digest unchanged (29 in lde, 1 in restyhttp; not investigated). By member, edits that change another file's export: druid 20 of 43, factoryplanner 16 of
    67, opensmce 14 of 123, tntcrud 4 of 70, awesome 3 of 5, blinkcmp 3 of 95, somewm 3 of 51, differ 2 of
    73, tntmetrics 2 of 13; DR-01's summary-level count had most in prism, opensmce and factoryplanner.
  - **Against DR-01.** Sweep 99.65% unchanged (DR-01: 2025 of 2026, 99.95%); export edits 97.6% change the
    digest (DR-01: 92%). DR-01's summary held no declarations or locations.
- **Verdict.** **Pass.** 99.65% of sweep edits leave the digest unchanged against the 99% gate, and the
  six that did not are the edit's own doing, not the canonical form's. design §3.1 stands. Two figures go to
  DR-08: 30% of sweep edits still change the stored entry through `locations`, and 5.6% of export edits reach
  another file's linked export (82 files over 71 edits, at most 4 in one).

### DR-08: incremental relink cost
Owner TYPE-25-04. On DR-07's edits, measure per edit the relink time of design §3.5, whether it rebuilt
the graph, and the rebuild's time; per snapshot build, the `refresh` calls and their time on a cached
read; and the snapshots stored after a version bump made during their own build. Report p50, p99 and the
maximum per member. The edit set includes edits to files inside the largest SCCs of telescope,
gitsigns, blinkcmp and differ (Risk 1.6), with relink time reported by SCC size. **Pass:** relink p99 under 25 ms (inside MAINT-60-06's 100 ms after-edit p99 with
room for the reader's check); graph rebuild p99 under 50 ms and on under 5% of sweep edits; cached-read
`refresh` p99 under 2 ms; no snapshot stored after a mid-build bump. **Fail:** TYPE-25-04 plans the
incremental graph update (design §3.5) and reruns this DR before TYPE-25-05 starts. A fail on the edits
inside Risk 1.6's SCCs instead reopens design §3.4's wants before TYPE-25-05 starts.

- **Pre-measurement: a value-level dependency graph (before DR-08 runs).** Risk 1.6's SCCs of 190 to 233
  files come from `pg:vim` wants and the universal `c:string` want, which are per file. Does the same linker
  have large SCCs when dependence is taken per cell?
  - **Method as run.** The DR-07 run (`45cabada`, libvirt, 35 members, `LuaLinkExportSweepDr07ProbeTest`)
    with temporary instrumentation of the linker: in `LuaSccLinker.pass`, each `compute(cell)` records the
    cells it reads through `LuaLinkCellStore` (`variable`, `hole`, `export`, `patch`, `global`) and the files
    whose tables or class parts it reads structurally. The instrumentation is six small edits in four files and one
    new class, restored byte for byte (`git status` clean) before the commit. Each member was linked in URL order
    by the file-level linker and its reads taken over every pass of every SCC.
  - **Nodes** are all cells of every linked file in the member's closure, library files included: variables,
    exports, globals, hole entries (`Require`, `Global`, `Field`, `Index`, `Call`, `MethodCall`) and patches.
    **Edges:** a cell to each cell it read. SCCs by iterative Tarjan.
  - **V1** is those reads as made. A `Field` read of a patch chain reads only the patches whose key and
    path match exactly (R7), a `Global` read only the owners R2 picks.
  - **V2** adds edges where V1 is narrower than a graph built without reading values: every read of a patch
    cell under key `K` also reads every patch cell under `K` (path-blind, `pg:vim` as a whole), and every
    read of a global cell reads that global's cell in every file of the closure that declares it, library
    and content owners alike.
  - **Touched by an edit to file F:** all of F's cells and the cells that read F's tables or class parts
    structurally, then every cell that reads a touched cell. No early cutoff on an unchanged value. The
    file-level figures beside them are F's SCC size and the files that can reach F in the design §3.4 graph.
  - **Approximations.**
    - Atoms come from the linker, not from a pre-link analysis. A `Field` or `MethodCall` on a table node or
      class, an `Index` with a non-literal key (which reads `indexValue` of the base's table atoms) and a
      `Call` result (the callee's function nodes' returns, generic bindings included) read what the shipped
      evaluator read at the fixpoint. A graph built from summaries alone must over-approximate those atoms,
      so V1 and V2 are lower bounds for such a graph. This is the main caveat, and it is not measured.
    - Patch edges by exact `(key, path)` assume an index keyed by path. The shipped index is keyed by root
      (`pg:vim`); finding the matching patches still reads the summaries of every owner of the key, and
      those reads are not counted as dependencies.
    - Reads that only a different evaluation order would make are absent: V1 is the reads of the order the
      file-level linker used. Cells only grow, so the final atoms contain every earlier one.
    - Lazy readers, such as `LuaLinkRendering`, the checker and `memberNames`, read outside every cell and are
      not edges. A cell that holds `Class(c)` depends on `c`'s members only when it reads one.
    - Touch counts include library files and take all of F's cells as changed.
  - **Controls.**
    - Three files, `g.lua` (`G = {}`), `w1.lua` and `w2.lua`. With `w1`: `G.a = 1; return { y = G.b }` and
      `w2`: `G.b = 2; return { z = G.a }`, the file graph puts `w1` and `w2` in one SCC of 2, and the cell
      graph has no SCC shared between them: `w1`'s read of `G.b` reaches `w2`'s `b` patch only.
    - With `w1`: `G.a = G.b` and `w2`: `G.b = G.a`, the file graph again has `w1` and `w2` in one SCC, and one
      cell SCC spans both (4 cells). The trace therefore sees a real cycle where there is one.
    - The file-level SCC sizes of this run equal DR-04's: 190, 194, 233, 193, 114, 100 and 68.
    - Two complete runs gave identical figures.
    - Against the DR-07 relinks: for the 71 edits that changed another file's export, V1's reach covers
      every changed file in 70. The exception, differ `panel/init.lua`, changed 4 renderings that are not all
      inside a V1 reach of 8 files. The probable cause, not proven: `panel/init.lua` declares
      `---@class differ.Panel`, the edit added a member to it, and other files return `differ.Panel|nil`
      (`init.lua:136`, `git/init.lua:1225`). Rendering expands that class atom from its parts, outside any
      cell, and no cell of theirs read the parts. File-level reach covers all 71.
  - **Results: largest SCC.** The four members of Risk 1.6, and the three others whose largest file SCC
    exceeds 50 files (opensmce, factoryplanner, kong).

    | Member | Cells | Largest file SCC (files; cells) | V1 largest cell SCC (cells; files) | V1 SCCs of 2 or more | V1 SCC sizes 2 / 3-5 / 6-20 / over 20 | V2 largest (cells; files) |
    |---|---|---|---|---|---|---|
    | telescope | 17944 | 190; 17310 | 9; 1 | 196 | 131 / 62 / 3 / 0 | 1818; 13 |
    | gitsigns | 17239 | 194; 16887 | 9; 1 | 133 | 103 / 28 / 2 / 0 | 1799; 9 |
    | blinkcmp | 16826 | 233; 16173 | 15; 1 | 146 | 109 / 33 / 4 / 0 | 1821; 14 |
    | differ | 19554 | 193; 18066 | 9; 1 | 124 | 96 / 26 / 2 / 0 | 1802; 10 |
    | opensmce | 9277 | 114; 7086 | 6; 1 | 41 | 26 / 13 / 2 / 0 | 12; 2 |
    | factoryplanner | 6113 | 100; 4427 | 4; 1 | 24 | 22 / 2 / 0 / 0 | 11; 1 |
    | kong | 12702 | 68; 6221 | 6; 1 | 54 | 42 / 11 / 1 / 0 | 12; 2 |

    - Across all 35 members the largest V1 cell SCC is 15 cells (blinkcmp, in one file; omniinv, over 3
      files), and none has an SCC over 20 cells. Under V2, the four neovim members have one SCC each of 1799 to 1821 cells
      over 9 to 14 files, omniinv has 26 cells over 4 files, and the rest 16 or fewer.
    - The V2 SCC of the neovim members spans eight neovim library files (`man.lua`, `nvim/tutor.lua`,
      `vim/_core/editor.lua`, `vim/_meta.lua`, `vim/_meta/options.gen.lua`, `vim/filetype/detect.lua`,
      `vim/provider.lua`, `vim/treesitter/_headings.lua`) and member files (5 in telescope, 6 in blinkcmp).
      What joins them was not traced beyond V2's definition: path-blind patch reads and all-owner global
      reads.
  - **Results: what an edit touches.** Edits whose digest changed in DR-07 (export edits, and the
    sweep edits that changed it). Counts are cells or files in the closure, library files included.

    | Member | Edits | F's file SCC (p50; max) | Files reaching F, file graph (p50; max) | V1 cells touched (p50; p99; max) | V1 files touched (p50; max) | V2 cells; files (max) |
    |---|---|---|---|---|---|---|
    | telescope | 46 | 190; 190 | 220; 220 | 64; 793; 793 | 4; 33 | 4994; 109 |
    | gitsigns | 54 | 194; 194 | 202; 202 | 61; 312; 452 | 3; 27 | 4855; 114 |
    | blinkcmp | 97 | 233; 233 | 263; 263 | 29; 168; 180 | 2; 24 | 4504; 124 |
    | differ | 73 | 193; 193 | 220; 220 | 63; 453; 743 | 3; 22 | 4849; 102 |
    | opensmce | 123 | 114; 114 | 127; 131 | 66; 309; 657 | 4; 50 | 657; 50 |
    | factoryplanner | 67 | 100; 100 | 128; 128 | 13; 299; 412 | 2; 29 | 427; 30 |
    | kong | 103 | 1; 68 | 2; 152 | 54; 281; 392 | 2; 6 | 392; 12 |

    - The 1686 sweep edits whose digest did not change touch nothing at either level, by design §3.5's
      digest cutoff. Over every file of these seven members, whatever the edit, the V1 touch reaches 1209
      cells in 58 files at most (factoryplanner).
    - Value-level touch is not small in files everywhere: for opensmce, an edit inside the largest file SCC
      touches 47 files at the median (76 cells), because its cells chain through `require`d exports. In the
      four neovim members the median is 2 to 4 files and 27 to 80 cells.
  - **Reading.** Taken per cell, with the evaluator's own atoms, none of the seven members has an SCC over
    15 cells, against 68 to 233 files; and a digest-changing edit touches at most 793 cells and 50 files
    (opensmce), where the file-level relink is the SCC of 100 to 233 files plus everything that reaches it.
    Under V2 the neovim members keep one SCC of about 1800 cells over 9 to 14 files, 9% to 11% of their cells. Not measured here: a graph
    built before linking, which must over-approximate atoms; link or relink time by cell SCC; and early
    cutoff. DR-08 itself is not run, and design §3.4 is unchanged.

  - **DR-08 results** (the same edits, linker and builder, two strategies, measured below).

- **Method as run (DR-08 proper).** The shipped linker at `e1fb1726` (TYPE-25-01 to 03) on the libvirt builder
  (nothing else on the VM: `ps` showed only this session's Gradle daemons), 35 members, 2962 edits: DR-07's edit
  sets regenerated by the same generator (sweep `local _ = 0; ` at the last function body, 1692; export
  `<name>.__t23 = 0;` before the last top-level `return <name>`, 1270). A throwaway probe, not committed and
  restored byte for byte (six hook edits in the linker files, one new main class, three test files; `git status`
  clean before this commit). Each member is linked once to a baseline; then per edit the document is changed,
  both strategies run against a clone of the baseline state taken outside the timed region, a from-scratch link
  of the edited project is made for the control, and the edit is reverted (the summary digest returned each
  time, 0 of 2962 not).
  - **Warm-up.** Per member, the first 20 export edits and 5 sweep edits run untimed through both strategies,
    in a JVM already warm from the members before. Times are `System.nanoTime` per edit, one run per edit.
  - **(A) File-level, design §3.5.** Fresh `LuaLinkFiles`. Summary digest unchanged: stop. Otherwise rebuild
    the graph if the owned or wanted key sets differ (index owners and R1 module resolution for every file, then
    Tarjan), relink the edited file's SCC with `LuaSccLinker` from scratch, then relink downstream SCCs only
    while a key digest of an export (Module, Declaration, Global, Class, Patch) changed. The total includes the
    key digests and the eager downstream propagation. `A first` is the time at which the edited file's SCC is
    done, which is what an edit pays before it can read its own file.
  - **(B) Cell-level, recorded reads.** Hooks record, per cell evaluation, the cells read and the summary
    entries read (the file's struct, a class's parts, an alias, a global's declarations, patches under a key,
    owners of a key, a module name). Rank is by Tarjan over the baseline read graph; new cells rank last.
    - **Initial dirty set.** Cells of the edited file whose definition changed, and readers of changed summary
      entries (struct, class, alias, global decl, patches, owners), marked RESET. Removed cells notify their
      readers with RESET.
    - **Worklist.** A priority queue by rank; each evaluation re-records its reads. An unchanged value notifies
      nobody (cutoff).
    - **Soundness rule.** Every cell carries a sticky dirty state, GROW or RESET. A cell starts from its old
      value only when every input that changed since only grew: if a re-evaluated value is a superset of the old
      one its readers are marked GROW and restart from their own old value (sound for a monotone union
      fixpoint); if not a superset (it shrank or changed kind) its readers are marked RESET and restart from
      empty, as is the cell itself when a summary term it read changed. RESET wins over GROW. Each cell is
      capped at 64 evaluations (none hit it).
  - **Control (every edit).** A shipped from-scratch `LuaLinkSession` link of the edited project, compared with
    A and with B cell by cell and export by export. On every edit with a mismatch, and on a hash sample of
    others (160 edits), B was also solved from empty over the edited project and compared with both.
  - Raw output (`<member>-edits.jsonl`, `-edit-set.jsonl`, `-base.json`, `agg.txt`) and the probe:
    `~/.cache/claude-scratch/type-25-dr08/out/run1`, `out/run2` and `probe/`.
- **Controls.**
  - Negative: a body edit is a digest no-op for both strategies, and neither relinks.
  - Positive: `lib.lua` `local M = 1` to `local M = 'a'` changes `dep.lua`'s linked export (`number` to
    `string`); A relinks 2 SCCs and B re-evaluates 5 cells, 5 changed; both equal the scratch link. (A first
    fixture, `{ x = 1 }` to `{ x = 'a' }`, was not a valid positive: the table's rendering does not show field
    types, so the export did not change; it was replaced, not tuned to pass.)
  - Baseline (no edit): A's and B's baseline link equal the scratch link in all 35 members. In somewm B solved
    from empty differs from the shipped link in one cell (`init.lua` HOLE 7): the join "known absorbs Unknown"
    is order dependent, so a different evaluation order can give a different interior cell.
  - Reproducibility: two complete runs (41 and 43 minutes). Counts, mismatches and rebuilds are identical;
    timings agree within the noise shown in the tables (the p99 of A over large SCCs moved between 2.1 and 2.7 s).
- **Results: relink time per edit, ms.** Run 1; run 2 in the right column where it differs.

  | Edits | n | A total p50 / p99 / max | A first p50 / p99 / max | B p50 / p99 / max | Run 2: A total p99 / max; B p99 / max |
  |---|---|---|---|---|---|
  | All | 2962 | 0.18 / 1773 / 2673 | 0.00 / 1751 / 2651 | 0.11 / 6.4 / 30.0 | 1756 / 2563; 6.7 / 15.1 |
  | Digest changed | 1246 | 29.9 / 2281 / 2673 | 19.2 / 2263 / 2651 | 0.60 / 8.6 / 30.0 | 2102 / 2563; 8.2 / 15.1 |
  | Sweep | 1692 | 0.10 / 0.61 / 2572 | 0.00 / 0.00 / 2554 | 0.05 / 0.56 / 9.4 | 0.68 / 1615; 0.50 / 7.1 |
  | Export | 1270 | 28.8 / 2192 / 2673 | 18.7 / 2174 / 2651 | 0.59 / 8.0 / 30.0 | 1990 / 2563; 8.0 / 15.1 |

  - The 1716 digest-unchanged edits cost 1.3 ms at most under either strategy (the digest comparison). The
    six digest-changing sweep edits are the same six as DR-07: A first 15 to 2554 ms (run 1), B 0.3 to 9.4 ms.
  - Under 25 ms: A first on 698 of 1246 digest-changed edits (A total on 562), B on 1245 (run 2: 694, 574,
    1246). None of the 377 digest-changed edits inside a 50-file-or-larger SCC finish under 25 ms under A.
  - Per member, digest-changed edits, A first p99 / B p99 (run 1): the members with no SCC over 114 files have A
    first p99 of 14 to 263 ms (druid 144, factoryplanner 160, kong 235, opensmce 263); B p99 is at most 13.1 ms
    in every member except rampant (30.0, from a single edit).
- **Results: by SCC size, digest-changed edits, ms.** `File SCC` is the edited file's SCC in the design §3.4
  graph. Largest = the member's largest SCC (190, 194, 233, 193 files).

  | Member | File SCC | n | A total p50 / p99 / max | A first p50 / p99 / max | B p50 / p99 / max |
  |---|---|---|---|---|---|
  | telescope | 1 | 11 | 18.2 / 19.2 / 19.2 | 16.6 / 19.2 / 19.2 | 3.3 / 4.4 / 4.4 |
  | telescope | 190 | 35 | 1490 / 2572 / 2572 | 1477 / 2554 / 2554 | 2.3 / 11.3 / 11.3 |
  | gitsigns | 1 | 8 | 22.2 / 27.6 / 27.6 | 22.2 / 27.6 / 27.6 | 4.7 / 7.9 / 7.9 |
  | gitsigns | 194 | 46 | 1473 / 2673 / 2673 | 1458 / 2651 / 2651 | 3.9 / 9.3 / 9.3 |
  | blinkcmp | 1 | 23 | 19.4 / 103.9 / 103.9 | 17.2 / 103.9 / 103.9 | 0.5 / 5.6 / 5.6 |
  | blinkcmp | 2 to 49 | 5 | 37.1 / 42.0 / 42.0 | 37.0 / 41.9 / 41.9 | 1.8 / 6.6 / 6.6 |
  | blinkcmp | 233 | 69 | 1542 / 2545 / 2606 | 1516 / 2515 / 2561 | 1.1 / 8.7 / 19.4 |
  | differ | 1 | 25 | 20.4 / 55.5 / 55.5 | 13.5 / 30.0 / 30.0 | 0.6 / 14.2 / 14.2 |
  | differ | 2 to 49 | 2 | 31.5 / 38.0 / 38.0 | 27.6 / 33.7 / 33.7 | 5.2 / 6.9 / 6.9 |
  | differ | 193 | 46 | 1404 / 2024 / 2024 | 1365 / 1951 / 1951 | 1.7 / 13.1 / 13.1 |

  - For comparison, one from-scratch link of the whole member took 1.84 s (telescope), 1.59 s (gitsigns),
    1.72 s (blinkcmp) and 1.53 s (differ). A's relink of an edit in the largest SCC costs 80% to 100% of it.
  - Run 2 for the largest SCCs: A total p50 / p99 1529 / 2106 (telescope), 1472 / 2480 (gitsigns), 1562 / 2527
    (blinkcmp), 1464 / 2563 (differ); B p99 12.5, 9.2, 8.9, 10.3.
- **Results: graph rebuild (A).** The change rule (owned or wanted key sets differ) fired on 25 of 2962 edits
  (0.84%): 3 of 1692 sweep edits (0.18%), 22 of 1270 export edits (1.73%); by member blinkcmp 17, prism 2,
  lde 2, gitsigns, telescope, somewm and luals 1 each. Rebuild time over those 25, run 1: p50 65, p99 and max
  114 ms (run 2: 70, 86); module resolution p50 45 / max 106, owners p50 17 / max 35, Tarjan p50 0.8 / max 8.3.
  B has no graph to rebuild: its owner and module reads are recorded entries, and an edit that changes one
  marks the readers RESET. No file is added or removed in this edit set.
- **Results: what an edit touches.** Digest-changed edits, p50 / p99 / max.

  | | Cells | Files | SCCs |
  |---|---|---|---|
  | A (cells relinked, files relinked, SCCs relinked) | 501 / 19554 / 19554 | 5 / 263 / 263 | 3 / 74 / 76 |
  | B (cell evaluations, files with a changed cell) | 21 / 277 / 586 | 1 / 48 / 73 | not applicable |

- **Results: correctness control.**

  | | Edits | Cell mismatches vs the shipped scratch link | Export mismatches | Edits with a mismatch |
  |---|---|---|---|---|
  | A | 2962 | 0 | 0 | 0 |
  | B | 2962 | 27 (run 2: 26) | **0** | 8 (all export edits, 0.63% of them) |

  - B's exports equal a from-scratch link on all 2962 edits. Its interior cells do not on 8 export edits
    (blinkcmp 2, differ 2, kong 1, somewm 1, gitsigns 1, fallo 1): 2 to 7 VAR and HOLE cells each (in
    `init.lua`, `docs.lua`, `files.lua`, `compat.lua` and `manager.lua`; whether in the edited file was not
    recorded). 8 edits in both runs, 27 cells in run 1 and 26 in run 2.
  - Attribution. On those 8, B solved from empty over the edited project equals the shipped link (0 mismatches),
    and the incremental B differs from that solve by the same cells. So the divergence is B's incremental
    restart, not the join's order dependence (that one is the single baseline cell in somewm). Across 160
    edits where B was also solved from empty, 13 incremental results differ from it (31 cells in run 2, 32 in
    run 1), 5 differ from the shipped link. Not traced further: which GROW or RESET decision keeps the stale
    value.
- **Not measured.**
  - Cached-read `refresh` cost and the snapshots stored after a mid-build version bump: both need TYPE-25-04's
    publication and snapshot machinery, which does not exist. They are left to TYPE-25-04's tests, with the bars
    above (refresh p99 under 2 ms; no snapshot stored after a mid-build bump).
  - Real-history edits, multi-file edits and edits that add or remove a file; one edit per file at one place.
  - The cost of recording reads in a production linker: the probe records with hash sets and its baseline link
    is 1.0 to 1.7 times the scratch link (telescope 2.28 s against 1.84 s, differ 2.51 s against 1.53 s), which
    is the upper bound of the recording overhead here. B's per-edit times include re-recording on each
    evaluation but not the baseline.
  - Memory of the recorded read sets (B keeps them for every cell: 17k to 20k cells in the four large members).
- **Caveats.** Timings are one run per edit, warm after the stated warm-up; the builder's `nanoTime` noise is a
  few tenths of a millisecond, and the two runs differ by up to 25% at A's p99 on the large SCCs. B's p99 gate
  of 25 ms holds against a maximum of 30.0 ms (one rampant edit, run 1; run 2's maximum is 15.1 ms). Struct
  reads are recorded per file, not per entry, so B re-evaluates readers of a file's struct on any change of that
  summary: finer recording can only lower B. A's figure uses the shipped `LuaSccLinker`; the key digests it
  computes are in A's total and not separable here.
- **Verdict.**
  - **(A) File-level: fail.** Relink p99 is 2.1 to 2.3 s over digest-changed edits and 1.8 s over all edits,
    against 25 ms; no edit inside a large SCC finishes under 25 ms (p50 about 1.5 s, close to a full link of the
    member); the p50 of every digest-changed edit is already 30 ms. Graph rebuild p99 is 86 to 114 ms against
    50 ms (25 events, so p99 is the maximum); its share, 0.18% of sweep edits and 0.84% of all, passes the 5%.
    By this DR's fail clause the edits inside Risk 1.6's SCCs fail, which reopens design §3.4's wants before
    TYPE-25-05 starts, unless the relink is made cell-level.
  - **(B) Cell-level: time passes, correctness is not yet established.** Relink p99 8.2 to 8.6 ms over
    digest-changed edits (6.4 to 6.7 ms over all), maximum 30.0 ms in one run and 15.1 ms in the other; inside
    the four largest SCCs p99 8.7 to 13.1 ms. No graph rebuild. The exports control passes (0 of 2962
    mismatches), but 8 export edits leave interior cells that differ from the from-scratch link, so the
    soundness rule stated above is incomplete. B counts as the way forward only once those 8 are explained
    and the cell control reads 0.
  - Design change implied, not made here: TYPE-25-04 plans a cell-level incremental relink with recorded reads
    (design §3.5), and a rerun of this control with the 8 edits fixed, before TYPE-25-05 starts. design.md is
    unchanged.

- **DR-08 follow-up: why B's interior cells differed, and the rule that closes it.** Probe-only; design.md is
  unchanged. The 8 edits were traced cell by cell (per-cell GROW/RESET log, recorded reads, and a support
  check: is a stale atom in `compute` of B's inputs, and in `compute` of the from-scratch inputs).
  - **Causes.** Candidate (b), a removed read not marked RESET, was not seen.

    | Class | Mechanism | Edits |
    |---|---|---|
    | (a) self-support in a cycle | The edit makes a cell read a cell that reads it back, a cycle the baseline graph does not have. The RESET cell evaluates first, reads its partner's stale value, regains the stale atoms, and the partner re-derives them from it. The stale atoms are in `compute(B inputs)` and not in `compute(scratch inputs)` | kong `compat/init.lua`, blinkcmp `accept/init.lua` |
    | (d) non-monotone generic instantiation | A call atom embeds the union of its argument types, so a grown argument replaces an atom instead of adding one. The "grew, so GROW" test (superset by atom key) is unsound, and `old ∪ compute` keeps the replaced atom. No cycle is needed | fallo `init.lua`, blinkcmp `docs.lua` |
    | (c) history artifact in the shipped link | The shipped scratch value holds an atom that `compute` of its own final inputs does not produce, because `LuaSccLinker` unions across passes and keeps atoms derived transiently in an earlier pass. B's RESET derives the cleaner value | somewm `manager.lua`, differ `rev.lua` and `files.lua`, gitsigns `compat.lua`, fallo HOLE:114 |

    A cell-level engine cannot reproduce the shipped linker's pass history, so (c) is not a defect in B. Join
    order dependence shows only at the baseline (one somewm cell), as before.
  - **Fixed rule.** (1) GROW is used only inside a wiped group; every notification from outside a group is
    RESET (removes (d)). (2) When a cell is RESET, its baseline SCC (recorded-read graph) is wiped to empty
    and re-derived together. (3) After a cell's reads are recorded, a new read edge to a cell of equal or
    later rank is a back edge: the cycle it closes (forward set from the new reads that can reach the cell
    through the readers) is wiped the same way, and the evaluation is abandoned and requeued (removes (a);
    the baseline-SCC wipe alone does not, because the cycle is new). Wiped sets that share a cell merge into
    one group; without the merge, telescope `linked_list.lua@5105` wiped and re-derived the same 6 cells until
    the 64-evaluation cap.
  - **Rerun, all 2962 edits** (one run; the earlier run-to-run spread was 25% at the large SCCs):

    | | Original B | Fixed B |
    |---|---|---|
    | Digest-changed relink p50 / p99 / max (ms) | 0.66 / 8.39 / 15.8 | 0.62 / 8.32 / 23.3 |
    | Evaluations p50 / p99 / max | 21 / 277 / 588 | 22 / 307 / 588 |
    | Wipes p50 / p99 / max | n/a | 0 / 11 / 51 |
    | Cells wiped p50 / p99 / max | n/a | 0 / 17 / 84 |
    | Export mismatches | 0 | 0 |
    | Edits capped at 64 evaluations | 0 | 0 |
    | Raw cell mismatches vs scratch (edits) | 28 (8) | 16 (6) |
    | Sound cell mismatches (edits) | 15 (4) | **3 (1)** |

    p99 is unchanged on all digest-changed edits. Inside the largest SCCs the fixed rule costs more at the
    top: telescope p99 8.99 to 23.0 ms, gitsigns 9.99 to 23.3 ms (n = 35 and 46, so p99 is the maximum), while
    blinkcmp falls 8.64 to 7.55 and differ rises 10.07 to 13.12. The 25 ms gate holds with 1.7 ms to spare at
    the maximum, so the margin is thin and the wipe cost on the largest SCCs needs a second run.
  - **What the control reads.** "Raw" is B against the shipped scratch link. It cannot reach 0 because of
    class (c). "Sound" counts a raw-mismatching cell only if B has an atom scratch lacks, or a missing
    scratch atom is still produced by `compute` over scratch inputs with the mismatching cells replaced by
    B's. An atom whose support runs through a mismatching input is explained, and an atom with no support
    is (c). Sound is 0 on 5 of the 6 raw-mismatch edits and on all kong and blinkcmp edits. **One edit is
    not closed:** fallo `init.lua@15847`, 4 raw cells and 3 sound (HOLE:28, 114, 219 listed; 8 raw cells
    before). A 10-edit trace run of the same edit gave 1 raw and 0 sound, so the result differs between
    the sweep and the trace; the cause is not found (iteration order of a hash set is the first suspect).
    The "cell control reads 0" requirement is therefore **not met** under the sound definition, by 3 cells
    on 1 of 2962 edits, and it cannot be met under the raw definition.
  - **Journal (provenance) alternative, estimated from cell and atom counts, not built.** Over the 35
    members: 201,950 cells, 245,954 atoms, 176,953 read edges, 220,173 derivations (an atom counted once
    per read target that contributes it), 5,214 cells in cycles (largest cycle 15 cells). B's recorded reads
    are about 16 bytes per edge (2.8 MB). A per-atom justification journal is about 12 bytes per atom
    (3.0 MB); a full counting journal about 12 bytes per derivation (2.6 MB). Memory is not the cost.
    - A plain reference count is unsound in a cycle (it is the self-support problem (a) again). The journal
      needs a well-founded justification (a height or derivation order, as in JTMS or DRed), and it can
      then retract exactly the atoms that lose support, with no SCC-wide reset.
    - The evaluator builds atoms through field, index and call-site instantiation, so an atom has no 1:1
      contributor. The evaluator would have to emit derivations: this is the real cost, not bytes.
    - The benefit is small here: cycles are tiny (5,214 of 201,950 cells), and the fixed rule's wipes are
      p99 17 cells. A journal mainly removes the thin top of the largest-SCC edits. It would not fix (c),
      since replaying a recorded order does not reproduce the shipped link's pass history either, unless
      the shipped linker's passes are also recorded.
  - **Not measured.** A second run of the fixed rule's timings; a rerun of fallo to find the sweep versus
    trace difference; the effect of a wipe cap on a larger SCC than 15 cells (none exists in the corpus).

### DR-09: unions and patches against the engine
Owner TYPE-25-02. Count export paths where a rule of design §3.3 (global owners, inherited members,
instance with `__call`, class names from a base, patches seen only through their root, and, reported
apart, `function Foo:bar()` in a file with no `---@class Foo` tag) gives a different value
from the engine's first-wins, by rule. Classify a seeded sample of 20 per rule (all if fewer) as in
design §4.2. **Pass:** under 0.5% of engine-known paths differ, or the sampled differences are no more
often `linked-wrong` than `engine-wrong`. **Fail:** the failing rule's union is revisited in design §3.3
before TYPE-25-02 is planned in detail.

- **Method as run.** DR-04's linker, run, builder and commit. Each rule is linked twice:
  - As designed, with the union, or for R7 root-only patches.
  - With one counterfactual switch: first-wins for global owners (R2), for members over parts and bases
    (R3), for the instance against `__call` (R4) and for `names(t)`. For R7, patches are applied at
    every target, and `function Foo:bar()` patches of untagged `Foo` are counted separately.
  - The union is used when another rule is switched.
  - A path counts for a rule when the two links give different kinds and the engine's kind at that path
    is known. The share is taken against the engine-known paths of DR-04, 23042.
  - The sample is `random.Random(25).sample` of 20 from each rule's sorted engine-known differing
    paths. Each sample was traced to source with `testT01` to `testT06`, which print the summary entries
    and the linked values of a path, and classified as in design §4.2.
  - Output: `out/run1/dr09/`, with `differences.tsv`, `sample-<rule>.tsv` and `trace.txt`.
    `differences.tsv` is byte-identical between `run1` and `run2`.
- **Control.** DR-02's `square.lua` (DR-04's controls). The union changes `R.id` and `R.name` to `?`,
  and first-wins restores the engine's answer on all 9 paths. So the counterfactual switch is live and
  is measured at the right paths.
- **Results.**

  | Rule | Paths that differ | Engine-known | Share of 23042 | Union = engine | First-wins = engine |
  |---|---|---|---|---|---|
  | Global owners (R2) | 0 | 0 | 0% | — | — |
  | Members over parts and bases (R3) | 4347 | 3216 | **13.96%** | 2 | 3210 |
  | Instance and `__call` (R4) | 472 | 21 | 0.09% | 0 | 3 |
  | Class names from a base | 0 | 0 | 0% | — | — |
  | Patches only through their root (R7) | 1953 | 42 | 0.18% | 15 | 1 |
  | `function Foo:bar()` with no `---@class Foo` (reported apart) | 0 | 0 | 0% | — | — |

  | Rule | Sample | linked-wrong | engine-wrong | both-wrong | equivalent |
  |---|---|---|---|---|---|
  | R3 | 20 of 3216 | **20** | 0 | 0 | 0 |
  | R4 | 20 of 21 | 3 | 0 | 17 | 0 |
  | R7 | 20 of 42 | 1 | 1 | 12 | 6 |

  - **R3.** All 3216 paths are in prism (2624), kristal (548), gitsigns (35) and blinkcmp (9). In
    every sampled case the linked value is `?`, and the engine and first-wins give the inherited
    member's kind. The class has its tag's declared base, plus a second base that resolves to Unknown,
    and R3's union adds that Unknown to every inherited member.
    - In kristal, the second base is `Class(Item)` with a global `Item` that is assigned only in
      `main.lua:148` and `:160`, outside the member's roots (`healitem.lua:4`, `battlecutscene.lua:4`).
    - In prism, it is `prism.X:extend(...)` where `prism.Object = prism.require "core.object"`
      (`engine/init.lua:29`), and `prism.require` returns a dynamic `require(table.concat(...))`
      (`engine/init.lua:5-7`; `btnode.lua:2`, `collider.lua:4`, `color.lua:4`).
    - DR-04's control is the same mechanism with an opaque base: `setmetatable`'s `table` return.
  - **R4.** All 21 are in opensmce. `Class` comes from `com/class.lua`, outside the root `src`, so
    `__call` is Unknown and the union gives `?` in place of the instance's field.
    - 17 are both-wrong. The engine gives `nil` where the source assigns an instance, for example
      `GameBase.lua:22` and `:54`.
    - 3 are linked-wrong: `Profile.lua` `R.session`, and `maxOffset` in `SphereChain.lua:202` and
      `:266` and through `SphereGroup.lua`.
  - **R7.**
    - druid: 11 are `R.druid._input_filter`, absent from the linked export and `nil` in the engine,
      where `get_input_filter` writes a table (`druid_instance.lua:517`); both-wrong. The 12th,
      `settings.lua` `R.default_style`, is `nil` in both, while `druid.lua:22` and `:53` write a table;
      both-wrong.
    - gitsigns: 4 `config` booleans, where the all-targets switch adds a guarded `nil`
      (`actions.lua:207-211`); equivalent.
    - blinkcmp: 2 `R.items` equal the engine; equivalent. `list.lua` `R.context` is linked as the
      declared `blink.cmp.Context|nil` (`list.lua:8`) while the engine gives `nil`; engine-wrong.
      `trigger/init.lua` `R.current_context_id` is absent from the linked export, while the engine
      gives `number` (`:40`, `:247`); linked-wrong.
- **Verdict.** **Fail on R3.** 13.96% of engine-known paths differ, against 0.5%, and the sample is 20
  linked-wrong to 0 engine-wrong. R4 (0.09%) and R7 (0.18%) pass on share, and R2, class names from a
  base, and untagged method patches change nothing. **Fail action:** R3's union over parts and bases
  is revisited in design §3.3 before TYPE-25-02 is planned in detail. R4's instance `∪ __call` has the
  same form: an Unknown arm poisons a determined answer. It passes here only because one member uses it.
- **Round 2: method as run.** The fail action was taken: design §3.3 now joins R2's owners, R3's parts
  and bases and R4's instance and `__call` so that a known value absorbs an all-`Unknown` contribution
  ("Joining contributors"). The prototype implements that join (`joinContributors` in
  `prototype/Type25LinkProto.kt`; round 1's source is kept as `*.round1.kt`). Everything else is as in
  round 1: the same counterfactuals, criteria, seed 25 and sample size 20, the same 35 members on the
  libvirt builder at `ff414599` plus the probe. Command: `builder-run libvirt "test --rerun
  --no-build-cache --tests net.internetisalie.lunar.corpus.Type25LinkProbeTest.testM* --tests
  ...testT07*"`. The samples where the linked value differs from the engine's were traced with `testT03`.
  Output: `out/round2/` (`dr09/differences.tsv`, `sample-<rule>.tsv`, `trace.txt`, `agg.txt`).
- **Round 2: controls.**
  - DR-02's class fixture now matches the engine on every path of all four files, `square.lua`'s
    `R.id` and `R.name` included, with no off-edge reads.
  - The same fixture under round 1's plain union still differs on exactly `R.id` and `R.name`, so the
    change is what moved them.
  - In the summary-gap repro, a plain `@field` reaches the linked export (`pkg.lua` `R.g = number`), so
    a missing one there is a summary gap, not a harness blind spot.
- **Round 2: results.**

  | Rule | Paths that differ | Engine-known | Share of 23040 | Design = engine | First-wins = engine |
  |---|---|---|---|---|---|
  | Global owners (R2) | 0 | 0 | 0% | — | — |
  | Members over parts and bases (R3) | 216 | 16 | **0.07%** | 7 | 5 |
  | Instance and `__call` (R4) | 0 | 0 | 0% | — | — |
  | Class names from a base | 0 | 0 | 0% | — | — |
  | Patches only through their root (R7) | 1951 | 38 | 0.17% | 12 | 1 |
  | `function Foo:bar()` with no `---@class Foo` (reported apart) | 0 | 0 | 0% | — | — |

  | Rule | Sample | linked-wrong | engine-wrong | both-wrong | equivalent |
  |---|---|---|---|---|---|
  | R3 | 16 of 16 | 1 | 7 | 0 | 8 |
  | R7 | 20 of 38 | 1 | 2 | 12 | 5 |

  - **R3.** All 16 are in blinkcmp (15) and prism (1).
    - 7 equivalent: the linked value is the engine's, and first-wins gives `?`.
    - 1 more equivalent: mini_snippets `R.items_cache` is `table<string, …>` and a table node in the
      link (rendered `class:table|table`), and `table` in the engine.
    - 7 engine-wrong. Where a class part declares `@field x? T` and another part writes `nil`, the join
      gives `T|nil` and the engine `nil`: `lib/window/init.lua` `R.buf`, `R.id`, `R.get_buf()`,
      `R.get_win()` (`@field id? integer`, `:24-25`), `sources/lib/provider/init.lua` `R.list` (`:7`),
      `sources/lib/queue.lua` `R.queued_request_context` (`:7`). `trigger/context.lua`
      `R.get_bounds()` is the declared `blink.cmp.ContextBounds` (`:35`) where the engine gives `table`.
    - 1 linked-wrong: `sources/lib/provider/list.lua` `R.items` is `?`, where the engine and first-wins
      give `table`. One class part writes `items = opts.async_initial_items` (`:30`), an
      `Unknown("parameter")`, and the same part also writes `{}` (`:42`, `:75`). The contribution holds
      known atoms, so under the revised rule its own `Unknown` is kept. This is the revised rule's
      fourth clause, not an Unknown base, and it is the only such case in the sample.
  - **R4.** The 21 opensmce paths of round 1 now match first-wins: `__call`'s Unknown is absorbed by
    the instance.
  - **R7.** As in round 1, except for the draw:
    - 12 both-wrong: 11 druid `R.druid._input_filter` paths (`@field package`, Gap 2.8) and druid
      `R.default_style`.
    - 5 equivalent: gitsigns `numhl` and `show_deleted`; blinkcmp `list.lua` `R.items` and
      `R.is_explicitly_selected`, and `menu/init.lua` `R.renderer`, where the linked value is the
      engine's.
    - 2 engine-wrong: `list.lua` `R.context` (`@field context?`, `:8`), and `sources/lib/init.lua`
      `R.current_signature_help` (`@field current_signature_help?`, `:7`), both linked as the declared
      class or `nil` where the engine gives `nil`.
    - 1 linked-wrong: `trigger/init.lua` `R.current_context_id`, absent because that class's `@field`s
      are never read (Gap 2.8, the plain `--` line).
  - **Early-pass `Unknown`.** The revised join is applied per evaluation, and a cell still joins by plain
    union (design §3.3). No sampled difference traces to an `Unknown` kept from an earlier pass.
- **Round 2: verdict.** **Pass.** 0.07% of engine-known paths differ under R3 and 0.17% under R7,
  against 0.5%. Every other rule changes none. In the samples, R3 has 1 linked-wrong against 7
  engine-wrong, and R7 has 1 against 2. One sampled case, provider/list `R.items`, shows the revised
  rule giving `?` where the source determines a table. It comes from keeping a known contribution's
  own `Unknown`, which the revised §3.3 states. It is recorded here and not changed.

### DR-10: summary index time and size
Owner TYPE-25-01. Index the corpus and every provisioned definition library with the summarizer.
Report total index time, time per file (p50, p99, max), serialized bytes per file (p50, p99, max), the
largest file, and the size of the `#` key's value container and its lookup time. **Pass:** total index time under 25% of the corpus's parse time; p99 under 10 ms per file;
no entry over 1 MB. The total is set against DR-02's prototype, whose index took about 13% of DR-01's parse
time with fewer rules; 25% allows for I7 to I13 and canonical form while keeping the index a minor
share of indexing. The per-file bound keeps re-indexing an edited file well inside MAINT-60-06's 100 ms
after-edit target. **Fail:** design §3.1 and §3.2 are revisited (the rule or root that costs most)
before TYPE-25-01 is planned in detail.
- **Method as run (round 1).** A throwaway summarizer: DR-02's walk extended to rules I1 to I13, with a
  `LuaCatsType` PSI reader for I8 and I9, the canonical form of §3.1 (roots in §3.1 order, first-visit
  renumbering) and its serialization (tag bytes, `DataInputOutputUtil.writeINT`, `IOUtil.writeUTF`,
  sorted maps, digested part then `locations`), with a SHA-256 digest. It was registered as a
  `FileBasedIndexExtension` with the §3.4 keys for the container and lookup figures. Per file, the
  probe builds a non-physical PSI from the text, times a full tree walk as parse (as DR-02's parse figure
  did, lazy LuaCATS comments included), then times summarize plus serialization, twice; the second pass
  is reported. Files: the 2026 corpus files and 422 library files (the definition libraries each member
  provisions and the bundled stdlib stubs, each timed once). 35 members, libvirt builder, `053c0233`
  plus the probe, three runs. Deviations from the design: the walk keeps DR-02's structure and depth
  caps; the I5 class-head set and the I13 enumeration are separate full-tree passes; the index value is
  the raw entry bytes, so `getFileData` does no object decode (a full decode is timed separately); and a
  summary whose serialized form would exceed 2,000,000 terms is not written, its term count is recorded.
  Raw output, aggregation and probe source: `~/.cache/claude-scratch/type-25-01/out/dr10/` (run 3; runs
  1 and 2 beside it) and `~/.cache/claude-scratch/type-25-01/prototype/`.
- **Results, round 1** (run 3).

  | Measure | Result |
  |---|---|
  | Parse, all files | 21224 ms |
  | Index, all files | 4920 ms = **23.2%** of parse (runs 2 and 3: 22.5%, 23.2%) |
  | Index per file | p50 0.88 ms, **p99 17.2 ms** (runs 1 to 3: 14.7 to 17.2 ms), max 53.6 ms (neovim `vim/_meta/options.gen.lua`, 8449 lines). 67 files take over 10 ms; their median is 1455 lines |
  | Index time by part | main walk (I1 to I12) 38%; I13 declaration enumeration 28%; I5 class-head pre-scan 22%; bare tags and aliases 4%; canonical form and serialization 7% |
  | Bytes per entry | p50 960, p99 19319, max **1,884,485** (luals `script/vm/variable.lua`, 412 lines) |
  | Entries not written | 6 luals files (`script/vm/compiler.lua`, `global.lua`, `infer.lua`, `operator.lua`, `ref.lua`, `tracer.lua`), whose serialized form has 1.6e9 to 2.3e18 terms over 162 to 946 distinct ones |
  | `#` container, per member project | largest 1.93 MB (luals, 26 entries); most entries 419 (kong, 0.55 MB). `getValues("#")` median of five ≤ 2.0 ms; decoding every entry ≤ 57 ms |
  | `getFileData(...)["#"]` | p50 13 µs and p99 51 µs at the median member; worst member p99 1.9 ms (luals) |
  | Controls | `return o:m1():…:mN()` serializes 96, 3072, 98304, 3.1e6 and 1.0e8 terms for N = 5, 10, 15, 20, 25, over 12 to 52 distinct terms. `local _ = 0;` in an unexported function's body leaves the digest unchanged while the entry bytes differ (`locations`); changing that function's `return 1` to `return "x"` moves it |

- **Cause of the size failure.** Round 1's §3.1 wrote a method call `a:m(x)` as `Call(Field(a, "m"), [a, x], 0)`,
  so the receiver term occurred twice, and terms were serialized as trees. Each colon step of a chain
  doubles the term. luals builds dispatch tables as `util.switch() : case … : call(…)` chains of dozens
  of steps (`script/vm/compiler.lua:1892`, `:2713`).
- **Verdict, round 1.** Fail on two of the three conditions: per-file p99 is 17.2 ms against 10 ms, and one entry
  is 1.88 MB with six more not representable. The total, 23.2% of parse, is under 25%. By the fail
  action, design §3.1 and §3.2 are revisited before TYPE-25-01 is planned in detail. The roots that cost
  most: for size, the receiver repetition in §3.1's method-call form; for time, the two full-tree passes
  besides the main walk (I5 class heads and I13), half of the index time.
- **Method as run (round 2),** after design §3.1 gained the term table and `MethodCall`, and §3.2 the one
  walk. The round-1 probe, changed to match: method calls as `MethodCall`; a hash-consed, post-order term
  table serialized first in the digested part, every other term written as its entry number; the I5
  heads, the bare tags and the I13 paths collected in the main walk, I5 writes decided after it; no
  term cap. Same files, members, builder and commit; three runs. Two controls run per file, outside the
  timed region: the walk's I13 paths against `declarationsOf`, and the comments it collected against a
  full-tree search. Deviations: the walk keeps DR-02's structure and depth caps, and the index value is
  still the raw entry bytes. Raw output: `~/.cache/claude-scratch/type-25-01/out/r2-run{1,2,3}/`; probe
  source and aggregation: `~/.cache/claude-scratch/type-25-01/prototype-r2/`. Two earlier runs beside
  them, `r2-run0-catsbug` and `r2-run0b-catspartial`, predate the comment-collection fix and are not
  counted.
- **Results, round 2** (run 3; runs 1 to 3 where given).

  | Measure | Result |
  |---|---|
  | Parse, all files | 21106 ms |
  | Index, all files | 2716 ms = **12.9%** of parse (runs 1 to 3: 12.4% to 12.9%) |
  | Index per file | p50 0.54 ms, **p99 8.3 ms** (runs 1 to 3: 8.2 to 8.3 ms), max 22.3 ms (luals `script/vm/compiler.lua`, 2808 lines; runs 1 to 3: 22.3 to 29.9 ms). 17 files take over 10 ms (runs 1 to 3: 11 to 17); their median is 2328 lines |
  | Index time by part | main walk 82%; deferred I5 writes and bare tags 4%; canonical form and serialization 14% |
  | Bytes per entry | p50 800, p99 13590, max **60452** (neovim `vim/_meta/options.gen.lua`); none over 1 MB, every entry written |
  | The six luals files round 1 could not write | `compiler.lua` 8384 bytes, 523 term entries; `global.lua` 5499, 340; `infer.lua` 5366, 378; `operator.lua` 1913, 152; `ref.lua` 2075, 115; `tracer.lua` 5554, 389. Index time 2.0 to 22.3 ms |
  | Term table | p50 42 entries, p99 532, max 1227 |
  | `#` container, per member project | largest 0.86 MB (differ, 352 entries); most entries 419 (kong, 0.46 MB). `getValues("#")` median of five ≤ 2.1 ms; decoding every entry ≤ 19 ms |
  | `getFileData(...)["#"]` | p50 12 µs and p99 39 µs at the median member; worst member p99 0.81 ms (luals) |
  | Controls | `return o:m1():…:mN()` is N + 2 entries and 67 to 223 bytes for N = 5 to 25. The digest control is unchanged from round 1. The walk's I13 paths equal `declarationsOf` in every file. The walk misses 26 LuaCATS comments in 11 files, all inside call arguments or operands, none with a `@class` tag. Missed `@alias` tags were not counted |

- **Verdict, round 2. Pass** on all three conditions, in all three runs: 12.9% of parse against 25%,
  p99 8.3 ms against 10 ms, largest entry 60 KB against 1 MB.

- **Round 3: the real summarizer** (TYPE-25-01 code review, after the declaration-path rewrite). The index no
  longer ran the round-2 walk: `LuaSummarizer.summarize` first called `LuaDeclPaths.declarationsOf`, a recursive
  pass over every PSI node, before the evaluating walk. Round 1 had measured exactly that pass at 28% of index
  time. The method is round 2's, applied to the code on the branch: for each of the same 2448 files (the corpus
  files of 35 members and the 422 library files, each timed once), build a non-physical PSI, time a full tree
  walk as parse, then time `LuaSummarizer().summarize` plus `LuaFileSummaryExternalizer.save` into a byte
  array, twice, and report the second pass. Builder: libvirt. A throwaway test,
  `Type25RealIndexCostProbeTest` (not committed), run as
  `~/.cache/claude-scratch/lunar/bin/builder-run libvirt "test --rerun --no-build-cache --tests *Type25RealIndexCostProbe*"`;
  it writes `files.tsv`, one row per file. Aggregation `bin/dr10r3agg.py`; raw output
  `~/.cache/claude-scratch/type-25-01/out/{before-fix,fix1,fold}-run*/files.tsv`, probe source beside them.
  Three states of the code were measured:

  | State | Index / parse | p50 | p99 | max | files over 10 ms |
  |---|---|---|---|---|---|
  | A. two passes, as reviewed | 24.1% | 0.73 ms | **13.87 ms** | **865 ms** (omniinv `Omni/DestroyRules.lua`, 457 lines; `Omni/Data.lua` 489 ms) | 51 |
  | B. A with the `tablesOf` blow-up fixed | 18.1% | 0.61 ms | **11.83 ms** | 44.5 ms | 40 |
  | C. one walk, `declarationsOf` returns the walk's registrations (shipped) | 12.4% to 13.0% | 0.56 to 0.58 ms | **8.38 to 8.94 ms** | 27.6 to 69.5 ms | 18 to 21 |

  Row C is runs 1 to 3 (index 2921, 2690 and 2818 ms against 22409, 21745 and 21693 ms of parse). Bytes per
  entry, unchanged by the fold: p50 796, p99 13518, max 60412; every entry written.
- **What the measurement found.** Two things, neither visible to a test. First, `TableSearch` in
  `LuaSummaryWrites` revisited the same `Field` terms through fresh sub-searches, so a file that repeats
  `Db = Db or {}` and `Db.global = Db.global or {}` dozens of times took exponential time; the prototype's
  shared identity set had been dropped in the port. Fixed with an identity set of visited terms
  (`testRepeatedGlobalDefaultsAreSummarizedInBoundedTime`). Second, with that fixed, the separate declaration
  pass was a third of the remaining index time (32.6% in state B) and p99 was still 11.8 ms, over the 10 ms limit.
  The two-pass design therefore does not stand: the walk registers each I13 path as it enters the declaration
  and `declarationsOf` runs that same walk, so the two cannot disagree (design §3.2).
- **Verdict, round 3. Pass** on all three conditions for the shipped code, in all three runs: 12.4% to 13.0% of
  parse against 25%, p99 8.38 to 8.94 ms against 10 ms, largest entry 60 KB against 1 MB. The largest
  single-file time varies between runs (27.6, 35.5 and 69.5 ms for the 2808-line to 11337-line files that top
  every run), as in round 2 (22.3 to 29.9 ms).

### DR-11: parity gate
Owner TYPE-25-06, run as its Phase 3, after Phase 1 and the bugs its Prerequisites table names for Phase 3, all at
one commit with the switch on and off: the runs of design §4.2, and the MAINT-60 sweep twice each. The plan's
Phase 3 lists each run, its output and the classifier. **Pass:** every threshold of requirement TYPE-25-R-05, and
TYPE-25-R-09. **Fail:** the switch stays off by default, nothing is deleted, and each failing bucket is filed as a
bug against TYPE-25-06. **Result:** recorded here, with each verdict line, the R-09 comparison and the R-12
lines (TYPE-25-R-12 is reported, not gated).

### DR-12: monotone generic instantiation
Owner TYPE-25-04. DR-08's follow-up named cause (d), a call atom that embeds the union of its arguments, and
cause (c), atoms a from-scratch link keeps from earlier passes. **Question:** can R5 be made monotone, so that a
from-scratch link and an incremental relink converge on one value, and what else does the equality need?
**Pass:** DR-08's control reads 0 raw cell mismatches against the from-scratch link on all 2962 edits, 0
exports, no edit capped, relink p99 under 25 ms in two runs; the `type.link` tests and the link sweep keep
their results. **Fail:** generic call results recompute from empty and GROW is never allowed for them.

- **Method.** Probe only; the diff is in `~/.cache/claude-scratch/type-25-dr12/prototype/` (`dr12-linker-change.diff`
  for the two linker edits, `dr12-production-hooks.diff` for everything including the recording hooks, and the
  probe sources). design.md is unchanged.
  - *Monotone instantiation.* A generic call binds each name to a set of atoms. The probe evaluates the return
    type once per combination of single atoms (one environment per combination) and unions the results, and
    builds a class atom per combination of single argument atoms. A new argument atom then adds atoms and never
    replaces one. An empty argument gives no class atom (as an empty argument already gives an empty call
    result), and a product over 256 combinations would fall back to the union (never reached).
  - *Settled link.* After the union fixpoint of an SCC, every cell is set to `compute` over the final cells
    (not `old ∪ compute`) until stable, at most 8 rounds, restoring the union state if it does not settle.
  - *Settled relink.* After the worklist drains, the cells of wiped groups are recomputed the same way until
    stable (outer 4, inner 8), and a change reaches readers outside the group as RESET.
  - *Rules compared in one pass over each edit.* Original (superset means GROW, else RESET); fixed (DR-08
    follow-up rule: GROW only inside a wiped group, wipe the baseline SCC on RESET, wipe every new cycle, plus
    the settle); simple (original notifications plus new-cycle wipes plus the settle, no SCC wipe).
  - The worklist breaks ties by cell key. It used insertion order, which follows `HashSet` iteration.
- **Controls.** Raw mismatch is any cell differing from the from-scratch link (no explained category).
  Canonical order: the from-scratch link in URL order and in reverse order, compared cell for cell, 201,950
  cells, with the instantiation rule on and off: 0 differing cells both ways, so the shipped link is already
  independent of query order and the gap is history inside one canonical order. `type.link.*` and
  `LuaLinkExportSweepTest` run with the change applied.
- **Results.**
  - *Tests and sweep.* All `type.link` classes and the link sweep pass (0 failures); engine-equal coverage is
    20547 / 23040 = 0.8918, equal to the figure recorded for the shipped linker, 0 capped SCCs, 0 exports that
    render differently in the two query orders. Sweep link time 12159 ms with monotone instantiation alone,
    14645 ms with the settled link added (the recorded shipped figure is 12736 ms; one run each).
  - *Cost of monotone instantiation.* 1343 of 7426 instantiations split, largest product 4. Atoms
    245,869 to 246,194 (+0.13%); 158 of 201,950 cells differ from the shipped rule and 27 of 2026 exports render
    differently (a split atom renders as several atoms). Not checked: that the flattened meanings are equal.
  - *Monotone instantiation alone does not remove (c).* With it and no settle, the fixed rule left 12 raw
    cells in 5 edits (differ x3, gitsigns, somewm; 0 sound), the original 22 in 8, simple 14 in 5. The three
    remaining kinds are all fallback atoms that a later pass supersedes and the union keeps: an `Unknown`
    absorbed by a known contribution (somewm `dynamic-require`), a node with no bindings from a call whose
    generic was not yet bound (`T:25` in differ and gitsigns), and a class atom with an unbound generic as
    an argument (fallo `Result<{any},{generic}>`). In each, the from-scratch value holds an atom that
    `compute` over its own final inputs does not produce.
  - *With the settle, three runs over all 2962 edits* (runs 1 and 2: instantiation monotone; run 3: not):

    | | Run 1 | Run 2 | Run 3 (not monotone) |
    |---|---|---|---|
    | Fixed rule: raw / export / sound mismatches | **0** / 0 / 0 | **0** / 0 / 0 | **0** / 0 / 0 |
    | Fixed rule: edits capped | 0 | 0 | 0 |
    | Fixed rule: relink p99, digest-changed (1246) | 7.43 ms | 7.22 ms | 7.98 ms |
    | Fixed rule: max | 29.2 ms | 10.4 ms | 11.1 ms |
    | Fixed rule: p99 in the largest SCCs (377) | 8.94 ms | 8.69 ms | 8.46 ms |
    | Fixed rule: evaluations p99 / wipes p99 / wiped cells p99 | 310 / 11 / 16 | 299 / 11 / 16 | 323 / 11 / 16 |
    | Simple rule: raw cells (edits) | 2 (1) | 6 (2) | 11 (3) |
    | Original rule: raw cells (edits) | 8 (4) | 12 (5) | 17 (6) |

    The original rule's timings are not reported: it ran first in each edit and is cold (p99 24 to 28 ms).
    The settled link changed 84 of 201,950 cells over the 35 baselines, never failed to settle, and took 1725
    rounds in all (one extra pass per SCC at least).
  - *The simple rule is not sound.* It leaves raw mismatches in differ `git/init.lua@95847` (all three runs),
    blinkcmp `docs.lua@2979` (runs 2 and 3) and fallo (run 3), where the fixed rule's baseline SCC wipe
    gives 0, so the SCC-wide wipe stays. Which of the three wipes does the work in each edit was not separated.
  - *fallo `init.lua@15847`.* The sweep and a single-edit trace disagreed (4 raw cells against 1), so the
    result depended on history. The worklist tie-break by insertion order follows `HashSet` iteration, and the
    result stopped varying once ties break by key: 0 raw cells in all three runs. The cause is not proven
    (no run with insertion order restored). In the linker no unsorted iteration reaches a value: its
    `HashSet`s and `IdentityHashMap`s are membership tests, and atoms, owners, class names and bindings are
    sorted.
- **Not measured.** Production cost of the settled link beyond the one sweep figure; a second sweep of link time;
  the unit tests with instantiation not monotone and the settle on (run 3 covered the relink control only);
  cross-SCC edits that change a cycle through two members' files; the flattened-meaning equality of split atoms.
- **Verdict.**
  - **Pass for the settled link and relink; monotone instantiation is not needed.** Run 3, without it, reads 0
    raw, 0 export and 0 sound mismatches, as runs 1 and 2 do with it. What makes a relink equal a from-scratch
    link is that both end at a fixpoint of `compute` rather than of `old ∪ compute`: the link settles, the
    relink settles its wiped groups, and non-wiped cells are RESET, never GROW.
  - **TYPE-25-04 uses the fixed rule:** RESET for every change from outside a wiped group; on a RESET, wipe the
    cell's baseline SCC; on a new read edge that closes a cycle, wipe that cycle (merging overlapping groups);
    after the drain, settle the wiped groups. The shipped linker gains the settle (design §3.3, Linking an SCC;
    the design change is the supervisor's). Relink p99 is 7.2 to 8.0 ms against 25 ms, and 8.5 to 8.9 ms in
    the largest SCCs; one run had a 29.2 ms maximum.
  - **R5 stays as shipped.** Monotone instantiation costs +0.13% atoms and changes 27 exports' renderings for
    no gain in the control. It is the fallback to take only if a later source of non-monotone atoms makes the
    settle fail to converge (it did not, 0 failures).

### DR-13: the new-cycle walk
Owner TYPE-25-04. Two paper reviews disagreed about when a new read edge closes a cycle that needs a wipe.
**Question:** does this rule make the relink equal a from-scratch link, and is each clause needed? Every read a
cell did not have in its previous recorded set starts a walk at the read's target, at any rank; only starting
targets inside the cell's wiped group are skipped, and the walk then crosses group members freely; if the walk
reaches the cell, the cycle is wiped and the groups merge; a cell whose baseline rank is below the walking
cell's rank and that holds no read recorded in this relink is not expanded; past 4096 visited cells the edit
falls back to a from-scratch link. **Pass:** the four constructed cases read 0 raw mismatches under the rule,
at least one goes red under the old rank-filtered check, one goes red under group exclusion along the whole
walk, and DR-08's control (now 2962 edits plus a new swap shape) reads 0 raw, 0 export and 0 sound mismatches
with nothing rebuilt in two runs. **Fail:** any case or control edit mismatches under the rule.

- **Method.** Probe only, in `~/.cache/claude-scratch/type-25-dr13/` (the DR-12 prototype with monotone
  instantiation off, settle and key-ordered ties on, plus the walk). design.md is unchanged.
  - *Variants.* (i) the rule above; (ii) the old check, which walks only to targets of lower or equal rank than
    the cell; (iii) group exclusion applied to every step of the walk, not only the start. For the control, (i)
    ran with the prune and without it.
  - *Cases,* each a single whole-file edit compared with a from-scratch link, in one file returning
    `{ s = s, c = c }` (C returns `{ p, q, r }`). **A:** before `local c = 1` / `c = "b"` / `local s = "a"`,
    after `local c = 1` / `local s = c` / `c = s`. **A':** A with `s` and `c` exchanged, so `s` sorts first.
    **B:** before `local c = 1` / `local s = "a"` / `c = s` / `s = c`, after `local c = 1` / `local s = 2` /
    `c, s = s, c`. **C** (the reviewer's counterexample): before `local p = 1` / `local q = p` / `local r = q` /
    `p = q` / `p = "x"`, after the same with `p = r` for the last line; scratch value `{number}` for all three.
  - *Control.* DR-08's 2962 edits plus 331 `swap` edits (two adjacent plain assignments, right-hand sides
    exchanged in one write; at most 40 per member): 3293 edits, 1391 with a changed digest (145 of them swaps).
    Each edit ran once as a discarded warm-up, then as (i) with the prune, (i) without it, and (ii).
- **Results.**
  - *Cases* (red means B differs from the from-scratch link):

    | Case | (i) rule | (ii) rank-filtered | (iii) group exclusion along the walk |
    |---|---|---|---|
    | A | green | **red**: `c` and `s` keep `string` (2 cells) | green |
    | A' | green | green | green |
    | B | green | green | green |
    | C | green | green | **red**: `p`, `q`, `r` keep `string` (3 cells) |

    A is the needed (ii) failure: the closing read goes from a cell of higher rank to one of lower rank, and
    the filter skips it (A evaluates twice and wipes nothing). A' is green under (ii) because the exchanged
    names change the evaluation order, so A is the fixture that detects the filter. C needs the walk to cross
    group members: under (iii) the walk from `r` meets `q`, inside the wiped group, and stops. B has no new
    read edge and is covered by the baseline SCC wipe alone.
  - *Control, two runs of (i) with the prune.*

    | | Run 1 | Run 2 |
    |---|---|---|
    | Raw / export / sound mismatches | 13 / 0 / 13 (3 edits) | 15 / 0 / 15 (4 edits) |
    | Rebuilt (cap drops / other drops) | 0 / 0 of 3293 | 0 / 0 of 3293 |
    | Relink p50 / p99 / max, digest-changed (1391) | 0.64 / 8.99 / 230.7 ms | 0.67 / 8.91 / 151.7 ms |
    | Relink p99 in the largest SCCs (417) | 10.75 ms | 10.02 ms |
    | Walk cells per edit with a walk (969): p50 / p99 / max | 16 / 332 / 577 | 16 / 322 / 590 |
    | Walk time, share of relink time | 1.41% | 1.44% |
    | Evaluations p50 / p99 / max | 26 / 388 / 1794 | 26 / 378 / 1794 |

    - *Without the prune* the mismatches, drops and evaluations are the same; walk cells per edit are
      p50 21-22, p99 559-606, max 1074-1084 (the largest single walk 108-110 cells against 35-36), and the
      time share is 1.43-1.46%. The prune halves the worst walk and saves nothing measurable in time. The cap
      of 4096 was never reached (largest edit total 1084 without the prune).
    - *The old rank-filtered check* reads the same mismatches as the rule in the control (13 and 15 cells),
      with relink p99 8.76 and 9.28 ms. No control edit separates the two rules; only case A does.
  - *Control mismatches are swap edits, in every variant.* Run 1: differ `model/stage.lua@19492` (8 cells),
    gitsigns `git/repo.lua@18784` (2), fallo `init.lua@15847` (3, an export edit). Run 2: differ (8), fallo (3),
    kong `compat/init.lua@11296` (2), lnko `cli.lua@4741` (2). Run on those four members alone, differ,
    gitsigns, kong and lnko each mismatch on their swap edit and fallo reads 0, so fallo's mismatch and which
    swaps appear in a sweep depend on history, as DR-12 saw for fallo. All are sound mismatches (B holds an
    atom the from-scratch link lacks) and are identical under (i), (ii) and the no-prune run, so the walk does
    not cause or cure them.
  - *Cause of the swap mismatches (traced afterwards, probe only).* No input is missing from the recorded reads:
    for each mismatching cell, one evaluation re-run over B's cell values and over the from-scratch values, with
    every term, cell read and served value logged, reads only the cells the engine recorded.
    - *differ `model/stage.lua@19492`* (and gitsigns `repo.lua@18784`): `VAR:107` and `VAR:108` form a cycle that
      did not exist before the edit (`VAR:107 = VAR:108 | call(HOLE:328)`, `VAR:108 = boolean | VAR:107 | call(HOLE:323)`),
      so the new-cycle walk wipes it into a group. The first evaluation of `VAR:107` reads `HOLE:328`, a new read
      whose baseline rank (9925) is above `VAR:107`'s (312), so it has not been re-evaluated and still holds its
      old-numbering baseline value (`field-of-unknown`). `VAR:107` and `VAR:108` take `call-of-unknown` and
      `field-of-unknown` from it. `HOLE:328` then re-evaluates and changes, which reaches `VAR:107` as RESET, but
      `VAR:107` recomputes over `VAR:108`, which still holds both atoms, and `VAR:108` over `VAR:107`: each
      supports the other. Over B's cell values `compute` returns exactly the stored value (a fixpoint); over the
      from-scratch values it returns three atoms fewer. The settle cannot remove atoms a cycle supports, and the
      RESET path wipes only the baseline SCC of the cell (`Dr08Engine.kt:577`), which is not this group.
    - *lnko `cli.lua@4741`* (and kong `compat/init.lua@11296`): `VAR:18` is evaluated while `HOLE:101` still
      holds its baseline value, then `HOLE:101` is wiped and recomputes to empty. A wipe sets the value to empty
      without telling its readers, and the recompute compares with the wiped value, so no change is signalled and
      `VAR:18` keeps the atom (final trace in the third round, below: the wipe came from a RESET evaluation that
      ended in a cycle wipe). Over B's values `compute(VAR:18)` is empty,
      while the stored value is `lnko.version`'s table: a stale value, not a fixpoint.
    - *Why a sweep varies.* The worklist ties and the group merge order depend on cell keys, which embed file
      ids; file ids shift with what ran earlier in the JVM. The same edit gave a mismatch in one run and none in
      the next (lnko traced with 2 cells, then 0).
  - *Probe fixes, in the order found* (all in `~/.cache/claude-scratch/type-25-dr13/`, `Dr08Engine.kt`):
    - **Fix A, wipe notifies readers** (`wipeValue`, line 643): when a wipe empties a non-empty cell, its readers
      outside the wiped set are enqueued as RESET.
    - **Fix A2, a RESET that ends in a cycle wipe notifies readers** (`notifyOutside`, line 656, called at
      line 594): a RESET evaluation empties its own value first, then the new-cycle walk wipes and returns
      before the change is signalled, and fix A sees an already empty value. With A and B on, lnko's swap still
      read 2 cells in the full sweep and, with history-free ties, alone; the trace showed `VAR:18` reading
      `HOLE:101`'s baseline value, and `HOLE:101`'s RESET evaluation ending in a wipe. Found after the four-member
      run below, so that run does not include A2.
    - **Fix B, an outside RESET re-derives the wiped group** (`wipeGroup`, line 663, called at line 578): a
      RESET that reaches a cell of a wiped group from outside empties every member of the group again.
    - Raw mismatches on the swap edits of the four members (one run each, A and B only):

    | | none | A only | B only | A and B |
    |---|---|---|---|---|
    | lnko / kong | 2 / 2 | 0 / 0 | 0 / 0 | 0 / 0 |
    | differ / gitsigns | 8 / 2 | 8 / 2 | 0 / 0 | 0 / 0 |

  - *History-free tie order* (`Dr08.compareKeys`, `Dr08Hooks.kt:81`; used by the worklist, the settle order and
    the baseline Tarjan order, `Dr08Engine.kt:1070`): file URL, then cell kind, then index, or name text for
    globals and entries. It replaces the key order, which embeds file ids and the order names were first seen.
  - *Cases with A, A2 and B on, each in key order and in history-free order:*

    | Case | (i) rule | (ii) rank-filtered | (iii) group exclusion along the walk |
    |---|---|---|---|
    | A | green, green | green, green | green, green |
    | A' | green, green | green, **red** (history-free order) | green, green |
    | B | green, green | green, green | green, green |
    | C | green, green | green, green | **red, red** |

    The (ii) failure moved between A and A' as file ids changed (A red and A' green in the first run, the
    reverse in the second, neither in key order in the last), so the pair is one fixture whose half that fails
    depends on cell order. Under the history-free order it is A', every run. A is not red under (ii) there.
  - *Final control, 3293 edits (2962 plus 331 swaps; 1391 change the digest), A, A2 and B on.* Run 1 ties by cell
    key (file ids); run 2 ties by the history-free order; nothing else differs.

    | | Run 1, key ties | Run 2, history-free ties |
    |---|---|---|
    | Raw / export / sound mismatches, new rule | **0** / 0 / 0 | **0** / 0 / 0 |
    | Same, old rank-filtered check | 0 / 0 / 0 | 0 / 0 / 0 |
    | Same, new rule without fix B | 10 / 0 / 10 (2 edits) | 13 / 0 / 13 (3 edits) |
    | Rebuilt edits (cap drops and other drops) | 0 of 3293 | 0 of 3293 |
    | Relink p50 / p99 / max, digest-changed | 0.65 / 9.17 / 154.4 ms | 0.64 / 8.42 / 145.6 ms |
    | Same without fix B | 0.62 / 9.20 / 170.5 ms | 0.59 / 8.41 / 147.1 ms |
    | Walk cells per edit with a walk (969): p50 / p99 / max | 16 / 346 / 619 | 16 / 315 / 663 |
    | Walk time, share of relink time | 1.45% | 1.45% |
    | Edits invoking fix B / group wipes / cells re-derived | 448 / 1390 / 1347 | 448 / 1399 / 1391 |
    | `wipeGroup` time, share of relink time | 0.11% | 0.17% |
    | Evaluations p50 / p99 / max | 26 / 396 / 1794 | 26 / 372 / 1794 |

    - fallo `init.lua@15847` reads 0 raw in both runs (it mismatched in both full sweeps before the fixes).
    - Fix B is invoked by 448 of the 1391 digest-changed edits (32%). Its own bookkeeping is under 0.2% of relink
      time; the evaluations it causes are not separable from noise: evaluations p99 is 396 with and 388 without it in
      run 1, 372 with and 377 without in run 2, and relink time differs by less than the runs' spread.
    - Without fix B the control reads 10 and 13 sound cells; with it, 0.
- **Not measured.**
  - The unit tests and the link sweep with the fixes (the linker is unchanged from DR-12; the fixes are in the
    relink only).
  - Fix A2's and fix B's single contributions to the final control: A2 was never run without B or without A,
    and A alone and B alone were run only on the four swap members.
  - Whether the three fixes are necessary together on every edit shape or only sufficient on these 3293 edits.
  - Edit shapes outside the corpus sweep and the swap: multi-statement edits, deletions and insertions that
    create several new cycles, edits that span files, and cross-file new cycles (every case is one file).
  - The history-free order in production: file URLs are compared as strings on every worklist comparison here,
    and the link has not been timed with that cost.
  - Why the key-order sweeps differed from run to run beyond file ids (lnko was 0 alone in key order and 2 in a
    full key-order sweep); the history-free order removes the variation on these edits and was not shown to
    remove all of it.
  - The prune and the walk cap under fixes A, A2 and B (the walk ran with the prune only in the final runs).
- **Verdict.**
  - **The walk rule holds for its four cases and each clause matters.** (i) is green on A, A', B and C;
    (ii) fails A (the rank filter loses a closing read that goes to a lower rank) and (iii) fails C (group
    exclusion must stop at the start). The prune is optional: it halves the worst walk and does not change
    time. Walk cost is 1.4% of relink time and no edit came near the cap, so the cap is a safety valve only.
  - **With fixes A, A2 and B the control reads 0 raw, 0 export and 0 sound mismatches, 0 rebuilt, in both
    orderings.** Without them the swap edits fail in every variant, so the failure was in DR-12's rule, not
    the walk: an outside RESET into a new-cycle group did not re-derive the group (B), and a wipe, or a RESET
    that ended in a wipe, dropped values without telling readers (A, A2). Relink p99 is 8.4 to 9.2 ms and
    the walk is 1.45% of relink time; fix B's bookkeeping is under 0.2%.
  - **The rule TYPE-25-04 should plan:**
    1. the new-cycle walk of this record (every new read starts a walk at any rank; only starting targets in
       the cell's own wiped group are skipped; a hit wipes the cycle and merges groups; the prune is optional;
       the 4096-cell cap falls back to a from-scratch link);
    2. RESET for every change from outside a wiped group, with the baseline SCC wiped on a RESET (DR-12);
    3. **fix A:** a wipe notifies the wiped cell's readers outside the group (RESET);
    4. **fix A2:** a RESET evaluation that ends in a cycle wipe notifies its readers outside the group;
    5. **fix B:** a RESET reaching a cell of a wiped group from outside re-derives the whole group from empty;
    6. the settle of DR-12 after the drain;
    7. worklist ties, Tarjan order and settle order by file URL, then kind, then index (name for globals),
       never by file id or first-seen order.
  - **Counterexamples found on the way:** differ `model/stage.lua@19492` (8 cells), gitsigns `repo.lua@18784`
    (2), kong `compat/init.lua@11296` (2) and lnko `cli.lua@4741` (2), each a swap of two adjacent plain
    assignments, all under DR-12's rule with the walk. They are the regression tests for the three fixes.
  - **Next step: a small-fixture fuzzer, not more corpus runs.** Random tiny files (a handful of locals,
    assignments, calls and one table return) with random single and multi-statement edits, each relinked and
    compared with a from-scratch link, in both orderings. The corpus runs have now found each hole one at a
    time at 40 minutes a run; a fuzzer finds the next one in seconds and can be a unit test.

- **Fuzzer.** Probe only, like the rest of DR-13: `Dr13FuzzTest` (light fixture) on the final DR-13 prototype
  (the walk with the prune, fixes A, A2 and B, the settle, key-ordered ties), with the relink extended to
  several edited files in one step (`Dr08B.refreshMany`). Sources, the extended hooks diff and raw output are
  in `~/.cache/claude-scratch/type-25-dr13/fuzz/`; TYPE-25-04 turns it into a permanent test.
  - *Programs.* One seed gives one program and one edit. 1 to 3 files (`m1` to `m3` in one directory), each
    with: a `require` of each other file with probability 0.6, so require cycles are common; an optional
    `---@generic T` identity function `id`; an optional `local t = {}`; 3 to 10 statements; a final
    `return { k = .., j = .. }`. Statements: `local x = E`, `x = E`, a global assignment, `x, y = E, E`,
    `t.f = E` (bases `t`, `g1` to `g3`, `a`, `b`, the required modules), `local function p() return E end`.
    Names come from `a` to `e`, `g1` to `g3`, fields `f` and `h`, export keys `k` and `j`, so each name is read
    and written in several places, often in several files. `E` is a literal (number, string, boolean, `nil`,
    `{}`), a name, `E or E`, a field read, a call (`p()`, `id(E)`, `m2.k()`) or `{ f = E }`, at most two deep.
  - *Edits* (one per case, uniform over eight kinds): replace one right-hand side; swap two right-hand sides
    in one write; change 2 to 4 sites in one write; insert a statement; delete a statement (`require`s
    included); create a cycle (two existing writers made to read each other, two inserted writes, two files'
    exports made to read each other's `k` with the `require`s added, or two globals written in two files from
    each other) or break one (a statement's reads replaced with a literal); an edit in a file another file
    requires (its return, or one of the single-file shapes); two files edited in one step.
  - *Each case.* Baseline link of the "before" files, both tie orders (cell key, and history-free); the edit;
    the relink in each order; every cell of a from-scratch link (`LuaLinkSession`) compared with the relink,
    with raw, export and sound as DR-08 defines them. The from-scratch link is also run in reverse root order:
    it differed on 0 cases. A failure is shrunk greedily (drop a file, drop a statement from both sides, undo
    one statement's edit, drop a return field, simplify an expression to `1` or a sub-expression) while it
    still fails in the order that failed first. Run count and first seed come from `-Ddr13.runs` and
    `-Ddr13.seed`, passed to the test JVM by a probe line in `build.gradle.kts`.
  - *Cost.* 9853 cases (seeds 1 to 9853) in 10 minutes on the libvirt builder: 61 ms per case for both tie
    orders, the from-scratch link twice and the fixture files (103 ms per case over the first 200, cold).
  - *The fuzzer can fail.* With DR-12's original rule (`Dr08B.mode = 0`) it fails 11 of the first 300 cases in
    each order. Shrunk example: `local b = a` / `g2 = b` edited to `local b = g2` / `g2 = b` leaves
    `global-external` in 3 cells.
  - *Counterexamples under the DR-13 rule,* seeds 1 to 9853: 21 failing seeds; key order 19 cases (169 raw
    cells, 114 sound), history-free order 21 (193 raw, 138 sound). 0 exports, 0 crashes. Two causes:

    | | Minimal case | Cause | Fix |
    |---|---|---|---|
    | **C: renumbered hole** (5 seeds) | One file. Before `local function q() return d end` / `a.f = q()` / `b = 1` / `g2.h = b` / `return { k = 1 }`; after, `q` returns `b`. `PATCH:0` keeps `global-external`; scratch `number`. | A hole cell is keyed by its entry number (`LuaLinkFiles.kt:25`, read by `LuaLinkEval.holeValue`, line 86), but a cell's definition renders a hole term structurally, without the number (`Dr08Shows.t`, `final/Dr08Shows.kt:35` for a call). The relink resets only cells whose definition text changed (`Dr08Engine.kt:987`). The edit adds the hole `b` before the call, so the hole entries after it are renumbered. `PATCH:0`'s text is unchanged, and it is not reset. Its recorded read, `HOLE:7`, now means `g2`. That hole is reset and gets the same value as before (`global-external`), so the cutoff tells no reader. | **Fix C:** a hole term renders with its entry number (`#n`), so a renumbered hole changes every definition that holds it. |
    | **J: two fixpoints of the R2 join** (16 seeds) | Before `m1`: `c = 1`, `m2`: `g1 = d` / `g1 = 1`, `m3`: `g1 = b`; after, `m1` `c = g1` and `m2` `g1 = c`. Six cells on the new cycle (`m1` `c`, `m2` `g1`, their holes and globals) relink to `{number}`; scratch has `{number, global-external}`. | `LuaLinkJoin.join` (`LuaLinkJoin.kt:9-13`, used by R2 at `LuaLinkEval.kt:154` and by members and `__call`) drops a contribution that is all `Unknown` when another is known. `m3`'s `g1` is only `global-external`. If the cycle carries `global-external`, `m2`'s `g1` is not all `Unknown`, and the atom survives. If it does not, the atom is absorbed. Both are fixpoints of `compute`: over each side's own final inputs, `compute` returns that side's value. The from-scratch link reads `g1` while `m2`'s cell is still empty, so it takes the first one. The relink reads it after `m2` holds `number`, so it takes the second. The settle cannot choose between two fixpoints. Raw and sound mismatches both occur, as extra or missing `Unknown`/`field-of-*` atoms. | None in the relink. With a probe flag that makes `join` a plain union, the same 9853 seeds read **0** in both orders, so J is the whole remainder. |

    - Fix C removed seeds 458, 1528, 2476, 6427 and 9739. Rerun from the same seeds with fix C: 16 failing
      seeds, key 13 cases (153 raw, 102 sound), history-free 16 (184, 133), all of class J. Rerun with fix C
      and the union join: 0 raw, 0 export, 0 sound in both orders over all 9853 seeds.
    - Why the corpus missed both. Corpus export edits do renumber holes, as the cost below shows. But a reader
      goes stale only when the hole now at its old entry number has the same value as before, so that the
      cutoff hides the change. Small programs, where `global-external` is everywhere, make that coincidence
      common. A J case needs a new cycle through a global with an owner whose value is all `Unknown`.
    - *DR-13's five members with fix C* (differ, gitsigns, kong, lnko, fallo; 608 edits, 271 digest-changed):
      0 raw, 0 export, 0 sound, 0 drops. Fix C costs time: 4 export edits (differ `health.lua@7305`,
      `merge/init.lua@71668`, gitsigns `gitsigns.lua@7262`, `repeat.lua@592`) now take 150 to 158 ms with
      1641 to 1956 evaluations, where an earlier DR-13 run of the same edits had them under 25 ms. The added
      `name.__t23 = 0` renumbers each later hole, so all their readers are reset. Differ's p99 goes from 9 ms to
      150 ms (79 edits). Gitsigns' p99 goes from 9 to 152 ms; its 162 ms `util.lua@2802` swap is unchanged.
    - *Evaluation cap.* 25 to 28 cases in key order and 22 in history-free order (0.2% to 0.3%) hit the
      64-evaluation cap of DR-08, and one hit a settle that did not converge. Each falls back to a from-scratch
      link, so they are not mismatches. The corpus never hit the cap. An example: seed 2911, one file whose
      global `g1` is written from its own field (`g1, g3 = g1.f or {}, e`), edited by inserting
      `local d = { h = {} }`. Not traced.
  - *Not generated:* files added or removed; `---@class`, methods and `:` calls, `t[k]`, aliases, varargs,
    multiple returns, parameters other than `id`'s, control flow, library (non-content) owners, string-keyed
    tables.
  - *Reading.*
    - Fix C is a real relink defect: a hole is read by entry number, so a definition must change when the
      number does. As a full reset of renumbered holes it costs 150 ms on export edits in large files.
      TYPE-25-04 needs stable hole identity, or a map from old to new entry numbers applied to recorded reads,
      instead.
    - J is not a relink defect. R2's "known absorbs `Unknown`" join is not monotone, so a cycle through it
      can have two fixpoints, and a link from empty and a relink find different ones. DR-08's baseline somewm
      cell is the same thing. Equality with a from-scratch link needs either a monotone join in the cells,
      with the absorption moved to rendering (a design change to R2, not made here, like DR-12's monotone
      instantiation), or a control that accepts any fixpoint.
    - With fix C and a union join the fuzzer reads 0 over 9853 cases in each order. Under the shipped join
      it reads 16 failing cases out of 9853. The DR-13 rule's 0 on the corpus does not hold for these
      programs.

### DR-14: DRed relink with fine-grained entries
Owner TYPE-25-04. The widened fuzzer found seed 123, which fails under DR-13's rule with every fix on and the
prune on or off: a value from outside a new cycle enters it by GROW and then supports itself. Each fuzzing round
had found another variant of that flaw.
**Question:** does plain delete-and-rederive (DRed) make the relink equal a from-scratch link, and at what cost?
The rule: the seeds are every changed, added or removed definition, every reader of a removed cell, and every
reader of a changed entry. The transitive **reader closure** of the seeds is wiped, ignoring values, and
re-derived from empty by a union fixpoint that reads every cell outside the closure as fixed, with history-free
ties. There is no GROW, no new-cycle walk, no fix A, A2 or B and no group merge; the 64-evaluation cap still
falls back to a from-scratch link. A cell outside the closure reads no seed, so its value cannot change.
**Pass:** 0 raw and 0 sound mismatches on the fuzzer (both generators, both tie orders) and the members, with
relink p99 at most 25 ms in differ and gitsigns.

- **Method.** Probe only, on DR-13's prototype and fuzzer. Sources and outputs:
  `~/.cache/claude-scratch/type-25-dr13/fuzz2/` (the widened fuzzer and seed 123),
  `dred/` (plain DRed and a cutoff variant), `fine/` (the closure breakdown and the man.lua residue) and
  `fine2/` (final; `src/probe.diff` holds the flags `dr13.fineStruct`, `dr13.finePatches` and
  `dr13.monoGeneric`). The widened generator draws globals from `g1` to `g6` and builds chains of 3 to 5
  writes. Every run counted escapes (a cell outside the closure whose value changed): 0 in every run.
  Fix C (DR-13's numbered hole renderings) stayed on throughout, as did the settle.
- **Results.**
  - *A cutoff variant fails.* Stopping the closure past a baseline SCC whose value is unchanged gives 20
    failing cases on the old generator and 85 on the widened one. Seed 282, minimal: `m1` = `local m2 =
    require('fz.m2')` / `c, a = e, m2.k()` / `return { k = 1 }`; `m2` = `return { k = e }` → `return { k = a.f }`.
    A new cycle breaks the baseline order the cutoff relies on.
  - *Coarse entries are too slow.* With one STRUCT and one PATCHES entry per file, over DR-13's five members
    (608 edits, 271 digest-changed): relink p99 1090 ms in differ and 767 ms in gitsigns, closure p99 about 4500
    cells. The driver is PATCHES: `LuaLinkPatches.matching` (`LuaLinkPatches.kt:71`) records one entry per owner
    file, so a patch or variable change in a file owning `pg:vim` keys seeds about 1600 `vim.*` lookups. differ
    owns `pg:vim|api` (61 readers), `|fn` (42), `|uv` (20) and `|api.nvim_create_namespace` (18); gitsigns is
    similar. STRUCT (read at `LuaLinkEval.kt:89`, in `fileOf` at `:228`, at `LuaLinkMembers.kt:98` and in the
    binder's walk) gives 15% to 25% of closure cells overall and about none at p99; with PATCHES split it is
    the next driver: under (ii) below, 474 of differ's 483 p99 closure cells are reached only through STRUCT.
  - *Settings.* **Fine STRUCT**: one entry per file and variable, table or function index, seeded only when
    that item's rendering changes; the binder's mention cache replays the entries it recorded on a hit. **Fine
    PATCHES**: one entry per owner file, chain key and path (`LuaPatchKeys.keyOf`), seeded only for keys whose
    patch set changed. **Monotone R5**: DR-12's monotone instantiation (`Dr12.mono`). **Monotone generic
    fallback**: an unbound `Generic` or `Capture` evaluates to the empty value at link time
    (`LuaLinkEval.kt:61-62`), not `Unknown("generic")`. The join is a plain union in every setting.
  - *The man.lua residue.* With monotone R5 alone, gitsigns' export edit `lua/gitsigns.lua@7262` left 35 raw
    cells in `man.lua` and `_inspector.lua`. An unbound generic gives `Unknown("generic")`, which shrinks to
    `T={string}` once the argument fills in, so the rule is not monotone: the scratch link kept a `T={generic}`
    instantiation that supported itself around a cycle (`fine/out/coarse/gitsigns-residue-1.txt`). The monotone
    generic fallback removes it.
  - *Final members, five members (608 edits, 271 digest-changed), monotone R5 and the generic fallback on:*

    | Setting | Raw / sound | Relink p50 / p99 / max | Closure cells p50 / p99 / max |
    |---|---|---|---|
    | (i) fine STRUCT and fine PATCHES | 0 / 0 | 2.62 / 19.33 / 29.6 ms | 23 / 237 / 319 |
    | (ii) fine PATCHES only | 0 / 0 | 3.37 / 21.43 / 35.3 ms | 43 / 348 / 514 |
    | DR-13's rule, same run | 0 / 0 | 1.05 / 11.43 / 17.3 ms | — |

    Under (i): differ p99 20.5 ms (closure p99 303), gitsigns p99 16.1 ms (closure p99 133); no fallback.
  - *Fuzzer under (i),* seeds 1 to 9853 on each generator, both tie orders: 0 failing cases and 0 drops;
    closure p99 49 cells (old generator) and 59 (widened); 52 to 55 ms per case. Seed 123, its reduced near case
    and seed 642 read 0.
  - *Shrinker reproducibility.* The shrinker's cases depended on the run's directory name (`fz<N>`, which
    enters module names); a fixed per-seed directory `fs<seed>` makes a shrunk case reproduce. With fixed names,
    DR-13's fix-A2 seed 29 no longer reproduces at all.
- **Not measured.**
  - The read-out half of the generic fallback (what a consumer sees where the link now holds the empty value).
  - Stable hole-text keys: fix C stayed on, so its cost is a confound in every time above.
  - Whether the fuzzer generates generics or patches at all.
  - The full corpus, the unit tests and the link sweep with these changes.
- **Verdict.** DRed with fine STRUCT and fine PATCHES entries, monotone R5, the monotone generic fallback and
  the union join reads 0 raw and 0 sound mismatches on both fuzzer generators in both orders and on the five
  members, with relink p99 19.33 ms (differ 20.5, gitsigns 16.1). It is slower than DR-13's rule (p99 11.43 ms)
  and within the 25 ms bar; it needs no new-cycle detection, so the flaw class seed 123 belongs to cannot
  arise. A value cutoff is unsound once edits create cycles (seed 282). TYPE-25-04 plans this rule.
- **Addendum: Gate 0 premises.** Evidence in `~/.cache/claude-scratch/type-25-dr13/gate0/` (`sweep.sh`,
  `sweep.log`, `src/` with `probe.diff`, `out/gate0.jsonl` per member, `out/gate0-knownlost.jsonl`,
  `out/total.txt`). One link sweep over the 35 members (2026 files, 23,042 engine-known paths), the new link
  (union join, `Dr12.mono`, `dr13.monoGeneric`, DR-12's settle) against today's (all off).
  - *Engine-equal coverage.* Over the raw cells 0.7509; with value-level read-out absorption (a read-out value
    holding any known atom loses its `Unknown` atoms, applied to exports, declared globals, each member and each
    call) 0.9173; today's linker 0.8918.
  - *Path classes, new read out against today's.* Same 52,003; gained 0; generic-lost 301 (prism 214, druid
    66); known-lost 15.
  - *Known-lost cause.* All 15 are zero-argument calls `R.f()` to a generic function whose declared return is a
    generic class (fallo's `Result<T, E>`, gitsigns' `Task<T>`, prism's `Grid<T>`, flib's `Array<T>`): `T` is
    empty, and `Dr12.classAtoms` drops the whole atom on an empty argument (`emptyArgDrops`,
    `Dr08Hooks.kt:246-250`). With the pending rule off, known-lost stays 15; with `monoGeneric` off it is 0.
  - *Not measured.* The bare-class emission design §3.3 adopts for the 15; the read-out of `linkedClass` and
    `declaration`; a second run.
  - *Verdict.* Read-out absorption is value-level (design §3.3), and a `ClassRef` always emits the bare class;
    TYPE-25-04's Gate 0 bars come from these figures.

### DR-15: the switch in a forked test JVM
- **Question.** `RegistryValue.resolveNotRequiredValue` reads stored values, then `System.getProperty(key)`, then
  the bundle default. Does a test JVM given `-Dlunar.types.linkedEngine=true` read the switch on in every test
  that does not set it?
- **Method.** `LuaTypeEngineSwitchTest.testRunEngineMatchesProperty`, in the switch-on suite run and in the plain
  one (TYPE-25-05 Phase 5).
- **Pass:** green in both. **Fail** (blocking): TYPE-25-05 does not merge. The failing run's
  `Registry.get(KEY).asBoolean()` and `System.getProperty(KEY)` are printed from the test, and the story stops at
  Phase 5 until this plan names how the forked JVM sets the switch; the run is then repeated.
- **Result: pass** (TYPE-25-05 Phase 5, at the story's head). `testRunEngineMatchesProperty` passed in the switch-off
  suite and in `test -PlinkedEngine`.
  - **The converse does not hold.** In that JVM a test cannot set the switch off.
    `Registry.get(KEY).setValue(false, …)` stores `false` and then drops it, because it equals the bundle default
    (`RegistryValue.kt:278-279`). Resolution then falls through to `System.getProperty(KEY)` (`:208`).
  - A probe under `-PlinkedEngine` printed `property=true before=true afterSetFalse=true isLinked=true`.
  - So `LuaLinkedSnapshotTest.testFlipRebuilds` and `testFlipDuringBuild` failed in the switch-on run (`expected
    not same`). They now run only in the switch-off suite: `build.gradle.kts` excludes them when `linkedEngine` is
    set (TYPE-25-05 Phase 5's switch-on bar).

### DR-16: linked snapshot invalidation
- **Question.** A snapshot that depends on `LuaLinkReadTracker` (design §3.5) and the target tracker: is it reused
  after an edit that leaves its keys' digests alone, and recomputed after one that bumps a key, or after a flip?
  `CachedValueBase.isDependencyOutOfDate` treating -1 as stale is read, not run.
- **Method.** TYPE-25-05 Phase 3's `LuaLinkedSnapshotTest` (requirements cases 11 to 14 and Gap 2.4's case), run
  before Phase 4.
- **Pass:** every row green, with each row's mutation red. **Fail:** the phase's fail actions; the story stops
  before Phase 4.
- **Result: pass.** Every row of `LuaLinkedSnapshotTest` is green, and each row's mutation turned its test red
  (TYPE-25-05's plan, Phase 3 result).

### DR-17: no nested builds on the corpus
- **Question.** With the switch on, does building one corpus file's snapshot build no other file's? Phase 4
  switches the cross-file reads design §3.7 names; this asks whether those are all the reads a build makes.
- **Method.** The switch-on MAINT-60 sweep (TYPE-25-05 Phase 5): `topDep` and `editTopDep` of every row.
- **Pass:** all empty. **Fail:** for each named `topDep`, the member's file is read alone in a throwaway test whose
  `LuaSnapshotBuildMeter.sink` prints the stack of a depth-1 record; the read it shows is routed through a door
  or `LuaCrossFileTypes`, and the sweep runs again. TYPE-25-05 does not merge until this passes.
- **Result: pass** (TYPE-25-05 Phase 5, at the story's head). Of the on sweep's 2026 rows, none has a `topDep` or an
  `editTopDep`, and every row's `builds` is 1. In the switch-off sweep at the same commit, 356 rows have one.

### DR-18: a deep file on a small stack
- **Question.** Does `LuaSummarizer.declarationsOf` overflow on a 128 KiB thread for 400 nested `do` blocks that
  the test thread parses and walks without overflow?
- **Method.** `LuaDeclPathsTest.testDeepFileHasNoPaths` with the catch removed must go red (TYPE-25-05 Phase 1).
- **Pass:** red without the catch, green with it, and the control green. **Fail:** double the nesting until the
  walk overflows, at most 6400 blocks, or halve the stack to 64 KiB; if the parser overflows first on the test
  thread, the guard is tested by a file whose overflow comes from the walk alone, found the same way.

### DR-19: source-location cost
- **Question.** What does Gap 2.2's lookup add to snapshot time under the switch?
- **Method.** The switch-on MAINT-60 sweep twice at one commit, once with `-PlinkedNoSources` (TYPE-25-05 Phase 5),
  comparing p99 cold, p99 edit and the miss count.
- **Pass:** each p99 within 10 ms of the no-sources run, and no more misses. **Fail:** the numbers are recorded
  here, and design §3.7's `sourceOf` is revisited before TYPE-25-06 turns the switch on by default. Neither outcome
  blocks TYPE-25-05's merge.
- **Result: fail on cold p99** (TYPE-25-05 Phase 5, at the story's head, one run each):

  | Run | p99 cold | p99 edit | misses |
  |---|---|---|---|
  | `-PlinkedEngine` | 481 ms | 263 ms | 70 |
  | `-PlinkedEngine -PlinkedNoSources` | 431 ms | 258 ms | 77 |

  - Cold p99 is 50 ms above the no-sources run, which is outside the bar. Edit p99 is within it (+5 ms), and
    misses are fewer (70 against 77).
  - Both runs give the same digest for all 2025 rows read `ok`.
  - No repeat run measured run-to-run spread, so the 50 ms is not separated from noise.
- **Decision** (TYPE-25-06): `sourceOf` stays. Every surface that shows a member's source (navigation, Quick
  Documentation) needs it, and its cost is inside the switch-on runs that TYPE-25-R-09 compares, twice each, in
  DR-11. If R-09 fails, the `-PlinkedNoSources` run separates this cost from the rest.

### DR-20: pre-gate triage
- **Question.** Which differences between the engines must be fixed before DR-11 can pass TYPE-25-R-05(b) and
  (c)?
- **Method.** At `1d374e67` (origin/main), on the libvirt builder. Evidence: `~/.cache/claude-scratch/type-25-06/evidence/`.
  - The switch-on unit suite: `test -PlinkedEngine --rerun --no-build-cache`. Its failures are grouped by cause
    from their messages and, where a message does not decide it, from a reduced fixture.
  - The differing files are TYPE-25-05 Phase 5's `digest_agreement.py` output over the off sweep and a switch-on
    MAINT-60 sweep at `1d374e67`: `compared=2026 equal=1372 share=0.6772`, 654 differing files. A throwaway probe
    (TYPE-25-05's trace method: copy the member into the fixture, read every differing file with the switch off,
    then on, in one JVM) dumped both engines' findings for all 654. Its digests equal the sweeps' for 653 of 654
    files (off) and 652 of 654 (on).
  - A sample of 20 of the 654, drawn by `Collections.shuffle(sorted list, java.util.Random(25))`, first 20. Each
    sample's differences were followed to source lines, and two reduced-fixture probes checked the causes the
    sample named. The draw is reproducible outside the JVM: a Python port of `java.util.Random`'s generator and of
    `Collections.shuffle` (the one TYPE-25-06 Phase 2's `link_parity.py` specifies) gives the Java sampler's first
    24 over the sorted 654-file list exactly, and over `p00` to `p09` with n = 3 gives `[p05, p02, p04]`; Python's
    own `random.Random(25).sample(population, 3)` gives `[p06, p00, p03]` and is not a substitute.
  - The link export sweep (`-PwithLinkSweep --tests '*LinkExportSweep*'`) with a throwaway dump of each
    engine-known mismatched path.
  - Throwaway prototypes of TYPE-25-06 S-1 and S-2, each reverted, as specified in that plan's Phase 1: the failing
    test classes they target under `-PlinkedEngine`, the reduced fixtures below, and a switch-on MAINT-60 sweep
    after each, compared with the same off sweep by `digest_agreement.py`.
  - The suite's 28 failures that messages did not decide, re-run with S-1 and S-2 applied and the switch's default set
    to `true` (no `-PlinkedEngine`), each traced through its test's fixture and assertion to a cause; with a probe
    for the switch and for argument counting (Results: the trace). `linked-suite-failures.tsv` in the evidence gives
    every failure its row of the table below.
- **Results: the switch-on suite.** `4197 tests completed, 121 failed, 4 skipped`. By cause:

  | Cause | Failures | Disposition (TYPE-25-06 plan) |
  |---|---|---|
  | Asserts recursive machinery that design §4.4 deletes (recording frames, lookups, pins, fingerprints, `materializeClass`, `LuaImplicitFields`, `LuaFileDeclarationScan`, a cancellation bomb keyed to the `doResolveType` frame) | 27 of 121 | each test pinned off in Phase 4; kept, rewritten or deleted per test in Phase 6 |
  | The `-PlinkedEngine` JVM cannot set the switch off (DR-15) | 3 of 121 | none: excluded already, or run switch-off |
  | No parameter optional (Gap 2.11) | 22 of 121 | S-1; the prototype turned all 22 green |
  | `countsArguments` not carried, so BUG-38's cross-file count never fires | 5 of 121 | S-3 |
  | Primitive conversion: `thread` and `userdata` become `unknown` (linked-wrong); `integer` against `number`, `table` against `{ }`, `void` against `unknown` (equivalent; `MemberEnumerationDestubTest.testAFileWithImplicitAssignmentsKeepsEveryMember` is a `table` against `{ }`) | 7 of 121 | S-4, and Phase 4's expectation updates |
  | A declared `@field` widened by writes, so a wrong field value is not reported, or a duplicate `@field` joined rather than last-wins (`testUnhostedDuplicateFieldInOneCommentIsLastWins`), or a `@field` joined with a same-named write in its class's own file (`MemberEnumerationMaterializationTest.testFirstWinsWithinAReceiver`, unverified; `MemberEnumerationDestubTest.testADeclaredFieldStillOutranksAnImplicitAssignment`; `LuaImplicitFieldsTest.testExplicitFieldTakesPrecedence`) | 8 of 121 | S-2; the prototype turned the first 5 green; the 3 named were not run with it. `testFirstWinsWithinAReceiver`'s `shared` assertion is BUG-163's, which makes it pass |
  | First write wins without a `@field`: receiver and `self` writes of one field joined (`LuaFileDeclarationScanTest.testFirstWriteWinsAcrossReceiverAndSelfWrites`, unverified) | 1 of 121 | BUG-162, which makes it pass |
  | Stale after an edit: the settled snapshot differs from a full rebuild | 3 of 121 | BUG-147. `LuaSourceChangeTrackerTest.testAMethodDeclaredLaterInAnotherFile_MAINT63_TC14_method` passes with BUG-163's fix (the later file's `function C.m()` is a class member and its PATCH_KEY entries are read). `LuaTypeDoorReadTest.testAChangedMethodSignatureRechecksTheReader_TC22` passes with BUG-147's fix (a STRUCT rendering carries an optional parameter, `paramTagged` and a declared field). `LuaIndexLookupTest.testLosingOneOfTwoDeclarationsRetypesTheCallback_MAINT69_TC11` passes with BUG-147's fix under Gap 2.13's decision (the lookup tracker for the lookups a linked build records) |
  | A bare stdlib `@class` (`package`) has no members, and neither does a stub class's project-declared method | 3 of 121 | BUG-148, closed with no change of its own: all 3 pass with the fixes of BUG-152 (a bare `@class` takes its global's fields) and BUG-163 (a class name's functions are members) |
  | A suffixed colon call `a.b:m()` does not resolve through the linked receiver | 1 of 121 | BUG-149, fixed: a chain step through a linked door's conversion passes a member with no source element (Gap 2.2) |
  | Member source elements: a `@field` member's is null, so it has no documentation; a method member's is its `LuaFuncDecl`, not inside its name | 7 of 121 | BUG-150, fixed: 6 pass. `LuaCatsStubAstParityTest.testSourceElementIsTagOnAstPathAndDeclOnStubPath` asserts the recursive engine's stub path (a host declaration, since a stub has no tag PSI), which the linked engine does not have: it gives the tag on both arms (Gap 2.2), an expectation for Phase 4 |
  | Generic limits of Gap 2.11: a bound, a generic base's arguments, a member that mentions a class generic | 8 of 121 | BUG-151, fixed: 7 pass. `ChainedCallResultTypeTest.testChainedMismatchStillReported` is not a generic limit: under the switch the chain types as `Node` and the mismatch is reported as `Missing required field 'proto'` (`ERROR`), which the test's `is not assignable` filter drops (BUG-151's trace); an expectation for Phase 4 |
  | A `@class` host local checked as a union: conformance case `assign-type-mismatch-030` moves `agree` to `false-report` | 1 of 121 | BUG-146, fixed: the shared graph flowed a `@class` local's initializer into its variable alongside the class (a one-file `---@class B: A` / `local b = a` reported under both engines); an initializer that is not a table constructor is now checked against the class and is not part of the local, as in LuaLS. `030`'s other cause, `a.__index = a` checking the host's own `{}` against the field's linked type, the exact class `A`, which requires `__index`, is BUG-165, fixed: a `@class` host local's table constructor is the class (BUG-558) and is not checked for missing fields wherever it flows, as LuaLS skips a class's bound table (the same report also fired with the switch off for a declared `---@field f A` and `a.f = a`) |
  | A library `@class` hosted on a global assignment has no class-door members, and loses its methods from completion (`LuaReceiverMemberDoorParityTest` union and inheritance, `MemberEnumerationMetamethodTest` global class, `MemberEnumerationGoldenTest` `wx\|class\|<none>`, and `MemberEnumerationMaterializationTest.testEveryLuaFileTypeRegistrationContributesMembers`, which gets `[]`) | 5 of 121 | BUG-152. With it, the union, inheritance and file-type tests pass; the metamethod test fails only at BUG-153's assertion, and the golden only at other rows' lines |
  | Instance colon completion offers a `fun`-typed field (`v:` offers `__add`; `MemberEnumerationMetamethodTest` local class) | 1 of 121 | BUG-153, open: traced to the recursive engine leaving every compound `@field` type (`fun(...)`, a union) undefined, so its `v:` omits `__add` because the field has no type; disposition for the supervisor (the bug's §4) |
  | A cross-file call through a `fun(...)`-typed member is arity-checked at `WARNING` (`LuaDotCallExplicitSelfTest.testColonCallOfParameterlessFunFieldIsSilent`; the probe below) | 1 of 121 | BUG-154, open: the same cause as BUG-153, the recursive engine's `fun(...)` field and `---@type fun(...)` member are undefined, so nothing is counted; disposition for the supervisor (the bug's §4) |
  | An empty-bodied method gets a `: nil` return hint (`LuaParameterInlayHintsTest.testUnionMethodParameterHints`) | 1 of 121 | BUG-155, fixed: the converter returned `VOID` for a function that declares and infers no return; it is `UNKNOWN` now (design §3.7, Conversion) |
  | A colon method with an optional parameter, passed where `string\|fun()` is declared, is reported: `fun(opts?) is not assignable to union fun() \| string` (`LuaDotCallExplicitSelfTest`'s dry-run case) | 1 of 121 | BUG-156, open: after S-1 only `HYPOTHESIS` findings remain, from the method's inferred return against `fun()`'s `void`; the recursive engine gives the same hypotheses for a declared `---@return table`; disposition for the supervisor (the bug's §4) |
  | Passes with the S-1 and S-2 prototypes together (`LuaMemberDemandHubTest` case05) | 1 of 121 | S-1, S-2 |
  | Equivalent: the same conflict reported at the same site with each union arm named (`LuaDotCallExplicitSelfTest` `testDotFunctionValueCalledWithSelfStillReports`, `testDotRedefinitionOfColonMemberStillReports`), one supertype set de-duplicated (`testUnhostedClassAccumulatesDuplicateSupertypes`), and a dot and a colon declaration of one member joined where the recursive engine takes the first in file order (`MemberEnumerationMaterializationTest.testDotColonCollisionResolvesToTheFirstDeclarationInFileOrder`; at run time the last assignment wins, so neither engine's single answer is the rule; BUG-162's first-write rule makes it pass) | 4 of 121 | Phase 4's expectation updates |
  | Engine-wrong: the global door no longer hoists `Shapes.nested.deep` (BUG-430; `testTheCompletionDoorReproducesTheGlobalDoorExceptForBug430`) | 1 of 121 | Phase 4's expectation updates |
  | Hypotheses only: the expected lists hold `HYPOTHESIS` findings the linked engine does not raise, or the reverse (`LuaAnnotatedClassDiagnosticsTest` both, `LuaMemberDemandHubTest` case02 and case03, `LuaTableGuardComplementTest`) | 5 of 121 | Phase 4's expectation updates |
  | A measurement of the checker moved, no finding: graph closure size (`LuaMemberDemandHubTest` case01 `[1231, 2431, 4831]` against `[984, 1944, 3864]`, its ratio and ceiling bounds still holding; case07 61 against 48) and READ re-derivations (`LuaTypeGraphRootResolutionBudgetTest` 809 against a budget of 700) | 3 of 121 | Phase 4's expectation updates, with TYPE-25-R-09 as the cost gate |
  | Type goldens: changed type hashes, `HYPOTHESIS` messages (`nil \| number` after S-1), and `ERROR`s the recursive engine misses on a declared `fun` field (`fieldFunction`, `declaredFieldNil`: `k:run('x')` against `n: number`, engine-wrong) | 2 of 121 | Phase 4's golden re-record, every changed line classified |

  The machinery row's 27 tests, by class (pinned in Phase 4):
  - `LuaFileDeclarationScanTest`: , `testCallersReadTheMemoInsteadOfWalking`
  - `LuaIndexLookupPinnedTest`: , `testAReplayedPinnedLookupIsRetakenOnce_MAINT69_TC12`
  - `LuaIndexLookupTest`: , `testABodyEditKeepsAReaderThatDidNotRecordTheFile_MAINT69_TC1`, `testANewMethodInAnAlreadyAnsweringFileRetypesTheCall_MAINT69_TC10`, `testAMethodDeclaredInANewAnsweringFileRetypesTheCall_MAINT69_TC4`
  - `LuaSourceChangeTrackerTest`: , `testAnEditToAnUnconsumedFileKeepsTheSnapshot_MAINT63_TC1`, `testASourceOfAPendingFrameRebuildsTheReader_MAINT63_TC5`
  - `LuaTypeDoorReadPinnedTest`: , `testANewlyAnsweringFileOfAReplayedLookupIsARawSource_TC23`
  - `LuaTypeDoorReadTest`: , `testABodyEditToTheClassFileKeepsTheReader_TC1`
  - `LuaTypeManagerRecordingTest`: , `testAMemoizedTypeReplaysItsSourcesIntoALaterBuild`, `testAMemoizedAbsenceReplaysAsAnAbsence`, `testAModuleThatResolvesToNothingIsRecordedAsAnAbsence`, `testAGlobalNothingDeclaresIsRecordedAsAnAbsence`, `testAGlobalOnlyALibraryAnswersIsRecordedAsRescued`, `testResolvingAModuleRecordsTheFileItWasReadFrom`, `testResolvingAGlobalRecordsTheFileItWasReadFrom`
  - `MemberEnumerationDestubTest`: , `testAFieldOnlyDeclaringFileIsNeverParsed`
  - `MemberEnumerationMaterializationTest`: , `testMaterializationWorkDoesNotMoveWhenUnrelatedContentIsAdded`
  - `TestLuaTypeEngineSafety`: , `testResolveTypeRethrowsProcessCanceledUnlogged`
  - `TypeElevenDr07LazyReferenceProbeTest`: , `testTheReferenceIsAlreadyForcedWhenSomethingReadItFirst`, `testTheReferenceIsFlattenedInsideTheFrameWhenNothingForcedItFirst`
  - `TypeElevenDr14InProgressTest`: , `testTheInProgressFixtureIsRejectedByTheRescuedGlobalAndNotByAnAbsence`
  - `TypeElevenDumbModeDecisionTest`: , `testTheSameShapeOfFileBuiltSmartRecordsItsSource`
  - `TypeElevenGenerationSignalTest`: , `testTheProviderHandsEveryDependencyToTheResultItCreates`
  - `TypeElevenIncompleteFrameDecisionTest`: , `testAMutualLibraryCycleRecordsAnInProgressHit`, `testAWarmNestedSnapshotReplaysItsFrameIntoTheBuildThatAskedForIt`
  - `TypeElevenWarmSignalMechanismTest`: , `testAColdNestedBuildLeavesTheOuterFrameExactlyTheUnion`

- **Results: the 654 differing files.** 356 of 654 differ in a user-visible finding; 298 of 654 differ only in
  `HYPOTHESIS` findings, which no inspection reports (`LuaTypeGraph.kt:1615`). The visible differences are 3313
  findings only under the linked engine and 371 only under the recursive one. The linked-only ones, by message:
  missing required field 1097, arity 1029, a union that contains the target type (`X | T is not assignable to T`)
  405, `nil value is not assignable` 260, other assignability 522.
- **Results: the sample, 20 of 654**, one class per file by the cause of its visible differences:

  | Class | Files | Traced to |
  |---|---|---|
  | No parameter optional (Gap 2.11) | 6 of 20 | S01 `Sphere:dumpVariables`' `context string?` (opensmce `Game/Sphere.lua:674-677`); S15 `utils.set_gauge`'s `labels …?` (tntmetrics `metrics/utils.lua:6-13`); S17 `table.insert`'s `pos?` and `table.concat`'s `sep?` (bundled `lua-5.1/table.lua:29-45`); S12, S14, S16 are library calls with too few arguments whose definition-library signature was not opened, and which agree with S-1 applied (below) |
  | A declared `@field` widened by writes, or a function field joined with its assignment | 4 of 20 | S04 (blinkcmp `sources/lib/queue.lua:3-18`), S06 (prism `levelstate.lua:4`, `:75`), S11 (blinkcmp `completion/list.lua`), S19 (prism `core/object.lua`) |
  | A `@class` host local whose initializer is a base-class value is checked as the union | 1 of 20 | S03: `local M = component.create("progress")` under `---@class druid.progress: druid.component` (druid `extended/progress.lua:26`), whose callee declares `---@return druid.component` (`component.lua:396`); `return self` against `---@return druid.progress` then fails |
  | BUG-138 | 1 of 20 | S02: `text.ended_lines`' `---@return string[]` follows a `--` line (differ `util/text.lua:72-75`), so the linked summary has no declared return |
  | The recursive engine is wrong | 1 of 20 | S09: `self.shaderStack = {}` into `love.Shader[]` (opensmce `Display.lua:18`) is reported only by the recursive engine |
  | Not traced | 1 of 20 | S08: missing fields on a table filled by dynamic keys (factoryplanner `util/preferences.lua:57`) |
  | Hypotheses only | 6 of 20 | S00, S05, S07, S10, S13, S18 |

- **Reduced fixtures** (both engines in one JVM, findings off then on):
  - `m.lua` = `local M = {}` / `---@param t? table` / `function M.g(t) end` / `return M`, called `m.g(nil)` and
    `m.g()`: off `[]`; on `[L2 ERROR nil value is not assignable to { ... }, L3 WARNING Too few arguments: expected
    at least 1, got 0]`.
  - `component.lua` declaring `---@param name string|nil` / `---@return Component` on `C.create`, and `main.lua` =
    `---@class Progress: Component` / `local M = component.create('p')` / `---@return Progress` /
    `function M:fill() return self end`: off has one hypothesis; on adds `L5 ERROR Component | Progress is not
    assignable to Progress`.
  - blinkcmp `queue.lua` alone: off `L18 ERROR Missing required field 'id'`; on adds `destroy`,
    `get_cached_completions`, `get_completions`, `new`, `on_completions_callback` and `providers` at `L18`, and
    `Too many arguments: expected at most 0, got 2` at `.on_completions_callback`.
  - `m.lua` = `function M.f(a, b, c) return a, b, c end` (no tags), called `m.f(1, 2)`: on adds `HYPOTHESIS Too few
    arguments`, off nothing. A hypothesis, so outside (b).
  - Two fixtures did not reproduce a sample's cause and are not evidence for any class: a `@type` class with a
    `fun` field and an empty constructor (same finding both ways), and a cross-file declared `@return string[]`
    without a `--` line (no finding either way).
- **Results: prototypes.**
  - S-1 alone, the target classes and `net.internetisalie.lunar.type.link`: `346 tests completed, 22 failed`, down
    from 44 in those classes; every optional-parameter failure and every `type.link` test passed.
  - S-1 and S-2, the field and member classes and `net.internetisalie.lunar.type.link`: `242 tests completed, 11
    failed`. The four declared-field failures and `testUnhostedDuplicateFieldInOneCommentIsLastWins` pass; the 11
    fall in the table's BUG-150, BUG-151, BUG-152, BUG-153, hypotheses-only and golden rows. A format change under an unchanged
    `LuaSummaryIndex` version failed 85 of these with `IndexOutOfBoundsException` in `LuaSummaryNodesCodec.readTable`:
    the builder's test sandbox keeps the summary index between runs, so the version bump is load-bearing.
  - `queue.lua` alone with S-1 and S-2: on gives `Missing required field` for `id` and `providers` only, against
    off's `id`. The summary half of S-2 alone (no `classMember` restriction) changed nothing there.
  - Switch-on MAINT-60 sweeps against the same off sweep:

    | Applied | `digest_agreement.py` | p99 cold | p99 edit | misses |
    |---|---|---|---|---|
    | nothing | `compared=2026 equal=1372 share=0.6772` | 305 ms | 259 ms | 55 |
    | S-1 | `compared=2026 equal=1478 share=0.7295` | 351 ms | 283 ms | 60 |
    | S-1 and S-2's summary half | `compared=2026 equal=1478 share=0.7295` | 302 ms | 258 ms | 60 |
    | S-1 and S-2 | `compared=2026 equal=1481 share=0.7310` | 318 ms | 259 ms | 50 |

    S-2's summary half moved 55 digests, none of them to or from agreement, and the whole of S-2 made 3 more files
    agree: a file differs while any one of its findings does, so a fix shows in this share only in the files where
    it was the last difference. TYPE-25-R-05(b) samples findings, not files, for this reason. S-1 made 4 of the 20 sampled files agree:
    S12, S14 and S16, the library calls whose signatures were not opened, and S15. S01 and S17 still differ, in findings not traced further. The p99 spread between runs of
    one engine is as large as any difference between them, which is why TYPE-25-R-09 compares two pairs.
- **Results: the trace** (S-1 and S-2 applied, default `true`, `121 tests completed, 28 failed` over the classes
  that held the 28; each test's row is above). A throwaway probe in the same run, two files each, both engines in one
  JVM, findings off then on:
  - Default `true`, then `Registry.get(LuaTypeEngineSwitch.KEY).setValue(false, testRootDisposable)`:
    `before=true afterSetFalse=false registry=false`. With no system property, setting `false` holds.
  - `lib.lua` = `---@type fun(a: number)` / `g = function(a) end`; `main.lua` = `g()` / `g(1, 2)`: off `[]`, on `[]`.
  - `lib2.lua` = `local M = {}` / `---@type fun(a: number)` / `M.f = function(a) end` / `return M`; `main.lua` =
    `local M = require('lib2')` / `M.f()` / `M.f(1, 2)`: off `[]`; on `[L2 WARNING Too few arguments: expected at
    least 1, got 0, L3 WARNING Too many arguments: expected at most 1, got 2]`. The same with no prototype applied
    (HEAD): identical. This is BUG-154.
  - `lib3.lua` = `---@param a number` / `function h(a) end`; `main.lua` = `h()` / `h(1, 2)`: off `[L1 WARNING Too few
    arguments: expected at least 1, got 0, L2 WARNING Too many arguments: expected at most 1, got 2]`; on `[]`. This
    is S-3's case.
- **Results: the switch-on sweep's misses** (`on/verdict.txt`, `misses 55`, `release HOLD`), by the item each row of
  `on/ranked.tsv` names: MAINT-68 38 (own build), MAINT-70 10 (edit cascade), MAINT-62 3 (reach), BUG-96 2 and
  BUG-126 2 (own build); 55 of 55 attributed, none to TYPE-25. TYPE-25-R-12 is therefore reported, not gated.
- **Results: corpus findings** (TYPE-25-R-05(c)'s population). `test -PwithCorpus --rerun --no-build-cache --tests
  '*Corpus*'` at `1d374e67`, with the switch off (`6 tests completed`, passed) and with `-PlinkedEngine` (`5 failed`,
  the five members' ratchets), `build/corpus-findings/` kept after each; findings compared per member as a multiset
  on `(rule, path, line, column, message)`, each repeated `count` times (`corpus-changes.tsv` in the evidence).
  969 findings differ: 55 only with the switch off, 914 only with it on. By rule, on-only:
  `LuaTypeAssignability` 750, `LuaReturnTypeMismatch` 136, `LuaSuspiciousConcatenation` 28; off-only:
  `LuaSuspiciousConcatenation` 32, `LuaTypeAssignability` 18, `LuaReturnTypeMismatch` 4, `LuaShadowingVariable` 1.
  By member: lazynvim 561, penlight 282, luarocks 111, zerobrane 11, luacheck 4. No row has a rule outside
  `inspection.*`. lazynvim's committed `unresolvedRequires=6` reads 4 under both engines, so the committed baseline
  is stale there, not engine-dependent. This is before the Phase 1 fixes and the prerequisite bugs; it is far above
  60 either way, so R-05(c) samples 60, as (b) does.
- **Results: exports.** `engineKnownPaths=23042 engineKnownEqual=21348`, coverage 0.9265, 1694 mismatched paths.
  653 of them are prism paths ending in `release`, `type` or `typeOf`, `love.Object`'s methods credited to prism's
  `Object` by the recursive engine (BUG-136, engine-wrong by DR-02's trace). R-05(a) needs an exclusion of 571
  paths, which a sample of 200 gives only with 81 or more engine-wrong (the Wilson lower bound at 81 of 200 is
  0.3394, and floor(1694 × 0.3394) = 574). The BUG-136 share alone, 653 of 1694, projects 77 of 200; DR-02 found
  8 of 44 engine-wrong outside its clusters. So (a) is projected to pass only through engine-wrong paths outside
  BUG-136: a projection, not a measurement.
- **Verdict.** Every failure has a row above; nothing is untraced.
  - Fixed in TYPE-25-06 Phase 1, before DR-11: S-1 (optional parameters), S-2 (declared fields), S-3
    (`countsArguments`), S-4 (builtin classes). S-1 and S-2 are prototyped above; S-3 and S-4 are specified from the
    failing tests' messages, the probe above and the code they name.
  - Fixed before DR-11 by their own bugs, each changing a finding or an R-07 surface: BUG-137, BUG-138, and
    BUG-146 to BUG-156, each reproduced by the tests named in its row above. BUG-152 shares the cause of
    BUG-148's `package` case (a bare `@class` on a file's first statement), and BUG-163 that of its stub-class case.

### DR-21: a declaring file does not want its class functions
- **Question.** BUG-163 gave every summary `pg:string` and every class `pg:<class>`, including the file that
  declares the class on its own table. After that, snabb's largest SCC went from 26 to 44 files and ldoc's from 3 to
  6, and link times rose. Which want merges the SCCs, and is the rise real?
- **Method.** `LuaLinkExportSweepTest` (`-PwithLinkSweep`) on telescope, blinkcmp, ldoc and snabb, on the libvirt
  builder. Sides alternate run by run. sim-app's corretto-25 worker stayed under 1% CPU in every run, and load was
  1.9 to 4.9 on 4 cores. A throwaway probe lists each largest SCC's files, and each wanted key with an owner in the
  same SCC. Sides:
  - H: the commit;
  - P: H with BUG-163's `pg:` wants removed and `classFunctions` / `classFunctionNames` answering empty, with no
    off-edge reads;
  - N: H with the universal `pg:string` replaced by a want per member name read;
  - F: the fix below.
  Evidence: `~/.cache/claude-scratch/lunar/bug-164/`.
- **Results: the rise is real.** At `7435c7dc`, in six runs P, H, P, H, P, H, every H run was slower than every P
  run on telescope and blinkcmp, in both orders. Link ms, median (spread), URL / reverse order:

  | Member | P | H |
  |---|---|---|
  | telescope | 3362 (263) / 2574 (108) | 3838 (1173) / 2934 (213) |
  | blinkcmp | 2591 (133) / 2423 (111) | 2791 (382) / 2602 (51) |

- **Results: the cause is the declaring file's want.** At H, and at N, the probe finds no `pg:string` edge inside
  either SCC.
  - snabb's 44 files are the builder's `/usr/local/share/lua/5.1` busted, cliargs and penlight files with the
    luajit-2.1 stdlib stubs. No `src/core` file is in it, although BUG-164's report named `core/lib.lua`.
  - The cycle closes through `pg:table`, `pg:_G` and `pg:package`. The stubs declare `---@class table`, `_G` and
    `package` on their own tables, so they wanted every file patching those names: `pl/compat.lua`, `pl/app.lua`,
    cliargs's `parser.lua`, and busted's `runner.lua` and `helper_loader.lua`. Each of those reaches the stubs again
    through `c:string` and `g:` wants.
  - ldoc's 6 are closed by `builtin.lua`'s `pg:_G` into `markdown.lua`.
  - N, at `7435c7dc`, three runs per side in the order H, N, P, left snabb at 44, ldoc at 6 and telescope at H's
    time.
- **Results: the fix.** F: a table's own `className = n` wants `c:n` and `pc:n`, not `pg:n`, in every summary, not
  only definition libraries. `Field(b, k)` and `MethodCall(r, k, …)` want `pf:k`, the owners of a
  `function name.k()` on any undeclared name; `classFunctions(n, k)` reads the owners of `pf:k`. A class query links
  every `pg:n` owner (`LuaLinkSession.linkClass`), since enumeration cannot want by name. The universal `pg:string`
  goes too, since `pf:` covers it. At `8b42ca7e`, twelve runs alternating H and F:

  | Member | H | F | Largest SCC H / F |
  |---|---|---|---|
  | telescope | 3680 (424) / 2659 (210) | 3729 (128) / 2710 (325) | 190 / 190 |
  | blinkcmp | 2658 (309) / 2494 (289) | 2688 (155) / 2606 (165) | 233 / 233 |
  | snabb | 82 (16) / 87 (27) | 83 (114) / 78 (14) | 44 / **26** |
  | ldoc | 23 (5) / 19 (4) | 23 (5) / 19 (8) | 6 / **3** |

  Off-edge reads stay at 0, and SCC counts return to P's (snabb 30, ldoc 36). The `net.internetisalie.lunar.type.*`
  tests are green, BUG-152's, BUG-162's and BUG-163's among them.
- **Results: what costs telescope and blinkcmp.** F does not recover the rise, so one profiling pass, not repeated,
  timed one session's export of every selected file, twice, under F and under P.
  - Want keys over the linked files: telescope 4978 (P) against 9949 (F), blinkcmp 5726 against 11003. The new ones
    are `pg:<class>` from `ClassRef` (about 1700) and `pf:` (about 3200).
  - Second pass, P against F: the closure walks took 314 against 339 ms on telescope and 396 against 610 ms on
    blinkcmp. `owners` calls took about 333 against 375 ms on telescope (`pg:` 31889 against 69139 calls; `pf:` 76485
    calls, 38 ms) and 374 against 524 ms on blinkcmp. Index lookups of new keys took 30 to 100 ms.
  - `classFunctions` took 0 to 11 ms on every member.
  - So the remaining cost is the closure walk recomputing every reached file's wants and resolving each key's owners
    in each of the 20-odd walks per session, not R3's scans. The memoised `owners` path costs about 3 µs a call.
    Not pursued further.
- **Verdict.** A declaring file does not need the functions patched onto its class, whether or not it is a library.
  BUG-164 ships F. The link-time rise since BUG-163 is the cost of the extra want keys in the closure walk, unresolved.

## Technical Debt & Future Work
- **TBD: dynamic `require(expr)`.** A hole with no module name stays unknown (design §3.6). Resolving
  constant-folded names (`require(prefix .. "x")` with a local string `prefix`) is a later item if the
  dynamic-require paths that remain in DR-02 justify it.
- **TBD: multiple returns past the first.** The summary keeps every return slot, but the prototypes
  compared only the first.

## See Also
- [requirements.md](requirements.md), [design.md](design.md), [implementation-plan.md](implementation-plan.md)
- MAINT-71 risks, the source of the base cold runs:
  [../../maint/71-inferred-read-fan-out/risks-and-gaps.md](../../maint/71-inferred-read-fan-out/risks-and-gaps.md)
