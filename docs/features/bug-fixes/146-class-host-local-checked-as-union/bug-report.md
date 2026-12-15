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
