---
id: "TYPE-24-RISKS"
title: "Risks & Gaps"
type: "risk"
parent_id: "TYPE-24"
folders:
  - "[[features/type/24-summary-class-coverage/requirements|requirements]]"
---

# TYPE-24: Risks & Gaps

## Verdict of the spike
**The stop rule is met, narrowly. Plan an index-then-link redesign, but gate it on the three risks
below.**

| Condition | Result | Held |
|---|---|---|
| Q2 coverage is 90% or more | 91.6% of engine-known export paths, after excluding paths where the engine is wrong. The range is 90.8% to 92.9% (DR-03) | yes, by 0.8 points at the low end |
| The remaining misses are in nameable, fixable buckets | every remaining miss has a named bucket. The two largest need generic instantiation (638 paths) and summaries for library types (about 220 paths plus 301 outside-member globals) (DR-02) | yes, but the fixes are engine-parity work |
| Q3 stays far below cold build cost | the whole corpus indexes in 2.0 to 2.1 s and links in 4.5 to 5.9 s, against 68 s of base cold builds. druid alone links in 2.1 to 3.5 s, against its 4.6 s cold build (DR-04) | yes in total, no for druid |

With class members attached, Q1 rises from 52.3% to 86.4%. The class-member bucket shrinks from 7524
to 868 paths, and the link budget is no longer hit anywhere (DR-02). Of the 3144 remaining engine-known
mismatches, an estimated 1315 are the engine's own errors. Most of those are two defects:
- a same-named class from a library merged into the project's class: 653 paths in prism;
- a dialect `const` declaration read as a global: 256 paths in lde.

The controls pass (DR-01), including a new class fixture whose linked members equal the engine's.

The linker also reports 13297 known paths the engine lacks. A sample puts 82% of them correct
(66% to 91%) (DR-03). They are mostly the fields assigned after construction behind [[BUG-131]], and
`self.x` fields assigned in methods.

The recommendation is to plan, not to build. The margin over 90% is thin. The kind comparison is
shallow. The fixes for the largest remaining buckets are the same engine-parity work [[TYPE-23]]
named as the obstacle.

## Critical Risks

### Risk 1.1: The remaining coverage needs generics and library summaries
- **Impact**: the largest buckets the engine gets right and the linker does not are:
  - annotations with generics, `fun(...)` types or table literals: 375 + 263 paths;
  - members of library classes (LÖVE `Source` and `Font`, luv handles, Neovim types): most of the 224
    remaining class-member paths;
  - globals defined outside the member: 216 + 85.

  Without these the linker stays near 92% of the engine's correct paths.
- **Likelihood**: certain for a redesign that aims at parity.
- **Mitigation**: library summaries can be indexed from the definition libraries the engine already
  provisions. Generic instantiation belongs in the linker's call step. Neither was built here.

### Risk 1.2: Recursive class graphs make linking cost a large share of a cold build
- **Impact**: druid's components inherit through a 5-file SCC, and every recursion cut makes a result
  depend on its context. With per-iteration memoisation, druid links in 2.1 to 3.5 s, which is 48% to 77%
  of its 4.6 s cold build. Keeping results with inner recursion cuts across SCCs cuts the link to 349 ms,
  but it drops druid's coverage from 0.89 to 0.67 (DR-04).
- **Likelihood**: certain wherever classes reference each other in cycles.
- **Mitigation**: a cut-free representation of recursive class types, with class tables as named nodes
  rather than expanded trees, would remove the trade-off. It was not built.

### Risk 1.3: The linker invents fields the engine rightly omits
- **Impact**: 5 of 33 sampled linker-only paths are spurious. Four of them are one write,
  `object.wave = self` into a parameter typed `Object` (kristal `wave.lua:228`). The class-member-by-reference
  rule spreads that write to every `Object` subclass. One is an unresolved generic return (`class:T`).
- **Likelihood**: likely. Attaching writes through declared types is what recovers injected methods
  (opensmce `ResourceManager`), and it also catches incidental writes.
- **Mitigation**: limit attachment through a declared type to function definitions and to `self` inside
  methods. That would need to be measured.

## Design Gaps

### Gap 2.1: The engine merges classes by bare name across libraries
prism vendors LÖVE's API stub in `lib/love.lua`. At line 629 it declares `---@class love.Object` on a
local named `Object`. The engine credits that table's methods (`release`, `type`, `typeOf`) to prism's
own `---@class Object` (`engine/core/object.lua:5`), and every prism class inherits them. That accounts
for 653 engine-known paths that no prism value has. All 22 sampled paths in this cluster were engine
errors. Filed as [[BUG-136]].

### Gap 2.2: lde's `const` declarations are read as globals
lde writes `const ffi = require("ffi")`, which in its LuaJIT dialect declares a local. Both the engine
and the indexer read it as an assignment to a global `ffi`, which gives 256 engine-known `G:ffi.*` paths
that should not exist. Not filed from this spike.

## Pre-Implementation De-risking Tasks
Every run is `test -PwithSummaryLink --rerun --no-build-cache --tests *SummaryLinkSpikeTest*` on the
libvirt builder. It runs from the worktree at `b67ff713`, with TYPE-23's prototype applied as an
uncommitted edit and extended. The prototype, the sample lists and every run's outputs are under
`~/.cache/claude-scratch/type-24/`; none of it is committed. TYPE-23's numbers are its run 4. Base cold
totals are MAINT-71's `base1` and `base2` sweeps.

**What the indexer adds over TYPE-23**, still per file with no cross-file resolution:
- **LuaCATS classes.** A `---@class C: A, B` with its `@field`s is attached to the table it annotates,
  whether on a local, on an assignment, or as a bare tag with no host. The parents are named holes,
  resolved at link time. When the host's value is not a table, for example a call, that value becomes a
  base.
- **Methods and later fields.** `function C:m`, `function C.f`, `C.x = …` and `self.x = …` attach to C's
  table. `---@return self` resolves to C.
- **Opaque call values.** A local whose value is a call and which then receives field writes becomes a
  table that inherits from the call's result, and takes its class name (650 such locals).
- **Writes through a declared type.** A write to a value declared `---@param p C` or `---@type C`
  attaches to class C by name (613 writes). So does `function N:m` on an undeclared global N.
- **Idioms.**
  - `X:extend()`, `:derive()`, `:inherit()`, `:new_class()` and `:subclass()` give a new table that
    inherits X and takes its name (246).
  - `Class(Base)`, `class("Name", Base)` and `subClass(Base)` give a table inheriting the first
    non-string argument (58).
  - `setmetatable(t, mt)` makes t inherit `mt.__index` (304).

  Anything else stays an opaque hole. At link time, 301 distinct bases resolve to no table:
  - an external require, 132;
  - a dynamic require, 68;
  - an outside-member global, 62;
  - a missing field, 29;
  - other, 10.

**What the linker adds.**
- Members are inherited through bases in declaration order, with own fields winning.
- `@class` parts with the same name are merged.
- Calling a class table, or a table whose `__call` returns a known type, gives the instance.
- An `SVar` returned from a function is no longer guarded twice. That double guard reported every
  `return self` as recursive.
- Materialisation is memoised per symbol and depth:
  - results that read no value pending in the current SCC, and hit no recursion cut, are kept for the
    rest of the link;
  - all others are kept for one SCC iteration;
  - nothing that hit the budget is kept.
- The budget is raised from 100k to 2M steps per export.

| ID | Action | Resolves | Status |
|----|--------|----------|--------|
| DR-01 | Controls: TYPE-23's two, plus a class fixture | soundness of the comparison | done: pass |
| DR-02 | Coverage over the corpus with classes | Q1 | done: 86.4% |
| DR-03 | Hand-checked samples of mismatches and linker-only paths | Q2 | done: 91.6% |
| DR-04 | Index and link cost | Q3 | done: far below in total, not for druid |

### DR-01: controls
All 39 tests pass in both full runs.
- **Non-cycle require** (`c.lua`, `d.lua`): the linked exports equal the engine's on every path, as in
  TYPE-23.
- **BUG-102 §1.3 cycle**: the result is unchanged from TYPE-23. The linked `other.name` is `string` in
  both files whichever is read first, and the engine's depends on the order. One SCC of 2 files converges
  in 2 iterations. Forward and reverse linking give identical exports.
- **Class fixture**, new.
  - `shape.lua` declares `---@class Shape` with `---@field id number` and `function Shape:name()`.
  - `square.lua` declares `---@class Square : Shape` on `setmetatable({}, { __index = Shape })`, with
    `---@field side number`, `function Square:area()` and `---@return self` on `function Square:me()`.

  The linked exports equal the engine's on all 4 paths of `shape.lua` and all 9 of `square.lua`. The
  `square.lua` paths are:
  - `R`: `class:Square`;
  - inherited: `R.id`, `R.name`, `R.name()`;
  - own: `R.side`, `R.area`, `R.area()`, `R.me`;
  - `R.me()`: `class:Square`.

### DR-02: coverage (Q1)
Run 2 is reported; run 3 agrees to one path.

| Measure | TYPE-23 run 4 | TYPE-24 run 2 | TYPE-24 run 3 |
|---|---|---|---|
| Engine paths with a known type, matched | 12056 / 23040 = 52.3% | 19898 / 23042 = 86.4% | 19899 / 23042 = 86.4% |
| All engine paths, unknown equal when both unknown | 16776 / 33261 = 50.4% | 26304 / 33264 = 79.1% | 26314 / 33264 = 79.1% |
| Union of engine and linked paths | 16776 / 44905 = 37.4% | 26304 / 50889 = 51.7% | 26314 / 50775 = 51.8% |
| Module return kind | 1949 / 2026 | 1937 / 2026 | 1937 / 2026 |

Engine-known coverage by member, run 2, with TYPE-23 in brackets where it changed:

| Coverage | Members |
|---|---|
| 0.95 or more | omniinv, facc, somewm, restyhttp, pokisample, lnko, rampant (1.00), monarch 1.00 (0.88), luals 0.99, ldoc 0.98, kong 0.97, tntmetrics 0.97 (0.86), factoryplanner 0.96, tntcrud 0.95, ljtk 0.95 (0.82) |
| 0.80 to 0.94 | apisix 0.94 (0.95), awesome 0.94, kristal 0.93 (0.69), tntqueue 0.93 (0.61), differ 0.92 (0.90), druid 0.89 (0.31), blinkcmp 0.87 (0.59), prism 0.86 (0.26), telescope 0.86 (0.84), inngest 0.84, gitsigns 0.82 (0.66) |
| below 0.80 | opensmce 0.79 (0.63), fallo 0.76, snabb 0.74 (0.65), bullmq 0.67 (0.69), lain 0.54 (0.38), beequeue 0.50, lde 0.37 (0.36) |
| no engine-known path | weakauras, ouf |

Mismatch buckets over the union of paths, as defined in TYPE-23's DR-02:

| Bucket | TYPE-23 | TYPE-24 | Change |
|---|---|---|---|
| only in linked, engine parent is a table | 9667 | 10005 | +338 |
| only in engine, linked parent is a class | 7524 | 868 | −6656 |
| only in linked, engine parent absent | 1773 | 3703 | +1930 |
| engine unknown, linked known | 1314 | 3284 | +1970 |
| only in linked, engine parent unknown | 110 | 3031 | +2921 |
| only in engine, linked parent absent | 2259 | 52 | −2207 |
| only in engine, linked parent unknown: budget | 1384 | 0 | −1384 |
| only in engine, linked parent unknown: missing field | 810 | 0 | −810 |
| only in engine, linked parent unknown: complex annotation | 409 | 493 | +84 |
| only in linked, engine parent is a class | 91 | 591 | +500 |
| linked unknown: budget | 412 | 0 | −412 |
| only in engine, linked parent unknown: external require | 324 | 323 | −1 |
| only in engine, linked parent unknown: dynamic require | 334 | 45 | −289 |
| only in linked, engine parent nil | 1 | 288 | +287 |
| linked unknown: complex annotation | 213 | 264 | +51 |
| only in engine, linked parent unknown: recursive | 96 | 225 | +129 |
| linked unknown: external global | 179 | 216 | +37 |
| only in engine, linked parent is a table | 191 | 159 | −32 |
| linked unknown: recursive | 151 | 84 | −67 |
| both known: union against single kind | 113 | 128 | +15 |
| linked unknown: missing field | 107 | 124 | +17 |
| only in engine, linked parent unknown: external global | 141 | 121 | −20 |
| both known: class against table | 55 | 113 | +58 |
| linked unknown: parameter | 62 | 87 | +25 |
| linked unknown: `fun(...)` annotation | 6 | 62 | +56 |
| only in engine, linked parent unknown: parameter | 124 | 50 | −74 |
| other buckets, each below 80 | 279 | 269 | −10 |
| total mismatching paths | 28129 | 24585 | −3544 |

The buckets that grew are mostly where the linker now has more than the engine. The rows "engine
unknown", "only in linked" and "linked parent is a class" are outside the engine-known denominator.

Engine-known mismatches after excluding the two engine defects of Gap 2.1 and Gap 2.2:

| Bucket | Paths |
|---|---|
| only in engine, linked parent unknown: complex annotation | 375 |
| linked unknown: complex annotation | 263 |
| only in engine, linked parent is a class (library classes: opensmce 111, druid 54, blinkcmp 34) | 224 |
| linked unknown: external global | 216 |
| only in engine, linked parent unknown: recursive | 191 |
| both known: union against single kind | 128 |
| linked unknown: missing field | 124 |
| both known: class against table | 113 |
| linked unknown: parameter | 87 |
| only in engine, linked parent unknown: external global | 85 |
| linked unknown: recursive | 84 |
| linked unknown: `fun(...)` annotation | 62 |
| other buckets, each below 50 | 283 |
| total | 2235 |

### DR-03: hand-checked samples (Q2)
The samples were drawn from run 2 by `tools/sample.py`, with seed 24, stratified by bucket in
proportion to bucket size. Each path was traced to its definition in the member's source and classified.
The full list, with file:line and a reason for each path, is
`~/.cache/claude-scratch/type-24/q2-sample-classified.tsv`.

**Engine-known mismatches: 66 of 3144.**

| Classification | All | In the two engine-defect clusters | Elsewhere |
|---|---|---|---|
| engine right | 36 | 0 | 36 |
| linker right | 25 | 21 | 4 |
| both wrong | 5 | 1 | 4 |
| ambiguous | 0 | 0 | 0 |
| sample size | 66 | 22 | 44 |

The engine is wrong where the linker is right or both are wrong.
- The two clusters are counted exactly: 653 + 256 = 909 paths. All 22 sampled cluster paths were
  engine errors.
- Elsewhere, the engine is wrong on 8 of 44 sampled paths, 18% (Wilson 95%: 10% to 32%), over the other
  2235 mismatches.
- That estimates 1315 engine-wrong paths (1122 to 1623).
- Q2 coverage = 19898 / (23042 − 1315) = **91.6%** (90.8% to 92.9%).
- The unstratified estimate from all 66 rows (30 engine-wrong, 45%) gives 92.1% (90.6% to 93.7%).

Outside the clusters, the engine errors are:
- annotations the engine ignored, such as a `@type Registry[]` read as a table, or a declared return
  class;
- a nil initial value never widened to its later number;
- an array declared `Component[]` read as a table.

The engine-right rows are fields the linker left unknown: library class members, generics, outside
globals, and unannotated parameters. Five of them rely on library API types (LÖVE, luv) that the engine
has from provisioned definitions and the linker has no summary for.

**Linker-only paths: 33 of 13297** (the engine has no such path; the linked kind is known).

| Classification | Paths | Notes |
|---|---|---|
| correct | 27 | fields assigned after construction or by `self.x` in methods, and members inherited through `__index` |
| spurious | 5 | four from one `object.wave = self` write spread to every `Object` subclass (Risk 1.3); one unresolved generic `class:T` |
| ambiguous | 1 | a telescope action written as a function and wrapped at runtime into a callable table |

That is 82% correct (Wilson 95%: 66% to 91%).

### DR-04: cost (Q3)
| Measure | TYPE-23 run 4 | TYPE-24 run 2 | TYPE-24 run 3 |
|---|---|---|---|
| Index, whole corpus | 1055 ms | 2137 ms | 2039 ms |
| Link, whole corpus | 1717 ms | 5911 ms | 4475 ms |
| of which resolving module names | 709 ms | 846 ms | 763 ms |
| of which materialising | 1008 ms | 5066 ms | 3713 ms |
| Index and link as a share of base cold (68705 ms, 67473 ms) | 4% | 12% | 10% |
| SCCs hitting the 10-iteration cap; stack overflows; budget hits | 0; 0; 1796 paths | 0; 0; 0 | 0; 0; 0 |
| Largest SCC | factoryplanner, 65 files, 6 iterations | the same | the same |

Members whose index and link are the largest share of their own base cold build (`base1`):

| Member | Index | Link, run 2 / run 3 | Base cold | Share |
|---|---|---|---|---|
| druid | 70 ms | 3489 / 2145 ms | 4595 ms | 0.48 to 0.77 |
| prism | 65 to 109 ms | 601 / 608 ms | 2513 ms | 0.26 to 0.29 |
| every other member | | | | 0.18 or less |

The variation between runs is builder noise; the code is the same.

**Memoisation ablation, on druid in targeted runs.** If results that hit a recursion cut are also kept
across SCCs, druid links in 349 to 364 ms, but its coverage falls from 0.89 to 0.67, because 836 paths sit
under a `recursive` parent, against 176.

Two other variants were measured on prism and opensmce:
- **No memoisation, 2M-step budget.** Both members still hit the budget, on 1607 paths, and link in
  2.5 s and 6.1 s.
- **Memoising only cut-free results.** opensmce takes 72 s to link.

Parsing, 14.1 to 15.0 s over the corpus, is excluded from both sides. The base cold figures include it.

## Not Established
- **Deeper types.** The comparison is kinds at depth 2. Field types inside classes, function parameters,
  generic instantiation and overloads are not compared.
- **Context-dependent results in cycles.** Within an SCC iteration, a result that hit a recursion cut is
  reused wherever the same symbol and depth recur, so results inside cyclic class graphs can depend on
  traversal order. The forward and reverse cycle control is unaffected. This was not measured on the
  multi-file SCCs of the corpus.
- **Whether attaching writes through declared types is right in general.** The sample shows one write
  spreading to many classes (Risk 1.3). 613 writes take this path, and their share of the spurious
  linker-only paths is estimated only from 33 samples.
- **The sample's precision.** The 44-path sample outside the clusters bounds the engine-wrong share at
  10% to 32%. The Q2 range is reported from that bound, and the lower end clears 90% by 0.8 points.
- **The engine side's dependence on AST state and libraries.** As in TYPE-23, `getModuleType` is read
  after loading the AST, so the stub path is not measured. The engine sees provisioned definition
  libraries, and the linker sees none.
- **Edit stability and incremental relink.** These were not re-measured with classes. Class members
  attached by name across files add edges that TYPE-23's SCC graph did not have: class merges are still
  not edges.
- **The two engine defects (Gap 2.1, Gap 2.2).** They are reproduced from the source, not by a unit test,
  and are not filed.

## Technical Debt & Future Work
A redesign plan would start with three gates, each measured against this spike's figures:
- summaries for definition libraries;
- generic instantiation in the linker;
- a cut-free representation of recursive class types that brings druid's link well below its cold build
  without the coverage loss of DR-04.

## See Also
- Requirements: [requirements.md](requirements.md)
- TYPE-23 risks, the baseline here: [../23-summary-link-spike/risks-and-gaps.md](../23-summary-link-spike/risks-and-gaps.md)
- BUG-131, fields assigned after construction:
  [../../bug-fixes/131-module-export-omits-later-fields/bug-report.md](../../bug-fixes/131-module-export-omits-later-fields/bug-report.md)
