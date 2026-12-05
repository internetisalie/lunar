---
id: "BUG-137"
title: "`@field package _f number` declares a field named `package` of type `_f`"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-137: `@field package` is read as a field named `package`

## 1. Reproduction
One file `pkg.lua`:
```lua
---@class Inst
---@field package _f number
---@field g number
local M = {}
return M
```

## 2. Expected vs Actual
- **Expected:** `Inst` has fields `_f: number` and `g: number`; `M._f` is `number`. LuaCATS makes `package`
  a visibility keyword, like `private`, `protected` and `public`.
- **Actual:** the fields are `package: _f` and `g: number`. The engine gives `M.package = ?`, and the
  TYPE-25 summary records a class part with fields `{g, package}`.

In the corpus, every druid `@field package` member (`druid_instance.lua:17-27`) is missing this way.

## 3. Where
`LuaCatsDeclarations.fieldMember` treats `private`, `protected` and `public` as scope keywords, but not
`package`. Shared by the engine and the TYPE-25 summarizer, so it must be fixed before TYPE-25-06's parity
gate (DR-11). Found by TYPE-25 DR-09 (risks-and-gaps Gap 2.8).
