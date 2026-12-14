---
id: "BUG-141"
title: "A cyclic class hierarchy across two files overflows the stack in member lookup and assignability"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-141: a cyclic class hierarchy overflows the stack

## 1. Reproduction
Two files:
```lua
-- a.lua
---@class A : B
local A = {}
return A
```
```lua
-- b.lua
---@class B : A
local B = {}
return B
```
Resolve `A` through the type manager, then call `getMembers()`, `resolveMember("zz")` or
`isAssignableTo(STRING)` on it.

## 2. Expected vs Actual
- **Expected:** each call terminates; the cycle contributes nothing past the first visit.
- **Actual:** all three throw `StackOverflowError`. `A`'s supertype is a `LuaTypeReference` to `B`; `B`
  resolves to a `LuaClassType` whose supertype resolves back to the same `A` instance.

Executed on 0de720c7 with the default engine (switch off) by a TYPE-25-05 planning probe. The editor
surface (completion or an inspection on an `A` value) is not yet confirmed.

## 3. Where
`LuaTypeReference.getMembers`/`resolveMember` delegate with a fresh visited set
(`LuaTypeReference.kt:62-64`), while `LuaClassType`'s guard (`LuaStructuredTypes.kt:51-83`) shares its set
only with `LuaClassType` supertypes, so a reference between two classes restarts the walk each time.
`testCyclicInheritanceTerminates` passes only because the documentation renderer walks the hierarchy
itself. TYPE-25-05 guards the linked path (design §3.7, Cycle guard); this report covers the default engine.
