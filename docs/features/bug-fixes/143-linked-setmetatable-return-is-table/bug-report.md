---
id: "BUG-143"
title: "Under the linked engine a module returning setmetatable(t, mt) exports a plain table"
type: "bug"
parent_id: "BUG"
status: "todo"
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
