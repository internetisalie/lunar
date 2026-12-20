---
id: "BUG-167"
title: "A member a class only writes is required of every instance literal; LuaLS requires only declared fields"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-167: written members are required of instance literals

## 1. Reproduction

```lua
---@class A
local a = {}
a.__index = a
---@type A
local o = {}
```

With `lunar.types.linkedEngine` on, `local o = {}` reports *Missing required field '__index'*. With it off there
is no finding, because the recursive engine types the written member `any`, which is optional. Either way
`a.x = 1` makes `x` required under both engines.

## 2. Expected vs actual

Expected, as in LuaLS: only `---@field` members are required of an instance literal; members the class writes are
known but optional. Actual: every written member is required, and under the linked engine `__index` too.

## 3. Root cause

Not traced. Found by BUG-165 (§7). A remaining engine difference the TYPE-25-06 DR-11 parity gate may count.

## 4. Fix strategy

Not planned.
