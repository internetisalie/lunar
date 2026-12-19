---
id: "BUG-146"
title: "A @class host local whose initializer is a base-class value is checked as the union of both"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-146: a `@class` host local is checked as a union

## 1. Reproduction
Two files; read `main.lua`'s errors with the linked engine on (`-PlinkedEngine`, or the registry key
`lunar.types.linkedEngine`):

`component.lua`:
```lua
local C = {}
---@param name string|nil
---@return Component
function C.create(name) return {} end
return C
```

`main.lua`:
```lua
local component = require("component")
---@class Progress: Component
local M = component.create("p")
---@return Progress
function M:fill() return self end
```

The conformance case `assign-type-mismatch-030` (`src/test/resources/conformance/luacats/cases/assign-type-mismatch.lua:181`)
shows it in one file: `---@class B: A` on `local b = setmetatable({}, a)`.

## 2. Expected vs Actual
- **Expected:** no finding. `M` is `Progress`; `return self` matches `---@return Progress`. The recursive engine
  reports none.
- **Actual (linked engine):** `L5 ERROR Component | Progress is not assignable to Progress`. The conformance
  ratchet moves `assign-type-mismatch-030` from `agree` to `false-report`.
- At `1d374e67`, without TYPE-25-06's S-1 and S-2, the same ratchet run also moves `assign-type-mismatch-006`, `-007`
  and `-016` from `agree` to `missed`; with S-1 and S-2 applied only `-030` remains (TYPE-25 risks-and-gaps DR-20,
  Results: the trace).

## 3. Where
The checker unions the host's declared class with its initializer's value
(`LuaTypeGraphBridge.injectTypeAnnotation`, `LuaTypeGraphBridge.kt:86`). Both engines share that code, but only the
linked engine knows the initializer's value here, because it resolves `component.create`'s declared return across
files and `setmetatable`'s first argument (BUG-143). Seen on druid (`druid/extended/progress.lua:26`, every module
built by `component.create`). TYPE-25 risks-and-gaps DR-20 sample S03. Blocks TYPE-25-06 Phase 3 (DR-11).

## 4. Trace
Traced against `372e5b3a` with probe tests run under both engines. The report's fixture reproduces only when
`Component` is a declared class (`---@class Component` in `component.lua`); with `Component` undeclared neither
engine reports anything.

- **Cause.** `LuaTypesVisitor.visitLocalVarDecl` flows the initializer into the local's variable node, and
  `LuaTypeGraphBridge.injectTypeAnnotation` flows the declared class into the same node, so the variable is the union
  of both. `return self` in a method of the class then reads that union, and `Component | Progress` is not
  assignable to `Progress`.
- **Not linked-only.** In one file, `---@class A` / `---@class B: A` / `local b = a` (or `local b = A.make()`, with
  `---@return A`), and a `---@return B` method that returns `self`, report `{ ... } | A | B is not assignable to B`
  under **both** engines. The linked engine only reaches the cross-file case because it resolves
  `component.create`'s declared return across files, which the recursive engine does not.
- **Conformance 030.** Under the switch the case reports `2-2: Missing required field '__index'`: the `{}`
  initializer reaches readers of `a` and is written into `A.__index`, which the linked engine types as class `A`
  where the recursive engine infers `any`. **Not this bug's cause**, as run after the fix: a linked probe of
  `---@class A` / `local a = {}` / `a.__index = a` alone, with no `B`, reports `L2 ERROR '{}' Missing required field
  '__index'` with the fix applied. `a.__index = a` checks `a`'s value, the `{}` it was built from, against the
  field's linked type, the exact class `A`, which requires `__index`. The fix leaves `local a = {}` as it was (a
  table constructor), so under the switch `030` stays `false-report`. That case is BUG-165.

**Where the fix belongs.** In the shared graph: a local hosting a `@class` should take the class, not the union with
its initializer. That changes behaviour with the switch off too (the one-file case above stops reporting), so it is
not a fix under `lang/psi/types/link/` and needs its own decision and switch-off tests.

## 5. Root Cause
`LuaTypesVisitor.visitLocalVarDecl` flowed every initializer into the local's variable node and then
`LuaTypeGraphBridge.injectTypeAnnotation` flowed the declared class into the same node, so a `@class` host local
held both. When the initializer is another class's value (`a`, `A.make()`, `component.create("p")`,
`setmetatable({}, a)`), every reader of the local, `self` in its methods included, reads that class beside the
host's own, and `return self` against `---@return B` compares `{ ... } | A | B` with `B`. The initializer's own
variable also reached the host's demands (its field writes, its methods' returns) through the shared node.

LuaLS (`script/vm/compiler.lua`, `compileLocal`) binds a local's `@class` and then adds its initializer only when
that initializer is a table constructor (`source.value.type == 'table'`); any other initializer is not part of the
local's type. Its `assign-type-mismatch` check still compares the initializer with the class (conformance cases
`028` and `032` expect a finding; both were already `missed` here, BUG-76).

## 6. Fix
A local whose LuaCATS comment has a `@class` and no `@type` takes its class. In `visitLocalVarDecl`:
- a table-constructor initializer flows into the variable as before, ahead of the class, so `local M = {}` keeps
  its fields and its displayed `{ ... } | M`;
- any other initializer flows into the class's declared-type constraint, which `injectTypeAnnotation` now returns,
  instead of into the variable: it is checked against the class as before and adds no union arm.

Locals with no `@class`, `@type` locals, and `@class` comments on global assignments are unchanged. The change is in
the graph both engines build, so it holds with the switch off and on. Summaries and stubs do not change.

## 7. Verification
- `LuaClassHostLocalTest` (switch off): `testASelfReturningMethodOfABaseValueHostIsNotReported`,
  `testABaseValueHostIsTheClass`, `testABaseCallHostIsTheClass` and `testAFieldWrittenOnABaseValueHostIsRead` were
  red before the fix (`{ ... } | A | B is not assignable to B`; the host read `{ ... } | A | B`) and are green after.
  `testATableConstructorHostKeepsItsFields` is the control, green before and after.
- `LuaLinkedPreGateTest.testAClassHostBuiltByACrossFileFactoryIsTheClass` is §1's two files with the switch set by
  the test: red before (`ERROR:Component | Progress is not assignable to Progress`), green after.
- Mutation: the non-table branch flowed the initializer into the variable again (`graph.addEdge(initializer,
  varNode)`). The four `LuaClassHostLocalTest` cases and the cross-file case went red; restored byte-identically.
- The conformance ratchet (`ConformanceRunnerTest`, switch off) does not move: `028` and `032` stay `missed`, `029`
  to `031` stay `agree`. Under `-PlinkedEngine`, `LuaCatsConformanceTest` still reports `030` as `false-report`
  (§4, Conformance 030: a different cause).
- Changed expectations: none. The full switch-off suite passes with no test edited. A first version that added
  the class before a table-constructor initializer changed the displayed order of `{ ... } | Builder`-style unions
  in nine tests (`LuaAnnotatedClassDiagnosticsTest`, `LuaMemberDemandHubTest`, `LuaTypeGoldenShapesTest`,
  `LuaDotCallExplicitSelfTest`); the fix keeps the constructor's edge first, as before.
- Corpus (`test -PwithCorpus --tests '*Corpus*'`, switch off): every member's findings are identical to a control
  run without the fix (luacheck 137, luarocks 242, penlight 99, lazynvim 36, zerobrane 2389). Both runs print the
  same six `IMPROVED` lines against the committed baselines, which are stale at `main` and not this fix's.

