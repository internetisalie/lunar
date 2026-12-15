---
id: "BUG-154"
title: "A call through a fun-typed member is arity-checked at WARNING under the linked engine"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-154: a call through a `fun(...)`-typed member is arity-checked at `WARNING` under the linked engine

## 1. Reproduction
- Run `LuaDotCallExplicitSelfTest.testColonCallOfParameterlessFunFieldIsSilent` with `-PlinkedEngine` (`---@field f fun()`, then `g:f(1)`).
- Or, both engines in one JVM: `lib2.lua` = `local M = {}` / `---@type fun(a: number)` / `M.f = function(a) end` / `return M`; `main.lua` = `local M = require('lib2')` / `M.f()` / `M.f(1, 2)`.

## 2. Expected vs Actual
- **Expected:** no finding, as with the recursive engine, which counts arguments only for a function declared with `---@param` tags (`LuaTypesVisitor.countsArguments`, `LuaTypesVisitor.kt:1088-1091`).
- **Actual (linked engine):** `Too many arguments: expected at most 0, got 1` in the test; in the fixture, `L2 WARNING Too few arguments: expected at least 1, got 0` and `L3 WARNING Too many arguments: expected at most 1, got 2`. The same at `1d374e67` with no TYPE-25-06 change applied.

## 3. Where
The converted signature of a `fun(...)` type has `declaredSignature` set, and the call reaches `reportArity` through CALL demand at `WARNING`. Not traced further. Not fixed by TYPE-25-06 S-3, which covers declaration-typed callees only. Found by TYPE-25-06's switch-on suite (TYPE-25 risks-and-gaps DR-20). Blocks TYPE-25-06 Phase 3 (DR-11).
