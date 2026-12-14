---
id: "BUG-142"
title: "Under the linked engine a vararg function takes a fixed number of arguments"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-142: the linked engine drops a function's `...`

## 1. Reproduction
Switch `lunar.types.linkedEngine` on. Two files:
```lua
-- lib.lua
local M = {}
---@param a number
function M.f(a, ...) end
return M
```
```lua
-- use.lua
local M = require("lib")
M.f(1, 2, 3)
```

## 2. Expected vs Actual
- **Expected:** no finding. `M.f` accepts any number of trailing arguments, and the recursive engine reports none.
- **Actual:** *Too many arguments: expected at most 1, got 3* (`WARNING` for a declared signature, `HYPOTHESIS`
  otherwise). Derived from the trace below; not yet run as a standalone fixture.

In the TYPE-25-05 Phase 5 agreement run it accounts for spurious findings in 7 of 10 sampled differing corpus files,
at callers of `string.format`, `ngx.log`, `ngx.print`, `vim.F.if_nil` and others.

## 3. Where
`lua.bnf:326` keeps `...` outside `nameList`, and `LuaSummarizerStatements.bindParams`
(`LuaSummarizerStatements.kt:361-365`) adds parameters only from `nameList`, so no summary function has a `...`
parameter. `LuaLinkedTypeConverter.functionType` marks a parameter vararg only when it is named `...`
(`LuaLinkedTypeConverter.kt:166-169`), which never happens, so `LuaTypeGraph.maxArity` is the fixed count.
Found by TYPE-25-05 Phase 5's digest-agreement traces. Blocks planning TYPE-25-06.

## 4. Root Cause
The summary model already has a home for a vararg: design §3.7 converts a `LuaSymParam` named `...` to a
`LuaParameter` with `isVararg = true`, and `LuaSummaryTypeReader` already emits one for a `fun(...: T)` annotation.
The summarizer is the only producer that never does. `bindParams` walks `parList.nameList` alone, and the grammar's
`...` is a bare `ELLIPSIS` child of `parList`, outside `nameList`, so a declared function's summary carries its named
parameters only and the converted `LuaFunctionType` has no vararg, which `LuaTypeGraph.maxArity` reads as a fixed
upper bound.

## 5. Fix Strategy
Record the vararg as a trailing untyped `LuaSymParam("...", null)` in `bindParams` when `parList` has an `ELLIPSIS`
child. It stays untyped, as in the recursive engine (`LuaTypesVisitor`'s vararg `Parameter` takes no `---@param ...`
type), so it does not affect `declaredSignature`. No new field: the codec already
writes a parameter's name, and the digest rendering (§3.5) already writes every parameter's name, so a function that
gains or loses `...` renders differently and bumps its watches. `LuaSummaryIndex`'s version is bumped (3 → 4) because
the summarizer's output changes. Nothing outside `lang/psi/types/link` reads a summary, so the switch-off path is
unchanged.
