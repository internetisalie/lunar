---
id: "TYPE-23-RISKS"
title: "Risks & Gaps"
type: "risk"
parent_id: "TYPE-23"
folders:
  - "[[features/type/23-summary-link-spike/requirements|requirements]]"
---

# TYPE-23: Risks & Gaps

## Verdict of the spike
**Do not plan a redesign.** The stop rule needs all three conditions to hold, and coverage does not.

| Condition | Result | Held |
|---|---|---|
| Coverage is high (Q1) | 52.3% of the engine's known export paths are matched by the linked export (DR-02) | no |
| Linking is far cheaper than nested builds (Q2) | the whole corpus indexes in 1.05 s and links in 1.72 s, against 68.7 s and 67.5 s of base cold builds. factoryplanner's 65-file SCC links in 155 ms (DR-03) | yes |
| Most edits leave summaries unchanged (Q3) | 2025 of 2026 sweep edits leave the edited summary unchanged, and none changes another file's summary. Of 1249 export edits, 111 change another file's summary (DR-04) | yes |

The coverage misses come mostly from what this indexer cannot see, not from the link model:
- class members declared outside the class's table;
- library and outside-member globals;
- dynamic requires;
- linking stopped by the budget.

The two controls pass (DR-01). The linked answer inside a `require` cycle does not depend on which file
is read first, and today's engine does depend on it.

The cost and stability results are strong enough to justify reopening this, but only behind an indexer
that reaches engine parity on classes and libraries. That indexer is most of the engine's work, so the
spike closes here.

The linker also exports 9667 paths that the engine's export lacks. They are fields that a module assigns
after constructing its table (DR-05). That is an engine gap, not a coverage gain, and it is recorded
separately from this verdict.

## Critical Risks

### Risk 1.1: Coverage depends on an indexer as rich as the engine
- **Impact**: a link model is only as good as its summaries. The largest miss bucket, 7524 paths, is
  class members the engine finds and the summary does not. Next come 2259 paths under parents the
  summary lacks, and 1384 lost to the link budget (DR-02).
- **Likelihood**: certain for any redesign. Reaching parity means re-implementing the engine's class
  model, its annotation forms and its library stubs inside the indexer.
- **Mitigation**: none inside this spike.

### Risk 1.2: Export edits do fan out, and most where cycles live
- **Impact**: 111 of 1249 export edits change at least one other file's linked summary. Most are in
  prism (28), opensmce (25) and factoryplanner (18, of which 15 change two other files). The sweep's own
  edit, a statement inside a function body, cannot change a summary by construction, so Q3's 2025 of
  2026 is an upper bound on stability, not a measurement of it (DR-04).
- **Likelihood**: certain for real edits to exported shapes.
- **Mitigation**: a summary-diff cutoff stops propagation at the first file whose summary is unchanged.
  It was not measured, because relinking here is whole-member.

## Design Gaps

### Gap 2.1: The engine's export omits fields assigned after construction
For `local D = {}; D.name = "s"; function D.f() return 1 end; return D`, `getModuleType` returns an empty
table, and in a requiring file `d.name` and `d.f()` are undefined. The AST was loaded, so this is the
live path, not the stub path. The linker exports `name: string`, `f: fn`, `f(): number`. Across the
corpus, 9667 paths are in the bucket where the linker has the path and the engine has the parent table
but not the path (DR-05).

Filed as [[BUG-131]], to be confirmed against `resolveModule`.

## Pre-Implementation De-risking Tasks
Every run is `test -PwithSummaryLink --rerun --no-build-cache --tests *SummaryLinkSpikeTest*` on the
libvirt builder, run from the worktree at `1b3d2dc1` with the prototype applied as an uncommitted edit.
The prototype has three parts:
- an indexer and linker in `SummaryLink.kt`;
- a test with one method per corpus member, plus the controls;
- a Gradle gate.

It is kept at `~/.cache/claude-scratch/type-23/prototype/`, as `prototype.diff` and the two Kotlin files.
Each run's `summary-link.jsonl`, `examples.txt`, `sccs.txt` and `controls.txt` are under
`~/.cache/claude-scratch/type-23/out<N>/`. None of this is committed. The figures below are from run 4,
which covers all 35 members and 2026 files.

Base cold totals come from MAINT-71's `base1` and `base2` sweeps
(`~/.cache/claude-scratch/maint-71/runs/`).

**The prototype.**
- **Index** walks one file's PSI with no cross-file resolution. It produces symbolic types:
  - primitives, tables with named fields, functions with their returns, class references and unions;
  - named holes for `require(m)`, a global, a field of a hole, and a call of a hole;
  - patches, which record writes into another file's table.
- **Link** builds strongly connected components over three kinds of edge: `require` edges, global-use
  edges, and patch edges. It iterates each SCC to a fixpoint, capped at 10 iterations. It then
  materialises each export to depth 4, under a 100k-step budget.
- **Compare** renders each export to depth 2 as kinds. The paths are the return (`R`), its fields
  (`R.f`), call results (`R.f()`) and declared globals (`G:name`). Each path is compared with the
  engine's `getModuleType` and global types, read after loading the file's AST.

| ID | Action | Resolves | Status |
|----|--------|----------|--------|
| DR-01 | Controls: non-cycle require, BUG-102 §1.3 cycle | soundness of the comparison | done: pass |
| DR-02 | Coverage over the corpus | Q1 | done: 52.3% |
| DR-03 | Index and link cost | Q2 | done: far cheaper |
| DR-04 | Re-index and relink after each sweep edit, and after an export edit | Q3 | done: stable, with fan-out |
| DR-05 | Engine export probe | Gap 2.1 | done |

### DR-01: controls
- **Non-cycle require.** `c.lua` and `d.lua` export constructor-literal tables. The linked export
  equals the engine's on every path:
  - `c.lua`: `R`, `R.name`, `R.f`, `R.f()`, `R.n`, `R.k`;
  - `d.lua`: `R`, `R.name`, `R.f`, `R.f()`.
- **BUG-102 §1.3 cycle** (`a.lua` and `b.lua` require each other and read `other.name`).

  | Read first | Engine findings | Engine's `other.name` | Linked `other.name` |
  |---|---|---|---|
  | `a.lua` | a=2, b=0 | a: string, b: ? | string, in both files |
  | `b.lua` | b=2, a=0 | b: string, a: ? | string, in both files |

  The link forms one SCC of 2 files and converges in 2 iterations. Linking the members in forward and
  in reverse order gives identical exports.

### DR-02: coverage (Q1)
| Measure | Equal | Of | Share |
|---|---|---|---|
| Engine paths with a known type | 12056 | 23040 | 52.3% |
| All engine paths, unknown counted equal when both are unknown | 16776 | 33261 | 50.4% |
| Union of engine and linked paths | 16776 | 44905 | 37.4% |
| Module return kind | 1949 | 2026 | 96.2% |
| Module return kind, engine known | 1602 | 2026 | 79.1% |

Engine-known coverage by member:

| Coverage | Members |
|---|---|
| 0.95 or more | luals 0.99, omniinv, rampant, facc, somewm, restyhttp, pokisample, lnko (1.00), ldoc 0.98, kong 0.97, factoryplanner 0.96, apisix 0.95, tntcrud 0.95 |
| 0.80 to 0.94 | awesome 0.94, differ 0.90, monarch 0.88, tntmetrics 0.86, telescope 0.84, inngest 0.84, ljtk 0.82 |
| 0.50 to 0.79 | fallo 0.76, kristal 0.69, bullmq 0.69, gitsigns 0.66, snabb 0.65, opensmce 0.63, tntqueue 0.61, blinkcmp 0.59, beequeue 0.50 |
| below 0.50 | lain 0.38, lde 0.36, druid 0.31, prism 0.26 |
| no engine-known path | weakauras, ouf |

The members with the most paths, kristal, prism, opensmce and druid, are all at 0.69 or below, so they
pull the corpus share down.

Mismatch buckets over the union of paths. A bucket is named for which side has the path. When the path
is missing on one side, the bucket names what that side has at the parent path. A bucket for a path
both sides have names how the two answers differ.

| Bucket | Paths | Where, and why |
|---|---|---|
| only in linked, engine parent is a table | 9667 | fields assigned after construction (Gap 2.1, DR-05) |
| only in engine, linked parent is a class | 7524 | class members the summary does not attach, for example prism's `Object:extend` classes, gitsigns `R._get_cmd_func`, and telescope `R.Window` |
| only in engine, linked parent absent | 2259 | follows from the row above, one level deeper |
| only in linked, engine parent absent | 1773 | follows from the first row, one level deeper |
| only in engine, linked parent unknown: budget | 1384 | materialisation budget: prism 1088, opensmce 296 |
| engine unknown, linked known | 1314 | annotation returns such as fallo `R.unwrap()` = `class:T`, and global state tables |
| only in engine, linked parent unknown: missing field | 810 | a field read from a linked table that lacks it |
| linked unknown: budget | 412 | as for budget above |
| only in engine, linked parent unknown: complex annotation | 409 | generics, `fun(...)` returns, and table literals in annotations |
| only in engine, linked parent unknown: dynamic require | 334 | `require(expr)` |
| only in engine, linked parent unknown: external require | 324 | modules outside the member (lde) and library modules |
| linked unknown: complex annotation | 213 | as for complex annotation above |
| only in engine, linked parent is a table | 191 | not classified; mostly awesome (83) and tntqueue (38) |
| linked unknown: external global | 179 | library globals and globals defined outside the member: kristal 75, opensmce 52 |
| linked unknown: recursive | 151 | self-referential definitions cut by the recursion guard |
| only in engine, linked parent unknown: external global | 141 | as for external global above; lain 75 |
| only in engine, linked parent unknown: parameter | 124 | returns that depend on an unannotated parameter |
| both known: union against single kind | 113 | for example fallo `R.ok`: engine `fn`, linked `boolean|fn` |
| other buckets, each below 111 | 646 | parameter, dynamic index, loop variable, multiple returns, class against table (55), differing returns (29), differing kinds (17) |

### DR-03: cost (Q2)
| Measure | Run 4 |
|---|---|
| Index, whole corpus | 1055 ms |
| Link, whole corpus | 1717 ms: 709 ms resolving module names, 1008 ms materialising |
| Base cold build, whole corpus (`base1`, `base2`) | 68705 ms, 67473 ms |
| factoryplanner: largest SCC | 65 files, 6 iterations, 155 ms |
| factoryplanner: member index and link | 82 ms and 175 ms, against base cold 7118 ms and 5854 ms |
| Slowest member link | opensmce, 460 ms (largest SCC 4 files, 58 ms) |
| SCCs hitting the 10-iteration cap | 0 |

factoryplanner's 65-file SCC exists only with global edges. Over `require` edges alone its largest SCC
is one file. Parsing is not included in these figures: it is 15.3 s over the corpus, and the base cold
figures include it.

### DR-04: stability (Q3)
- **Sweep edit.** `local _ = 0; ` is inserted at the start of the last function body, as in the MAINT-60
  sweep. 2025 of 2026 edits leave the edited file's linked summary unchanged; the one change is in
  telescope. No edit changes another file's summary. Re-indexing all 2026 edited files takes 1.24 s.
- **Export edit.** `<name>.__t23 = 0; ` is inserted before a top-level `return <name>`, on the 1249 files
  of that shape. 1151 change the edited file's summary. 111 change at least one other file's summary:

  | Member | Edits | Edits changing others |
  |---|---|---|
  | prism | 78 | 28 |
  | opensmce | 123 | 25 |
  | factoryplanner | 67 | 18 (15 of them change 2 files) |
  | kristal | 50 | 10 |
  | awesome | 12 | 10 |
  | druid | 43 | 7 |
  | blinkcmp | 95 | 4 |
  | somewm | 51 | 3 |
  | tntmetrics | 13 | 2 |
  | luals, telescope, gitsigns, tntcrud | | 1 each |

- **Relink cost.** Each edit relinks the whole member, at a mean of 46 ms per edit and 93.2 s in total.
  Most of that time re-resolves module names. An incremental relink was not built.

### DR-05: engine export probe
A file of shape `local D = {}; D.name = "s"; function D.f() return 1 end; return D` gives these results:
- `getModuleType` is `{ }` with the AST loaded;
- a requiring file sees `d.name` and `d.f()` as undefined;
- the linked export is `name: string`, `f: fn`, `f(): number`.

The constructor-literal form of the same module, `return { name = "s", f = function() return 1 end }`,
agrees on every path (DR-01). See Gap 2.1.

## Not Established
- **Class coverage.** The summary merges partial `@class` tables by name. It does not attach members
  that are inherited (`@class A : B`), added through `Object:extend`, or declared as
  `function Class:method` on a value whose class comes from a call. Why each of the 7524 class-member
  misses happens is not established beyond the examples above.
- **Library and outside-member modules and globals.** These are holes with no summary. No
  standard-library or definition-library summaries were built, so every such read is unknown.
- **The SCC graph is approximate.** Class merges across files are not edges. The order of globals and
  patches within an SCC is approximate. Iteration count and convergence inside larger SCCs are measured
  only on this graph.
- **The comparison uses kinds at depth 2.** Field types inside classes, function parameter types and
  generic instantiation are not compared. Equal kinds do not mean equal types.
- **The engine side depends on AST state.** `getModuleType` returns the stub's exported type when the
  AST is not loaded (BUG-398). Every comparison here loads the AST first, so the stub path is not
  measured.
- **Incremental relink.** Q3 measured whether summaries change, not the cost of an incremental relink
  with a summary-diff cutoff.
- **Q3 stability on real edits.** The sweep's edit cannot change a summary by construction. The export
  edit is one synthetic shape, not a sample of real edits.
- **Constructs the indexer treats as opaque.** Each of these reads as unknown:
  - dynamic indexing;
  - `require` of an expression;
  - varargs;
  - returns past the first value;
  - `__index` and other metatable semantics, beyond `setmetatable` returning its first argument;
  - tables built in loops;
  - returns that depend on an unannotated parameter.

## Technical Debt & Future Work
If the link shape is reopened, there are two prerequisites:
- an indexer at engine parity on classes and annotation forms;
- summaries for the standard library and definition libraries.

After that, measure coverage again, and measure the cost of an incremental relink with a summary-diff
cutoff on the export edit.

## See Also
- Requirements: [requirements.md](requirements.md)
- MAINT-67 risks DR-02, the upper bound in the requirements:
  [../../maint/67-edit-fan-out/risks-and-gaps.md](../../maint/67-edit-fan-out/risks-and-gaps.md)
- MAINT-71 risks, the source of the base cold runs:
  [../../maint/71-inferred-read-fan-out/risks-and-gaps.md](../../maint/71-inferred-read-fan-out/risks-and-gaps.md)
