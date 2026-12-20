---
id: "BUG-168"
title: "Returning or assigning a @class host local as its class reports `{ ... } | A is not assignable to A`"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-168: a class host local flowing out is checked as a union

## 1. Reproduction

```lua
---@class A
---@field name string
local a = {}
---@return A
local function get() return a end
---@type A
local o = a
```

Both engines report `{ ... } | A is not assignable to A` at `return a` and at `local o = a`. Also visible in the
`shapes/builderFixture.golden` and `shapes/annotated-builder.golden` type goldens.

## 2. Expected vs actual

Expected: no finding; the host local is its class. Actual: the union of its table constructor and the class is
checked as a whole, and the constructor arm lacks the class's fields.

## 3. Root cause

Not traced. Found by BUG-165 (§7). BUG-146 keeps a table-constructor initializer as a union arm of a `@class`
local, and BUG-165 exempts only the missing-field report on that table, not the union check.

## 4. Fix strategy

Not planned.
