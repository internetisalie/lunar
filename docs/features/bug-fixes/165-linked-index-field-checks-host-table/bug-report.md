---
id: "BUG-165"
title: "Under the linked engine, `a.__index = a` on a @class host reports the host's `{}` as missing `__index`"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "high"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-165: `a.__index = a` false report under the linked engine

## 1. Reproduction

With `lunar.types.linkedEngine` on, one file:

```lua
---@class A
local a = {}
a.__index = a
```

reports `L2 ERROR '{}' Missing required field '__index'`. Switch off, no finding. Conformance case
`assign-type-mismatch-030` stays `false-report` under the switch for this reason (TYPE-25 DR-20).

## 2. Expected vs actual

Expected: no finding, as with the switch off and in LuaLS. Actual: the assignment checks the host's own
initializer `{}` against the field's type.

## 3. Root cause (observed, not yet traced)

The linked engine types the field `__index` as the exact class `A`, which itself requires `__index`; the
recursive engine types it `any`. Found by the BUG-146 fix's probe (BUG-146 §4). The site that assigns the
field its linked type is not yet located.

## 4. Fix strategy

Not planned. Pre-gate for TYPE-25-06 Phase 3 (DR-11).
