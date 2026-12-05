---
id: "BUG-131"
title: "A module's inferred export may omit fields assigned after its table is constructed"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-131: A module's export may omit fields assigned after construction

## Reproduction
`d.lua`:
```lua
local D = {}
D.name = "s"
function D.f() return 1 end
return D
```
`c.lua`:
```lua
local d = require("d")
local n = d.name
local r = d.f()
```

## Expected
`d`'s export carries `name: string` and `f: fun(): number`; in `c.lua`, `d.name` is `string` and
`d.f()` is `number`.

## Actual
Observed by [[TYPE-25]]'s summary-link spike (its risks-and-gaps DR-01): with `d.lua`'s AST loaded,
`LuaTypeManagerImpl.getModuleType` returns an empty table for `d`, and the spike reports `d.name` and
`d.f()` undefined in the requiring file. Across the type corpus, 9667 export paths fall in this
pattern.

## Not established
Only `getModuleType` was observed. Not yet confirmed through `resolveModule` or in a live editor: a
type read through `graphTypeToLuaType` may merge these members, in which case the defect is in what
`getModuleType` returns to its callers rather than in what users see. The first step is a light
fixture asserting the types of `d.name` and `d.f()` in `c.lua`.
