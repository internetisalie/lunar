---
id: "TYPE-25"
title: "25: Index-Then-Link Type Engine"
type: "feature"
status: "in_progress"
priority: "high"
parent_id: "TYPE"
folders:
  - "[[features/type/requirements|type]]"
---

# TYPE-25: Index-Then-Link Type Engine

## Overview
Today a file's snapshot build stops to build every file it `require`s. That is the source of the edit
cascade ([[MAINT-70]]) and of cycle-order dependence ([[MAINT-66]]), and patches on the recursive
build did not fix either. This item replaces it with three stages: **index** each file alone into an
export summary whose cross-file parts are named holes, **link** the summaries (a fixpoint inside each
cycle), and **check** each file against the linked exports. The prototype spikes that measured this
shape, and the gate they set, are DR-01 and DR-02 in [risks-and-gaps](risks-and-gaps.md).

Users get the change at cutover, so this is one feature. It is delivered as the stories of the
[implementation plan](implementation-plan.md), each its own PR with the switch off until the last; the
architecture is in the [design](design.md).

## Scope

### In Scope
- A per-file summary index, a linker, and the type manager's doors answering from linked exports.
- Both engines side by side behind a registry switch, and a parity gate over the type corpus.
- Cutover of every type-reading surface, and deletion of the recursive cross-file machinery.

### Out of Scope
- The per-file checker's own inference (`LuaTypesVisitor`, `LuaTypeGraph`): unchanged.
- Fixing engine defects the parity measure finds in the recursive engine ([[BUG-131]], [[BUG-136]]);
  they are excluded from parity by sample.
- Dynamic `require(expr)` beyond `Unknown` (risks-and-gaps, Technical Debt).

## Functional Requirements

| ID | Requirement | Priority | Description |
|----|-------------|----------|-------------|
| TYPE-25-R-01 | **Summaries are per file** | M | A file's summary is computed from that file's PSI alone, with no resolution, type-manager call or index read, and is stored in `LuaSummaryIndex`. |
| TYPE-25-R-02 | **Linking is deterministic** | M | The linked value of every export is a function of the summaries and the link inputs (design §3.3, §3.4): the same whatever order files are queried in and whatever was linked before. |
| TYPE-25-R-13 | **Incremental equals from scratch** | M | After any sequence of edits, creates, deletes and renames, including changes on disk to unloaded files, every answer of a live service equals a fresh service's (design §3.5). |
| TYPE-25-R-03 | **No nested snapshot builds** | M | Under the linked engine, building one file's snapshot builds no other file's snapshot. |
| TYPE-25-R-04 | **Edits stop at unchanged exports** | M | An edit that leaves a file's linked exports unchanged rebuilds no other file's snapshot. |
| TYPE-25-R-05 | **Parity gate** | M | The switch's default is changed only when the parity sweep, sampled and classified per design §4.2, shows all of: (a) 95% or more of engine-known export paths matched, after excluding the engine errors estimated from a sample of 200 mismatched paths (all of them if fewer); (b) in a sample of 60 differing user-visible findings, those of a severity other than `HYPOTHESIS` (all of them if fewer), no more `linked-wrong` than `engine-wrong`; (c) in a sample of 60 corpus findings that differ between the engines' `-PwithCorpus` runs (each changed `inspection.*` baseline line expanded to its findings; all of them if fewer), no more `linked-wrong` than `engine-wrong`, and a filed bug for each sampled `linked-wrong` one. Both (b) and (c) are point estimates on 60 with no margin, and the linked-only corpus findings outside the sample are re-recorded into the baselines without a bug; this residual is accepted because BUG-146 to BUG-156 and TYPE-25-06 Phase 1 cover the classes DR-20 found. A file whose sweep status is not `ok` under either engine has no digest and is outside (b). |
| TYPE-25-R-06 | **Engine switch** | M | The registry key `lunar.types.linkedEngine` selects the engine at runtime; changing it rebuilds every snapshot. |
| TYPE-25-R-07 | **Every surface cuts over** | M | Inlay hints, completion, member and colon-call navigation, the type inspections and documentation read cross-file types through the linked doors when the switch is on. |
| TYPE-25-R-08 | **The recursive machinery is deleted** | M | After cutover, the switch and every component listed in design §4.4 are gone. |
| TYPE-25-R-09 | **No speed regression** | M | With the switch on, the MAINT-60 sweep's misses are no more than the recursive engine's, and its edit-cascade misses are fewer, in each of two pairs of runs at the same commit. |
| TYPE-25-R-10 | **Cancellable, never partial** | M | A link runs in the caller's read action, checks for cancellation, and never publishes a partly linked state. |
| TYPE-25-R-11 | **Fidelity buckets** | M | Generic calls, library and definition-library classes and globals, and recursive class graphs each resolve per design §3.6. |
| TYPE-25-R-12 | **Release-ready sweep** | S | With the switch on, the MAINT-60 sweep prints `release READY`. Reported at the cutover, not gated, because every miss of the switch-on sweep is attributed to an item outside TYPE-25 (risks DR-20, Results: the switch-on sweep's misses). |

## Test Cases
Each case's fixture is a light-fixture project (`addFileToProject`). The **Owner** story runs it. Cases
owned by TYPE-25-01 to TYPE-25-04 call `LuaSummaries` or `LuaLinkService` directly and need no switch;
cases owned by TYPE-25-05 run with the switch on. Each story's detailed plan adds its own cases.

| # | Requirement | Owner | Given (input) | When (action) | Then (expected) | Mutation that turns it red |
|---|---|---|---|---|---|---|
| 1 | TYPE-25-R-01 | TYPE-25-01 | `m.lua` = `local u = require("u"); return { f = u.g }`, no `u.lua` | `LuaSummaries.of(m.lua)` | `export = TableRef(0)`; `tables[0].fields = { f: Field(VarRef(0), "g") }`; `vars[0] = [Require("u")]` | resolving `require` in the summarizer turns `vars[0]` into `[Unknown(...)]` |
| 2 | TYPE-25-R-04 | TYPE-25-01 | case 5's `d.lua` | `digestOf(of(d.lua))` before and after inserting `local _ = 0;` at the start of `helper`'s body | equal digests; `locations` differ | writing `locations` into the digested part, or keeping unreachable variables, changes the digest |
| 3 | TYPE-25-R-02 | TYPE-25-02 | BUG-102 §1.3: `a.lua` and `b.lua` each `require` the other and read `other.name` | `export(a.lua)` first in one fixture and `export(b.lua)` first in another | field `other` of each export is `{Prim(string)}` in both fixtures | linking each SCC in one pass instead of to a fixpoint leaves `other` empty in the file linked first |
| 4 | TYPE-25-R-02 | TYPE-25-02 | `x.lua` = `return g`; `y.lua` = `local _ = require("x"); g = 1`; `z.lua` = `g = "s"` | a fresh service queries `export(x.lua)`; another fresh service queries `export(y.lua)`, then `export(x.lua)` | `export(x.lua)` is `{Prim(number), Prim(string)}` in both | taking a global's owners from the summaries already in the closure when one of them owns it drops `z.lua`, giving `{Prim(number)}` when `y.lua` is queried first |
| 4b | TYPE-25-R-02 | TYPE-25-02 | `a.lua` = `return {}`; `b.lua` = `Foo = require("a")`; `p.lua` = `Foo.x = 1`; `r.lua` = `return require("a").x`; `s.lua` = `return Foo.x` | a fresh service queries `export(r.lua)` then `export(s.lua)`; another queries `export(p.lua)` first, then both | in both services `export(r.lua)` is empty (the patch is seen only through `Foo`) and `export(s.lua)` is `{Prim(number)}` | dropping the `pg:` want (design §3.4) leaves `p.lua` outside `s.lua`'s closure and `export(s.lua)` empty |
| 5 | TYPE-25-R-10 | TYPE-25-04 | `c.lua` = `local d = require("d"); local n = d.name`, `d.lua` = `local function helper() return 1 end; return { name = "s" }` | a `LuaLinkMeter.sink` that cancels the indicator after `d.lua`'s SCC links; `declaration(c.lua, "local:n#0")` under that indicator | `ProcessCanceledException`; `linkedFileIds()` is empty; a second query gives `{Prim(string)}` | publishing each SCC as it finishes leaves `d.lua` in `linkedFileIds()` |
| 6 | TYPE-25-R-11 | TYPE-25-02 | DR-02's class fixture (`shape.lua`, `square.lua`) | `linkedClass("Square")` members; `call` of member `me` | members `id`, `name`, `side`, `area`, `me`; `id` is `{Prim(number)}`; `me`'s call contains `Class("Square")` | dropping base inheritance in R3 loses `id` and `name`; dropping the read-out absorption (design §3.3) leaves this case unchanged, because `Square`'s only base is `Shape`'s table and no `Unknown` atom reaches `id` |
| 7 | TYPE-25-R-11 | TYPE-25-02 | `strlib.lua` = `local up = 1`, then `---@class string` on `local string = {}`, then `function string.shout(s) return up end` (a method the stdlib does not declare); `u.lua` = `local s = "x"; return s:shout()` | `export(u.lua)` | `{Prim(number)}` | dropping the `c:string` want (design §3.4) leaves `strlib.lua`'s SCC unlinked, so `up`'s cell, and the export, are empty |
| 8 | TYPE-25-R-11 | TYPE-25-03 | `g.lua` = `---@generic T` `---@param x T` `---@return T` `function id(x) return x end`; `h.lua` = `return id("a")` | `export(h.lua)` | `{Prim(string)}` | dropping R5's binding gives the empty value (an unbound name is empty in a link, design §3.3) |
| 8b | TYPE-25-R-11 | TYPE-25-03 | `c.lua` = `local C = {}`, then `---@generic T` `---@param x T` `---@return T` over `function C:id(x) return x end`, the same three tags over `function C.id2(self, x) return x end`, then `return C`; `h.lua` = `local C = require("c"); return { a = C:id("s"), b = C.id(C, "s"), c = C:id2("s"), d = C.id2(C, "s") }` | `export(h.lua)`, fields `a` to `d` | each is `{Prim(string)}` | never prepending the receiver gives `b` the table `C` and `c` the empty value (`id2`'s `x` then has no argument); always prepending gives `a` and `b` the table `C` (Gap 2.5) |
| 9 | TYPE-25-R-04 | TYPE-25-04 | case 5's files; `export(c.lua)` and `export(d.lua)` queried; `t = readTracker({Module(d.lua)}, refresh())` read | insert `local _ = 0;` at the start of `helper`'s body, commit, `refresh()` | `LuaLinkMeter.relinkSink` reports NONE; `t`'s count is unchanged | dropping cutoff 1 (design §3.5 step 2) reports RELINKED |
| 10 | TYPE-25-R-04 | TYPE-25-04 | case 5's files; `export(d.lua)` and `declaration(d.lua, "local:helper#0")` queried; trackers for `Module(d.lua)` and `Declaration(d.lua, "local:helper#0")` made with `refresh()`'s generation, each read | in one commit, change `return 1` to `return "x"` and `name = "s"` to `name = helper()` (the field's term goes from `Prim(string)` to `Call(VarRef(helper))`, so the export table's STRUCT_TABLE entry, which `Module`'s rendering reads, is dirty, while the field still reads out `{string}`; trace in the implementation plan, TYPE-25-04 Phase 3), `refresh()` | RELINKED; `Module`'s count unchanged; `Declaration`'s count moved | bumping every recomputed watch without comparing digests moves `Module`'s count |
| 10b | TYPE-25-R-13 | TYPE-25-04 | case 4's files, plus `w.lua` = `local _ = 1`, `q.lua` = `return require("u")`, `o.lua` = `return require("v")`, `v.lua` = `return 1` (never loaded as PSI), and a global cycle: `wrap.lua` = `---@generic T` `---@param x T` `---@return T[]` `function wrap(x) return { x } end`, `ga.lua` = `A = { name = "a", w = wrap(B.name) }`, `gb.lua` = `B = { name = "b", w = wrap(A.name) }` | one live service queries every export and `global("g")`, then replays, each step ending in `refresh()`: (a) `w.lua` becomes `g = true`, then `export(x.lua)`; (a2) `w.lua` reverts to `local _ = 1`, with a `Global("g")` tracker made at the generation before it; (b) `u.lua` = `return 1` is created; (c) `v.lua`'s bytes become `return "s"` (`VirtualFile.setBinaryContent`), then `export(x.lua)`, then `export(o.lua)`; (d) `z.lua` is deleted; (e) `gb.lua` is renamed `gc.lua` (the URL order is kept), then `ga.lua` is renamed `gz.lua` (it now sorts after `gc.lua`), then `gc.lua`'s `name = "b"` becomes `name = 2`. After each step, compare every export's digest rendering and every cell value with a fresh `LuaLinkSession`'s | equal after every step; at (a) `export(x.lua)` gains `Prim(boolean)`; at (a2) it loses it and the tracker moved; at (b) `export(q.lua)` is `{Prim(number)}`; at (c) `export(o.lua)` is `{Prim(string)}`; at (d) `export(x.lua)` loses `Prim(string)`; at (e) the first rename reports NONE and the second REBUILT, and after the edit `member(global("A"), "w")` is `{T0{}B[]I{number}}` | not marking OWNERS dirty when owned keys change reds (a); not recomputing a watch whose reads hold a removed cell or a dirty entry leaves (a2)'s tracker still; skipping MODULE re-resolution on a structure move reds (b); re-digesting only files whose own count moved reds (c); keeping a deleted file's cells reds (d); finding state files again by stored URL on a structure move reports REBUILT at the first rename; keeping cells when the URL order changes reports NONE or RELINKED at the second |
| 11 | TYPE-25-R-03 | TYPE-25-05 | case 5's files | install a `LuaSnapshotBuildMeter.sink`; read `c.lua`'s snapshot | the sink records `c.lua` only; `n` is `string` | routing `resolveModule` back through `getModuleType` records `d.lua` |
| 12 | TYPE-25-R-04 | TYPE-25-05 | case 5's files, `c.lua`'s snapshot read | insert `local _ = 0;` at the start of `helper`'s body; read `c.lua` again | the same snapshot instance | recording `LuaSourceChangeTracker`'s file counter for `d.lua` as a dependency rebuilds it |
| 13 | TYPE-25-R-04 | TYPE-25-05 | case 5's files | change `name = "s"` to `name = 1`; read `c.lua` | a new instance; `n` is `number` | a cutoff that ignores changed digests keeps `string` |
| 14 | TYPE-25-R-06 | TYPE-25-05 | case 5's files | read `n` with the switch off, flip it, read again | the second read builds a new snapshot | not bumping `targetModificationTracker` on change returns the old instance |
| 15 | TYPE-25-R-05, -09, -12 | TYPE-25-06 | the type corpus | the parity sweep and the MAINT-60 sweep, both engines, same commit | thresholds as stated | — (a gate: DR-11) |
| 16 | TYPE-25-R-07 | TYPE-25-06 | each surface, live in GoLand | [human-verification-checklists.md](human-verification-checklists.md) | each surface shows the linked answer | — (live verification) |
| 17 | TYPE-25-R-08 | TYPE-25-06 | the source tree after deletion | per the script `scripts/deleted_components.sh` (the plan's Phase 6 defines it) | no output, exit 0 | leaving any component prints its line |

## Acceptance Criteria
- [ ] Every story TYPE-25-01 to TYPE-25-06 has landed.
- [ ] Every test case above that names a mutation passes, in the story named in its Owner column.
- [ ] The parity gate (TYPE-25-R-05) and the speed gate (TYPE-25-R-09) are recorded at the cutover commit.

## Non-Functional Requirements
- **Threading:** design §3.8. No EDT work is added.
- **Memory:** no service field holds a `Project`-scoped PSI or file object; files are ids.
- **Index cost:** DR-10's pass condition.

## Dependencies
None. [[MAINT-70]] and [[MAINT-66]] are cancelled into this item.

## See Also
- [design.md](design.md), [implementation-plan.md](implementation-plan.md), [risks-and-gaps.md](risks-and-gaps.md)
