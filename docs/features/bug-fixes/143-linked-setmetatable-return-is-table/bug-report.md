---
id: "BUG-143"
title: "Under the linked engine a module returning setmetatable(t, mt) exports a plain table"
type: "bug"
parent_id: "BUG"
status: "done"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-143: the linked engine exports `setmetatable`'s stub type, not its first argument

## 1. Reproduction
Switch `lunar.types.linkedEngine` on. Two files:
```lua
-- t.lua
local T = { mt = {} }
function T.new() return 1 end
function T.mt.__call(_, x) return T.new() end
return setmetatable(T, T.mt)
```
```lua
-- use.lua
local T = require("t")
local a = T.new()
local b = T(1)
```

## 2. Expected vs Actual
- **Expected:** `T` is the module table with member `new`, and `T(1)` is accepted through `__call`.
- **Actual:** the module is the stdlib stub's `table`, with no members, and `T(1)` is a table called as a function.
  Derived from the trace below; not yet run as a standalone fixture.

Seen in the corpus at awesome's `gears.timer` (`lib/gears/timer.lua:302`), read from `naughty/layout/legacy.lua`.
The recursive engine answers `any` there, which is also wrong.

## 3. Where
`LuaSummarizerExpressions.call` (`LuaSummarizerExpressions.kt:203-210`) records the metatable's `__index` as a base
of `t`, then returns `Call(setmetatable, args)`, whose value is the stub's declared return. The converter
(`LuaLinkedTypeConverter.tableType`) also has no `__call` rule, so a callable module converts to a plain table.
Found by TYPE-25-05 Phase 5's digest-agreement traces. Blocks planning TYPE-25-06.

## 4. Root Cause
`LuaSummarizerExpressions.call` handles a `setmetatable(t, mt)` call by adding `Field(mt, "__index")` to the bases
of `t`'s tables, then falls through to the generic `Call(setmetatable, args)`. The linker evaluates that call
against the stdlib stub, whose declared return is `table`, so every expression use of the call (`return
setmetatable(T, mt)`, `local o = setmetatable({...}, mt)`) links as `{table}`. Lua's `setmetatable` returns its first
argument, and design §3.2 rule I6 already gives the call's value as the table inheriting `Field(mt, "__index")`.
Only the statement form, whose value is discarded, worked.

## 5. Fix Strategy
- In `call`, after recording the base, return `args[0]`: the call's value is the first argument's value, and the
  base recording is unchanged. `LuaSummaryIndex`'s version is bumped (to 5, after BUG-142's 4), because the summarizer's output
  changes.
- `__call` is not part of this fix. The recursive engine does not model callable tables: with the switch off, in one
  file, `local C = setmetatable({}, mt)` with `mt.__call` defined, then `C(1)`, reports
  `{ ... } is not assignable to fun(p)` as a `HYPOTHESIS` and gives the result `unknown`. The converter therefore has
  nothing to mirror. The linker does evaluate `__call` (R-calls, `LuaLinkCalls.callTable`), so a summary term that
  calls the table links correctly; what is lost is a callable table converted to a `LuaType`, which is not
  callable. Both engines share this limit; it is recorded under Gap 2.11 in TYPE-25's risks-and-gaps and tracked
  as BUG-145.

## 6. Verification
- `LuaLinkedSetmetatableTest.testReturnedSetmetatableExportsFirstArgument`: the report's two files with the switch
  on; `require("t")` converts to a table literal with member `new`, and `T.new()` is `number`.
- `LuaLinkedTypeConverterTest.testBaseMembersMerged` uses the implementation plan's expression form,
  `local o = setmetatable({ own = "s" }, { __index = M })`.
- Both are red without the `return args[0]` line (the export is `LuaPrimitiveType` `table`) and green with it.
