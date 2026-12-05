---
id: "BUG-139"
title: "Every LuaCATS comment opens folded, hiding a definition file's declarations"
type: "bug"
parent_id: "BUG"
status: "todo"
priority: "medium"
folders:
  - "[[features/bug-fixes|bug-fixes]]"
---

# BUG-139: every LuaCATS comment opens folded

## 1. Reproduction
Open a `---@meta` definition file, e.g. loom-desktop's generated `lua/meta/loom.lua`:
```lua
---A text style of `loom.ui.text`.
---@alias loom.Role "body"|"caption"|"title"|"headline"|"code"

---A session, copied from the window's list.
---@class loom.Session
---@field id string The session's id.
```

## 2. Expected vs Actual
- **Expected:** the file opens unfolded, as other JetBrains languages do: documentation comments are
  collapsed only when *Settings ▸ Editor ▸ General ▸ Code Folding ▸ Documentation comments* is ticked
  (`CodeFoldingSettings.COLLAPSE_DOC_COMMENTS`, off by default).
- **Actual:** every LuaCATS block opens collapsed to its first line. In a definition file the
  declarations *are* the comments, so the whole file reads as a column of one-line descriptions with
  every `@alias`, `@class` and `@field` hidden.

## 3. Where
`LuaFoldingBuilder.isCollapsedByDefault` (`lang/insight/LuaFoldingBuilder.kt:59`) returns `true` for
`LuaCatsElementTypes.COMMENT` unconditionally, along with `LONGCOMMENT` and `STRING`. A LuaCATS comment
should follow `CodeFoldingSettings.getInstance().COLLAPSE_DOC_COMMENTS`, as `RncFoldingBuilder` does.
Whether long comments and long strings should collapse by default deserves the same check.
