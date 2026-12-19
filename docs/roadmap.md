---
id: "ROADMAP"
title: "Project Roadmap"
type: "guide"
priority: "high"
folders:
  - "[[features]]"
---

# Project Roadmap

> **Durable value = the ordering and dependency edges, not the `Status` column.** Canonical
> per-feature status is each feature's `requirements.md` front-matter (`status:`); the `Status`
> here is advisory. Only **open** work is listed — completed waves (0–20) and every row that
> reached `done` are stripped from this file and live in git history (`git log -p docs/roadmap.md`).

> **MVP COMPLETE (2026-07-18).** The product is **feature-complete for MVP** — Wave 18 (SYNTAX-18,
> MAINT-23, TYPE-10, REDIS-06, ROCKS-16, TOOLING-08) and Wave 19 (codebase-review remediation,
> MAINT-24 through 32) both shipped and released (v0.19.0 / v0.19.1). Those two completed waves are
> removed from this roadmap and live in git history. **Remaining work is all post-MVP:** the
> **Wave 21** stream (definition libraries, type and resolution fixes, and the consolidated
> backlog) and the **AI epic (Wave 22)**.
>
> **Waves map to releases: wave N ships as `v0.N.x`.** Wave 20 → v0.20.0/v0.20.1,
> Wave 21 → v0.21.0.

## How an agent uses this

- **Pick the lowest-numbered wave with a *ready* item** — ready = every `Depends on` is `done`;
  within a wave prefer higher priority.
- **Parallel ✓** = new files / a distinct extension point → safe to run concurrently in separate
  worktrees. **Serial: <cluster>** = mutates a shared hot file → one agent at a time in that cluster.
- **`Depends on` and `Unblocks` carry edges, not prose** — an ID, at most with a short
  parenthetical (`TARGET-08 *(done)*`). Rationale, measurements and planning state belong in the
  feature's own docs, which are canonical. A cell that restates them goes stale on its own: by
  2026-08-22 ANALYSIS-07's `Unblocks` had grown to 886 characters of planning narrative wrapped
  around two edges that were no longer true, both bugs having since been fixed elsewhere.
- **File new rows in the open wave** — the one whose release line is still shipping (`v0.N.x`
  for wave N). A wave whose line has shipped its last release is closed: never add rows to it;
  move its open rows to the next wave and delete its section.
- **Update `status` to `done`** in the feature's `requirements.md` as you finish; that makes its
  dependents ready.
- **DoD gate (learned the hard way):** a feature surfacing through a platform extension point
  (inspection, annotator, completion, refactoring, safe-delete) is "done" only when a **real-flow**
  test drives that machinery (`enableInspections()+doHighlighting()`, `completeBasic()`,
  `SafeDeleteHandler.invoke`, …) and asserts the user-visible result — engine-only tests hid a real
  REFACT-03 bug.

## ⚠️ Unmerged feature branches to recover (flagged 2026-07-06)

Front-matter reports **every epic done** (TOOLING completed 2026-07-09), but three git branches
carry **unmerged commits** for supposedly-complete features. They were **kept** (not deleted) during a
branch cleanup. Before trusting "all done," reconcile each against `main`/the front-matter
and either integrate it (verify with the real-flow DoD gate above) or consciously discard it:

| Branch (local; ✎ = also on gitea) | Tip | What it is | Action |
| :--- | :--- | :--- | :--- |
| `feature/COMP-03-02-global-symbol-suggestions` | `dac5fb83` | **Completed feature** — "Implement Global Symbol Suggestions" (not WIP; not on `main`) | Verify vs COMP-03-02 status; likely integrate |
| `feature/syntax-inlay-hints-method-chaining` ✎ | `105e87b3` | WIP — method-chaining inlay hints (relates to SYNTAX-07/-17) | Finish or discard |
| `wip/lua-types-visitor` | `c820bf63` | WIP — `LuaTypesVisitor`, rescued from a stash (type engine) | Finish or discard |

Each is 1 commit ahead of `main`. Recover a branch's work with `git cherry-pick <tip>` (or merge)
onto a fresh feature branch; the SHAs above are stable references even if a branch is later pruned.

---

## Wave 21 — Definition libraries & resolution correctness  *(shipping as v0.21.x)*

> **Versioning convention: wave N ships as `v0.N.x`.** This wave holds the work released in
> **v0.21.0** — TARGET-08's on-demand definition libraries and the completion/resolution defects
> that had to be fixed for them to work — plus the follow-ons that stream is still carrying.
> It was originally filed under Wave 20 and moved here on 2026-08-04 to restore the convention;
> the v0.21.0 tag and its published release are unchanged. Wave 20 closed with v0.20.1; the
> rows filed under it after that release moved here on 2026-11-02.

> **v0.21.21 goal — no wrong warnings.** Cut when all three hold and main is green:
> 1. **No wrong warnings:** every MAINT-55 conformance case scored `false-report` reaches `agree`, and no
>    corpus file reports an ERROR that is not a real defect.
> 2. **Findings independent of check order:** a file's findings are the same whatever order its pairs are
>    checked in (BUG-114, `LuaScheduleIndependenceTest`). BUG-119's `Any`-arm wiring is the known exception.
> 3. **No regressions:** the MAINT-55 ratchet stays green, and the MAINT-54 audit is unchanged except for
>    recorded corrections.

> **v0.21.23 goal — LuaLS-scale code at editor speed.** Every type-corpus file's snapshot builds in under
> 250 ms, cold and after an edit, with the per-file p99 under 100 ms (MAINT-60). Met when MAINT-60's sweep,
> run on the libvirt builder at the release candidate's commit, prints `release READY` (MAINT-60-07).
> Carried from v0.21.22, which shipped with the goal unmet. Work order: own build (MAINT-68, BUG-126, BUG-96),
> reach (MAINT-62), then BUG-104 so findings stop depending on machine speed. The edit cascade is
> TYPE-25's: the index-then-link engine stops an edit at the first unchanged export.

| ID | Title | Status | Prio | Depends on | Unblocks | Parallel |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| ANALYSIS-07 | Value constraints over the CFG — the type engine and the control-flow graph are two flow analyses that never speak | planned | **L** | ANALYSIS-06 *(CFG, done)*, TYPE-08 *(flow-sensitive, done)* | — | — |
| TARGET-09 | Addon auto-detection (turn TARGET-08 from capability into fix) | **planned** | S | TARGET-08 *(done)* | — | ✓ |
| TARGET-10 | `wx`/`wxstc`/`wxaui` definition libraries — investigate, then catalog; includes the ZeroBrane corpus `wxlua` pin (TARGET-10-12, ex-MAINT-37 Phase 5) | **in_progress** | C | — | — | ✓ |
| TARGET-13 | LuaJIT 2.1 syntax extensions backported from LuaJIT 3.0 (`?.`, `??`, `?:`, compound assignment, `continue`, `const`, bit and customary operators, …) — accept on the LuaJIT target only | todo | M | TARGET-12 *(done)* | withdraws MAINT-55's `luals-syntax` deviation | ✓ |
| TARGET-14 | Read LuaLS/EmmyLua project configuration (`.luarc.json`, `.luarc.jsonc`, `.emmyrc.json`): `runtime.path`, `workspace.library`, `runtime.version` | todo | M | — | was BUG-124; found on go-screeps, 2026-11-28 | ✓ |
| TARGET-15 | Installable platforms: definition libraries carry runtime settings (LuaLS addon `config.json` `settings` + scoped search roots + preloaded modules); built-in platforms become bundled libraries | todo | L | TARGET-08 *(done)*, TARGET-09 | plan with TARGET-14; found on loom-desktop, 2026-12-05 | ✓ |
| BUG-137 | `@field package _f number` declares a field named `package` of type `_f` | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-139 | Every LuaCATS comment opens folded, hiding a definition file's declarations | todo | S | — | — | ✓ |
| BUG-138 | A LuaCATS block directly after a plain `--` line is not read | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-141 | A cyclic class hierarchy across two files overflows the stack in member lookup and assignability | todo | S | — | found by a TYPE-25-05 planning probe; editor surface unconfirmed | ✓ |
| BUG-145 | A table whose metatable defines __call is not callable to the type engine | todo | M | — | both engines; linked converter limit in TYPE-25 Gap 2.11 | ✓ |
| BUG-146 | A @class host local whose initializer is a base-class value is checked as the union of both | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-147 | A linked snapshot keeps a stale answer after another file's edit changes what a callee resolves to | todo | M | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-148 | Under the linked engine a bare stdlib @class has no members, nor does a project method on a stub class | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-149 | A suffixed colon call a.b:m() does not resolve under the linked engine | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-150 | Under the linked engine a @field member has no source element and a method member's is its declaration | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-151 | The linked conversion drops a generic's bound, a generic base's arguments and a member type that mentions a class generic | todo | M | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-152 | A library @class hosted on a global assignment has no members under the linked engine | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-153 | Instance colon completion offers a fun-typed field under the linked engine | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-154 | A call through a fun-typed member is arity-checked at WARNING under the linked engine | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-155 | An empty-bodied method shows a nil return hint under the linked engine | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-156 | A colon method with an optional parameter is reported against a declared string\|fun() under the linked engine | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-162 | A later self-write is unioned into a field's type under the linked engine instead of the first write winning | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-163 | A method defined on a class from a file without @class loses to a receiver write under the linked engine | todo | S | — | TYPE-25-06 (DR-11) | ✓ |
| BUG-157 | A debug session neither ends nor listens again when the debuggee disconnects | todo | M | — | live MobDebug session against loom-desktop, 2026-12-19 | ✓ |
| BUG-158 | A debuggee that does not connect within 5 s is reported as an IDE internal error | todo | C | — | live MobDebug session against loom-desktop, 2026-12-19 | ✓ |
| BUG-159 | Debugger values ignore serpent's shared-reference fixups and `1/0` | todo | C | — | live MobDebug session against loom-desktop, 2026-12-19 | ✓ |
| BUG-160 | Each watch is evaluated twice after every pause | todo | C | — | live MobDebug session against loom-desktop, 2026-12-19 | ✓ |
| BUG-161 | A Redis Lua line breakpoint's display text is one line low | todo | C | — | live MobDebug session against loom-desktop, 2026-12-19 | ✓ |
| TYPE-15 | Too many arguments to an unannotated function, as a weak warning from its own inspection (today a hidden hypothesis), with an *Add parameter* fix | todo | S | BUG-74 | withdraws MAINT-55's `undeclared-arity` deviation | ✓ |
| TYPE-16 | `@overload` signatures in the type engine: a call fitting any overload is accepted and typed by it, one fitting none is reported | todo | M | — | TYPE-18; seen on go-screeps (12 false *Too many arguments* errors on `getRangeTo(x, y)`) | ✓ |
| TYPE-17 | Inline generic function types `fun<T>(...)` in `@field` and `@type` (LuaLS #1170, 3.17.0) | todo | S | TYPE-14 *(done)* | — | ✓ |
| TYPE-18 | `@generic` names inside `@overload` signatures (LuaLS #723, 3.17.0) | todo | S | TYPE-16 | — | — |
| TYPE-19 | `---@param self T` with `---@return T` returns the receiver's type at the call site (LuaLS #1000, 3.17.0) | todo | S | TYPE-14 *(done)* | — | ✓ |
| TYPE-20 | A method typed `---@param self Lane<T>` called on a `Lane<integer>` instance (LuaLS #2196) | todo | S | TYPE-14 *(done)* | — | ✓ |
| TYPE-21 | Prefixed and suffixed backtick captures, ``Object.`T` `` and `` `T`Color `` (LuaLS 3.13.6, PR #3149 example) | todo | C | TYPE-14 *(done)* | — | ✓ |
| TYPE-25 | Index-then-link type engine: index each file's exports on its own, link them across files, and check each file against the linked result, replacing the type build that recursively builds every required file; delivered as stories ending in cutover | in_progress | XL | — | — | ✓ |
| BUG-541 | The zerobrane corpus sweep's `LuaSuspiciousConcatenation` count flickers 19/17 between runs once members are pinned to their real target | todo | S | BUG-515 *(done)* | found in BUG-515 planning: `menu_project.lua:96`/`:136` `nil`-operand hits present in some runs only; main steady at 19; cause not established | ✓ |
| BUG-518 | A deprecated field assignment never warns: the Deprecated API inspection reads no tag on `pkg.x = value` | todo | S | — | found in BUG-513: `---@deprecated` above `pkg.x = 1` gives no warning on a read, global or local; a deprecated function does | ✓ |
| BUG-519 | A definition library's type snapshots are never pinned, so they rebuild after every edit (stdlib globals such as `error` count as rescued) | todo | S | — | found in TARGET-11 DR-08: all 9 rebuilt Neovim snapshots `pinnable=false`; mechanism read from code; other libraries not measured; does not gate TARGET-11 | ✓ |
| BUG-505 | `function a.b.c()` members never complete under `a.b.` — the receiver-member index drops two-separator function names | todo | S | — | completes `vim.api.*` / `vim.fn.*` (TARGET-11-08) | ✓ |
| BUG-507 | A table reached through a field (`---@type`d field, field bound to `require`, nested constructor) offers no members | todo | M | — | completes `vim.uv.*`, `vim.fs.*`, `vim.log.levels.*` (TARGET-11-08) | ✓ |
| BUG-31 | A generic function called with `.` on a class (`Box.make(1)`) is not instantiated per call and infers `T \| number` | todo | S | — | found in TYPE-14 Phase 5 review: TYPE-14-04's `.` remainder (Gap 2.10) | ✓ |
| BUG-32 | A method that uses only its class's type parameter (`---@return T` on `Box<T>`) is `undefined` on a `Box<string>` | todo | S | — | found in TYPE-14 Phase 5 review: TYPE-14-09's remainder (Gap 2.11) | ✓ |
| BUG-33 | A lambda passed to a generic callback slot (`fun(a: T)`) does not take `a`'s type from a sibling `T[]` argument (LuaLS #1883) | todo | C | — | TYPE-14-16, not delivered by TYPE-14 Phase 6 (Gap 2.12) | ✓ |
| BUG-37 | A generic class's type parameter (`Box<T>`) is not recognised inside an in-file method's own `@param`/`@return` | todo | S | — | TYPE-14-01's remainder (design §4.8 Phase 5 note) | ✓ |
| BUG-565 | No test detects TYPE-12's A6TH mutation: the false positives that exposed it are gone | todo | S | — | found fixing BUG-554: `pipeUnion`, `fileUnionStdlib` and `luacheck-cache` no longer report the receiver hypotheses A6TH added to | ✓ |
| BUG-21 | A later reassignment reaches an earlier argument's demand | todo | S | — | found fixing BUG-19: three zerobrane hits | ✓ |
| MAINT-45 | Performance records stored per commit — CTRF counts and timings from `lunar-ci`, counts gate PRs against the merge-base, timings trend over time | planned | M | MAINT-40, MAINT-48 | — | ✓ |
| MAINT-47 | Other IDE families — decide which are supported, add each to `verifyPlugin`, resolve the hard coverage/JSON dependencies, and check each live once | todo | M | — | — | ✓ |
| BUG-25 | A local's reaching definitions show `any` beside a scalar instead of `any` (`---@type Unres\|string` `local z = 1` shows `number \| any`) | todo | C | — | found planning MAINT-52 (Gap 2.1); display only | ✓ |
| BUG-26 | A local assigned `cond and <unknown>` is shown with the type demanded of it | todo | C | — | found planning MAINT-52 (Gap 2.2); the display path of BUG-553 *(done)* | ✓ |
| BUG-27 | `LuaPrimitiveType.UNKNOWN` carries several meanings, so no producer can be re-spelled alone | todo | C | — | found planning MAINT-52 (Risk 1.1); prerequisite for spelling "cannot model" as `any` at the producers | ✓ |
| BUG-28 | A second `@class` tag in the same comment block gives its fields to the first class | todo | S | — | found planning MAINT-52 (DR-04 probe d1) | ✓ |
| BUG-47 | A member read through an `any`-typed member takes the type of the root table's same-named member (`ide.config.default.interpreter` typed as `ide.interpreter`) | todo | S | — | found fixing BUG-46; the false nil behind BUG-541's zerobrane flicker | ✓ |
| BUG-48 | A moved Lua environment's tools are reported as "Not executable" — name the move (manifest `location` mismatch) or the missing `#!` interpreter | todo | S | — | seen live after a container-built hererocks env was used on the host | ✓ |
| BUG-49 | Lua 5.2–5.4 `io`/`package` stubs declare names the manuals lack (`io.setvbuf`, `File:iseof`, `package.preloaded`); 5.4 `collectgarbage` options stale | todo | C | — | found by TARGET-07; fixed in 5.5 only | ✓ |
| SYNTAX-19 | Shebang file-type detection — extensionless `#!…lua` scripts open as Lua (own detector, not `hashBangs`) | todo | S | — | — | ✓ |
| BUG-40 | A `table`-, class- or record-typed parameter declared in another file accepts a function (`pairs(function() end)`) | todo | S | — | found by MAINT-54's false-negative audit: 64 of 65 sites silent; the survey's mechanism A | ✓ |
| BUG-41 | Arguments to a function or method of a `require`d project module are not type-checked | todo | S | — | found by MAINT-54's false-negative audit: lazynvim `Loader.ftdetect(true)` silent; a global table's member reports | ✓ |
| BUG-70 | A truthiness or early-return guard (`if t then`, `if not t then return end`, `t and t:m()`) does not narrow away nil | todo | S | — | found by MAINT-55 DR-07; blocks re-measuring the `uncertain-nil` deviation | ✓ |
| BUG-71 | A colon method's `self` receiver reads as possibly nil (281 of 1180 DR-07 reports) | todo | S | — | found by MAINT-55 DR-07; blocks re-measuring the `uncertain-nil` deviation | ✓ |
| BUG-72 | An unannotated parameter takes nil from a caller in the same file instead of reading as `any` | todo | S | — | found by MAINT-55 DR-07; blocks re-measuring the `uncertain-nil` deviation | ✓ |
| BUG-73 | An `a and b or c` value keeps a nil arm despite the `or` default | todo | S | — | found by MAINT-55 DR-07; blocks re-measuring the `uncertain-nil` deviation | ✓ |
| BUG-74 | A `@class` method reads as `fun(a) \| fun()`, so a correct call is checked against the empty arm | todo | S | — | found by MAINT-55 DR-07: 113 of 129 `undeclared-arity` reports | ✓ |
| MAINT-73 | Cold parse of definition-library files: first-touch AST and LuaCATS parsing holds the cold reach misses (MAINT-68 risks Gap 2.1) | todo | M | — | v0.21.23 goal | ✓ |
| MAINT-74 | Rockspec discovery reruns on every edit: its cache depends on PsiModificationTracker (MAINT-68 risks Gap 2.2) | todo | S | — | v0.21.23 goal | ✓ |
| MAINT-62 | Reach cost: 20 cold reads slow only because they build many small dependency snapshots, named in the item's file table | todo | M | MAINT-60 *(sweep, done)* | v0.21.23 goal | ✓ |
| MAINT-64 | Walk flattenings that change findings: classify each digest difference and ship the flattenings whose differences are corrections (DR-06); holds no file itself | todo | M | MAINT-60 *(sweep, done)* | MAINT-61, MAINT-62, MAINT-63 | ✓ |
| BUG-96 | Own build of fallo's 514-line `init.lua` (a generic `Result<T, E>` class) never finishes: 60 s cold deadline hit, edit pass not run | in_progress | M | MAINT-60 *(sweep, done)* | v0.21.23 goal; MAINT-56 weights re-measured after it | ✓ |
| BUG-97 | Luals `script/parser/compile.lua` builds in up to 43.6 s and is the dominant dependency of the `script/vm` files, so an edit under `script/vm` costs a minute of type inference | in_progress | M | MAINT-60 *(sweep, done)* | v0.21.23 goal; MAINT-56 weights re-measured after it | ✓ |
| BUG-126 | druid's 818-line `druid_instance.lua` builds a type graph with a closure of 1.19 M entries (compile.lua: 158 840 for 5 164 lines); own build 5–10 s, cold and after every edit | todo | M | — | v0.21.23 goal | ✓ |
| BUG-130 | A method's arguments in its own file are re-imported by other files as its parameter demand and checked against its declared `---@param` (lazynvim `runner.lua:173`, `LazyTask.log`); hidden as HYPOTHESIS on main, an ERROR once BUG-96 Part 3 shares class conversions | todo | M | — | found by BUG-96 Part 3 (§8.10), 2026-12-03 | ✓ |
| BUG-131 | A module's inferred export may omit fields assigned after its table is constructed (`local D = {}; D.name = …; return D`); seen via `getModuleType` by TYPE-25 DR-01, unconfirmed in the editor | todo | S | — | — | ✓ |
| BUG-136 | A class's members are credited to another class whose host local has the same name (prism `Object` gets `love.Object`'s methods; TYPE-25 DR-02) | todo | S | — | — | ✓ |
| BUG-127 | A table built by appending to `{}` (`t[#t + 1] = s`) is inferred as `string[] \| { … }` instead of `string[]`; seen in a live IDE | todo | S | — | found in use, 2026-11-29 | ✓ |
| BUG-76 | A wrong value in a table constructor assigned to a typed local (`local t = { x = true }` for `{x: integer}`) is not reported | todo | S | — | found by MAINT-55 conformance suite (6 cases) | ✓ |
| BUG-77 | A wrong value assigned to a typed local is reported on the local's declaration line instead of the assignment | todo | S | — | found by MAINT-55 conformance suite (5 cases) | ✓ |
| BUG-78 | Assigning a wrong value to a typed local (`x = f()`, a literal outside `1\|2`, a mismatched `table<K, V>`) is not reported | todo | S | — | found by MAINT-55 conformance suite (10 cases) | ✓ |
| BUG-79 | Assigning a field the class or record type does not declare (`m.yy = 1` on a `@type Class` value) is not reported | todo | S | — | found by MAINT-55 conformance suite (5 cases) | ✓ |
| BUG-80 | A table constructor missing a required `@field` (`@type A` `return {}`; `{x = 1}` without `[1]`) is not reported | todo | S | — | found by MAINT-55 conformance suite (3 cases) | ✓ |
| BUG-82 | Calling a colon-defined method with a dot (`t.init()` for `function t:init()`) is not reported as missing `self`, and has no quick fix | todo | S | — | found by MAINT-55 conformance suite (1 case) | ✓ |
| BUG-83 | A function annotated to return a value, whose end is reachable without a `return`, is not reported | todo | S | — | found by MAINT-55 conformance suite (8 cases) | ✓ |
| BUG-84 | A `return` with too few or too many values for the declared returns (`return` for `fun():number`; `return 1, true`) is not reported | todo | S | — | found by MAINT-55 conformance suite (6 cases) | ✓ |
| BUG-86 | A wrong primitive argument (`f(true)` for `number`) is reported on the callee's parameter declaration instead of the call | todo | S | — | found by MAINT-55 conformance suite (2 cases) | ✓ |
| BUG-87 | An argument that is not an `@enum` member (`f(t)`, `f(3)`, `f({ h = 1 })`), or does not fit an `@overload` constructor (`MyClass(1)`), is not reported | todo | S | — | found by MAINT-55 conformance suite (4 cases) | ✓ |
| BUG-88 | An argument outside a generic's constraint (`f(1)` for `T: string \| boolean \| table`) is not reported | todo | S | — | found by MAINT-55 conformance suite (1 case) | ✓ |
| BUG-89 | An inline record argument whose fields differ (`{c, d}` passed where `{a, b}` is declared) is not reported | todo | S | — | found by MAINT-55 conformance suite (1 case) | ✓ |
| BUG-90 | Extra arguments to a standard-library function (`next({}, 1, 2)`, `table.insert({}, 1, 2, 3)`) are not reported | todo | S | — | found by MAINT-55 conformance suite (2 cases) | ✓ |
| BUG-92 | `return true` inside a `@type fun():number` local function is not reported | todo | S | — | found by MAINT-55 conformance suite (1 case) | ✓ |
| BUG-93 | Reading an undeclared field or calling an undeclared method on a class-typed value (`v.field3`, `Foo:method2()`) is not reported | todo | S | — | found by MAINT-55 conformance suite (10 cases) | ✓ |
| BUG-95 | A member call whose name has two untagged declarations (`foo.bar` on a global and on a local table in another file) resolves to one target or to none, depending on which tests the run selects | todo | S | — | found by MAINT-56 TC-8 (DR-14) | ✓ |
| BUG-101 | The package browser runs a downloaded rockspec in a Lua interpreter whenever its fields are built from locals or concatenation; the literal reader should follow them | todo | S | — | — | ✓ |
| BUG-104 | Type checking stops after 5 s of wall-clock time, so a large file's findings depend on machine speed | todo | S | — | MAINT-63 digest gates on luals | ✓ |
| BUG-106 | One call in the luacheck type audit resolves its callee in some runs and not in others | todo | S | — | MAINT-63 TC 11 compares around it | ✓ |
| BUG-107 | The corpus sweep's highlight failure names its file and exception only in test stdout, which CI does not keep; a CI-only zerobrane failure could not be identified | todo | S | — | one CI flake on PR 252, green on re-run and on the builder | ✓ |
| BUG-113 | An `io.open` file is judged incompatible with the `{ seek = fun(p, p) }` demand its own `:seek` call creates (luarocks `zip.lua`) | todo | S | — | found gating BUG-97 part 2; a hidden hypothesis today | ✓ |
| BUG-115 | A union value's table arm is rejected for members an inferred demand lists, where a lone table is not (the `nil \| { ... } is not assignable to { ... }` family; 36 `compile.lua` anchors) | todo | M | — | found diagnosing BUG-114's fix; present on main as HYPOTHESIS | ✓ |
| BUG-119 | A union with an `Any` arm wires an arm only when it is already compatible, so the closure depends on check order (luarocks `zip.lua`) | todo | M | — | found diagnosing BUG-114's fix; BUG-114 §5 | ✓ |
| BUG-120 | A `---@type` at the end of a line types the next statement instead of the local on its own line | todo | S | — | found on go-screeps: ~32 of its 59 errors; 137 trailing tags there | ✓ |
| BUG-121 | A `---@type` above a statement it cannot bind to (an `if`) types a local further down; its alias displays as `undefined[]` | todo | S | — | found on go-screeps: 10 errors in `raider/colony.lua` | ✓ |
| BUG-122 | Inspect Code lists thousands of empty `Annotator` information items (`#loc`) on Lua identifiers | todo | S | — | found on go-screeps: 8,128 items over 21 files | ✓ |
| BUG-42 | Arguments to a function on a local table in the same file (`local M = {}`, `M.f(true)`) are not checked | todo | S | — | found by MAINT-54's false-negative audit; also MAINT-54 DR-01b | ✓ |
| BUG-43 | A method called on `io.open`'s possibly-nil file (`fd:seek(true)`) is not checked; only a dropped hypothesis remains | todo | C | — | found by MAINT-54's false-negative audit | ✓ |
| BUG-44 | Assigning a wrong value to a class `@field` (`self.b = 'x'` for a `boolean`) is reported only as a hypothesis | todo | S | — | found by MAINT-54's false-negative audit | ✓ |
| BUG-45 | Routes that report a wrong argument or return at most sites stay silent at a few (`os.exit("audit")` in luarocks `cmd.lua:219`) | todo | C | — | found by MAINT-54's false-negative audit; cause unknown, `addError` dedup is one candidate | ✓ |
| MAINT-55 | LuaCATS type-checking conformance suite (seeded from LuaLS's MIT-licensed cases) | in_progress | M | MAINT-56 (ranking phase only) | per-rule agree/miss/false-report table | ✓ |
| MAINT-56 | Representative type corpus and real-world rule frequencies (host-API domains weighted by measured usage) | in_progress | M | — | unblocks MAINT-58; weights MAINT-54's F and MAINT-55's rules | ✓ |
| MAINT-57 | Live verification backlog: run the unrecorded live-IDE checklists of shipped features | todo | M | — | real-flow evidence for done features with no recorded live run | ✓ |
| MAINT-58 | Bug-fix mining and real-bug-rate rule weighting (fix-commit codebook, parent/child Lunar run) | todo | M | MAINT-56 | multiplies MAINT-56's rule weights by how often each rule's mistake is a real bug | ✓ |
| MAINT-59 | Cancel superseded CI runs: `concurrency:` + `cancel-in-progress` in both platforms' `build-plugin.yml` / `docs-lint.yml`, events kept apart, never `main` or tags | todo | S | loom LGR-112 (tested form) | Gitea 1.26 dropped auto-cancel; frees `lunar-ci` slots | ✓ |
| ROCKS-18 | Generated CI workflow: the LuaRocks project generator can write a GitHub or Gitea Actions workflow that runs the Makefile's `test` and `lint` targets over the chosen Lua versions | todo | S | — | asked for 2026-11-29 | ✓ |
| MAINT-72 | Custom plugin repository: each release publishes an `updatePlugins.xml`, so IDEs offer Lunar updates and *Required Plugins* or a dev container can install it | todo | S | — | asked for 2026-11-29 | ✓ |
| TOOLING-09 | Prebuilt Lua binaries — our own static `lua`/`luac` per minor version and platform, published from a build repository and added to the feed as release assets | todo | S | — | — | ✓ |
| BUG-403 | Lunar hard-depends on the `glimmer/luacheck` fork without declaring or enforcing it | todo | S | — | — | ✓ |
| BUG-405 | OpenResty/NGX target emits no luacheck std although `ngx_lua` exists | todo | C | — | — | ✓ |
| BUG-462 | The package detail card strands its loading placeholders, and its description and dependency regions never render | todo | S | — | — | ✓ |
| MAINT-43 | CI image publish job — build and push `lunar-ci` to tier2 with a monotonic-semver gate; the GAR copy stays manual | todo | S | — | — | ✓ |
| MAINT-36 | Pre-contract residue — correctness, dead code and contract compliance (July review §4, findings #76–#92) | todo | M | — | — | ✓ |
| MAINT-41 | Enforce the July review's systemic patterns mechanically (Logger.error on expected failures, PSI outside read actions, PSI in data classes, wildcard imports) | todo | M | — | — | ✓ |
| BUG-520 | The require-based cross-file completion phase never returns anything, and its two tests cannot fail (reopens July review #24 / MAINT-28 TC-24) | todo | S | — | found in the third-pass review (#100); read and grepped, not run; self-`require` lead unconfirmed | ✓ |
| BUG-521 | The Color Scheme page offers five colour keys that nothing applies; the highlighter maps node types the lexer never emits | todo | S | — | found in the third-pass review (#98); verified by grep, not run | ✓ |
| BUG-522 | "Enable type inference" and "Add additional completions" do nothing — decision: remove both settings | todo | S | — | found in the third-pass review (#106); verified by grep, not run | ✓ |
| BUG-523 | The debugger's initial top frame is built without its stack entry, so it has no variables | todo | S | BUG-463, DEBUG-05 Phase 1 *(same lines — fix together)* | found in the third-pass review (#109); read against platform source, not run | — |
| RUN-09 | Lunar-shipped busted output handler: nested describe suites and live results (RUN-05-06 residual) | todo | M | — | — | ✓ |
| BUG-529 | LuaRenameConflictTest's cancellation-count test fails intermittently on the 2026.2 platform | todo | S | — | — | ✓ |
| BUG-532 | LuaRocks new-project page: typing a project name does not clear "Project name must not be empty" | todo | S | — | — | ✓ |
| BUG-535 | Provisioning sets a progress fraction on an indeterminate indicator, which the platform logs as IllegalStateException | todo | S | — | — | ✓ |
| MAINT-42 | Third-pass residue — P3 cleanups in the files the July review never covered (review §6) | todo | C | — | — | ✓ |
| REDIS-07 | Reuse an IntelliJ Database Redis data source | planned | C | REDIS-01 *(connections, done)* | — | ✓ |
| REDIS-08 | Local Redis script debug host — miniredis with a MobDebug-speaking gopher-lua, shipped from `lua-prebuilt` | todo | C | REDIS-01 *(done)*, DEBUG-05 *(attach configuration)*, TOOLING-09 | — | ✓ |
| BUG-388 | Dimmed-text binding-state renderer | backlog | C | BUG-387 *(done)* | — | ✓ |
| BUG-358 | Reformatting a read-only file throws a write-unsafe exception | todo | C | — | — | ✓ |
| BUG-411 | Vertical tab and form feed are not treated as whitespace | todo | C | — | — | ✓ |
| BUG-413 | Generated doc comments infer wrong `@param` types | todo | C | — | — | ✓ |
| BUG-421 | Wildcard imports keep `no-wildcard-imports` disabled, against the engineering contract | todo | C | — | — | ✓ |
| BUG-443 | Quick Doc reported empty for `ngx.say` live, never reproduced | todo | C | — | — | — |
| BUG-450 | The debugger's `STACK` payload is unbounded at both ends, and DEBUG-07 claimed otherwise | todo | C | — | — | ✓ |
| DEBUG-06 | Debug Target Configuration — the severity ladder that lets a launch be refused | planned | S | — | BUG-455 *(Phase 2 retires it)*; BUG-461's `testCheckConfigurationThrowsWithoutRuntime` entry; DEBUG-05 *(validation model it extends)* | Serial: debug target |
| DEBUG-05 | Remote Debugging — attach configuration, host field, bidirectional path mapping | planned | S | DEBUG-06 *(validation model)* | `-09` is a live defect in **local** debugging today | Serial: debug target |
| DEBUG-07 | Lazy Remote Stack Evaluation — confirmed real, low value | todo | C | — | **measured 2026-08-22** (BUG-450 §5b): parse beats serialization at every size, but there is a ~30 ms PSI floor a payload bound cannot cross, and it is off-EDT — realistic case ~125 ms end to end | ✓ |
| BUG-498 | A class merged with a same-named stdlib class gets its members in a different order from one JVM to the next | todo | S | — | TYPE-12 DR-09: `---@class File` vs the stubs' `io.lua` rendered two ways across 8 JVMs; `materializeClass` is last-write-wins over index order, so a conflicting member's TYPE may also vary (unmeasured) | ✓ |
| BUG-499 | The sweep naming guard skips nested test classes and classes that only inherit their tests | todo | C | — | `SweepNamingGuardTest` drops `$` names and reads `declaredMethods` only; read, not run | ✓ |
| BUG-500 | A require of a module name without a dot resolves to any `init.lua` in the project | todo | S | — | MAINT-37 Phase 3b review: the `FilenameIndex` fallback's path-tail filter is skipped for undotted names (`LuaModuleFileResolver`); wrong Ctrl+B target and wrong module type; read, not run | ✓ |
| BUG-511 | Global completion offers another file's `---@class` local as a bare value, with no `require` | todo | S | — | found in BUG-510's review: since BUG-510, accepting `Iter`/`uv`/`cjson` raises *Undeclared variable* at once; read, not run | ✓ |
| BUG-453 | The human formatter is parsed instead of luacheck's documented editor interface | todo | S | — | escapes in tooltips; a configured formatter yields a silent false-clean | ✓ |
| BUG-454 | Toggling a breakpoint mid-run deadlocks the debug session | todo | S | — | unanswered SETB held under writeMutex | ✓ |
| BUG-455 | No run configuration can block a launch — the non-fatal exception tier is thrown | todo | S | — | RuntimeConfigurationError appears zero times in src/ | ✓ |
| BUG-482 | A multi-line argument list is joined onto the call line instead of continuation-indented | todo | S | — | `testArgs` revived by BUG-461; also FORMAT-01-17's description is wrong | ✓ |
| BUG-483 | A multi-line local declaration gets no continuation indent on its names | todo | S | — | `testLocalVarDecl` revived by BUG-461 | ✓ |
| BUG-484 | A `::label::` in a nested block is flushed to column 0 | todo | S | — | FORMAT-01-22; `testLabel` pins it | ✓ |
| BUG-485 | A line breakpoint cannot be placed on the first statement of any block | todo | S | — | `canPutAt` parent walk ends on the BLOCK; found writing real canPutAt tests (BUG-461) | ✓ |
| BUG-463 | Step/watchpoint pauses have never had a source position — every non-breakpoint pause renders `<internal C>` | todo | S | — | shipped defect, no requirement row; DEBUG-05 Phase 1 fixes it incidentally — do not fix twice | — |
| BUG-464 | Ragged requirement tables render the wrong status — 36 rows, 11 files | todo | C | — | REFACT-01's own table rendered **Full** beside "grep is empty"; the durable half is a `lint_docs.py` table-shape check | ✓ |
| BUG-458 | Safe Delete of a label leaves `::::`, unparseable on every Lua version | todo | C | — | — | ✓ |
| BUG-460 | Naming two indent options hides tabs/tab-width and suppresses 4 `.editorconfig` properties | todo | C | — | — | ✓ |

---

## Wave 22 — AI integration  *(AI epic)*

> **Deprioritised on 2026-08-06 — ordering only.** AI work does not precede quality work, so the epic's front-matter `priority` is `low`. The **Prio** column below is unchanged and deliberately so: MoSCoW records whether a feature is *required for its epic*, which is a different axis from *what gets picked up next*. AI-01 is still a `Must` for the AI epic — there is no AI epic without the MCP server — it is simply not scheduled while MAINT and BUG items remain open.

| ID | Title | Status | Prio | Depends on | Unblocks | Parallel |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| AI-01 | MCP Server Integration | todo | M | `com.intellij.mcpServer` bundled plugin (optional dep) | AI-02, AI-03 | Serial: registration foundation |
| AI-02 | Semantic Context Toolset | todo | S | AI-01 *(lunar-mcp.xml infra)* | — | — |
| AI-03 | Debugger Toolset | todo | C | AI-01; **MAINT-24** *(done; debugger hardening — formerly "MobDebug hardening, unscheduled MAINT"; scoped 2026-07-17)*; REDIS-02 *(soft, LDB binding)* | — | — |
| AI-04 | LuaCATS Annotation Generator | todo | S | — *(type engine done)* | — | ✓ |
