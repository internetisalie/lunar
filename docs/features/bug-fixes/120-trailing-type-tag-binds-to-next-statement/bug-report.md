---
id: "BUG-120"
title: "An `@type` tag at the end of a line types the next statement instead of the local on its own line"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-120: a trailing `---@type` is bound to the next statement

## Reproduction
Reproduced on go-screeps (sites under Context). Reduced fixture, not yet run:

```lua
---@class Creep
---@return Creep[]|nil
local function find() end

local hostiles = find() or {} ---@type Creep[]
local count = #hostiles
return count + 1
```

## Expected
`hostiles` is `Creep[]` and `count` is `integer`. No findings.

LuaLS binds a doc comment that has code before it on the same line to that line's code
(`script/parser/luadoc.lua` at the corpus pin a58fc7b0: `isTailComment`, line 1832, then
`bindDocWithSources` searches from the start of the comment's own row, line 2197). It looks at the
next line only when nothing on the comment's line accepts the doc.

## Actual
The tag is applied to `local count`: *number is not assignable to Creep[]* on line 6, and every
arithmetic use of `count` reports *Creep[] is not assignable to number*. `hostiles` loses its
declared type.

## Context
Found on go-screeps (`~/Documents/src/screeps/go-screeps`, bots written for LuaLS), 2026-11-28. The
author writes `---@type` at line end 137 times; about 32 of Lunar's 59 errors on that code come from
this, e.g. `bots/raider/combat.lua:230`, `bots/starter/defense.lua:164`,
`bots/raider/planner.lua:172`. Sites where the next statement happens to be compatible go wrong
silently: the intended local loses its type and the next one gains a wrong one.
