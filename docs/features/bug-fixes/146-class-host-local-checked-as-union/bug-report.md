---
id: "BUG-146"
title: "A @class host local whose initializer is a base-class value is checked as the union of both"
type: "bug"
parent_id: "BUG"
status: "todo"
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

## 4. Trace (still open)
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
  where the recursive engine infers `any`. This is the same flow, reasoned from the finding rather than traced in a
  run.

**Where the fix belongs.** In the shared graph: a local hosting a `@class` should take the class, not the union with
its initializer. That changes behaviour with the switch off too (the one-file case above stops reporting), so it is
not a fix under `lang/psi/types/link/` and needs its own decision and switch-off tests.
